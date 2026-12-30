"""Firebase tokens, with a pretend Google on a real local port. No test needs Internet or a real user."""

import base64
import hashlib
import hmac
import json
import time
from datetime import UTC, datetime, timedelta

import jwt
import pytest
from contract import check_error, check_response
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi import FastAPI, Response
from fastapi.testclient import TestClient
from mock_server import Server, wait_until

from artlens_edge.auth import create_verifier
from artlens_edge.auth.firebase import KEYS_URL, FirebaseVerifier
from artlens_edge.config import load_settings

PROJECT = "art-lens-test"
ISSUER = "https://securetoken.google.com/"


class SigningKey:
    """A private key and its certificate, like those of Google."""

    def __init__(self, name: str) -> None:
        self.name = name
        self.private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        subject, now = x509.Name([]), datetime.now(UTC)
        certificate = x509.CertificateBuilder().subject_name(subject).issuer_name(subject)
        certificate = certificate.public_key(self.private.public_key()).serial_number(1)
        certificate = certificate.not_valid_before(now - timedelta(days=1)).not_valid_after(now + timedelta(days=1))
        signed = certificate.sign(self.private, hashes.SHA256())
        self.certificate = signed.public_bytes(serialization.Encoding.PEM).decode()

    def token(self, name: str | None = None, **changes) -> str:
        """A good token, except for the changes. `None` removes a claim."""
        now = int(time.time())
        claims = {
            "iss": ISSUER + PROJECT, "aud": PROJECT, "sub": "user-1", "user_id": "user-1", "auth_time": now - 60,
            "iat": now - 60, "exp": now + 3540, "firebase": {"sign_in_provider": "password"},
        } | changes  # fmt: skip
        claims = {claim: value for claim, value in claims.items() if value is not None}
        return jwt.encode(claims, self.private, algorithm="RS256", headers={"kid": name or self.name})


class Google:
    def __init__(self, *keys: SigningKey) -> None:
        self.publish(*keys)
        self.requests = 0
        self.max_age_s = 3600
        self.broken: Response | None = None
        app = FastAPI()

        @app.get("/keys")
        async def keys(response: Response):
            self.requests += 1
            response.headers["Cache-Control"] = f"public, max-age={self.max_age_s}, must-revalidate"
            return self.broken or self.keys

        self.server = Server(app)
        self.url = f"{self.server.url}/keys"

    def publish(self, *keys: SigningKey) -> None:
        self.keys = {key.name: key.certificate for key in keys}


@pytest.fixture(scope="module")
def key() -> SigningKey:
    return SigningKey("first")


@pytest.fixture(scope="module")
def other_key() -> SigningKey:
    return SigningKey("second")


@pytest.fixture
def google(key):
    google = Google(key)
    yield google
    google.server.stop()


@pytest.fixture
def phone(app, google, monkeypatch):
    """The node with the real verifier. It looks at the age of the keys often, not to wait in the tests."""
    monkeypatch.setattr("artlens_edge.auth.firebase._CHECK_S", 0.02)
    app.state.verifier = FirebaseVerifier(PROJECT, google.url)
    with TestClient(app) as client:
        yield client


@pytest.fixture
def ask(phone):
    return lambda token: phone.get("/v1/user", headers={"Authorization": f"Bearer {token}".encode("latin-1")})


@pytest.fixture
def ready(phone):
    wait_until(lambda: phone.get("/v1/health").status_code == 200)


def test_the_right_verifier_is_used(env):
    settings = load_settings(env | {"AUTH_MODE": "firebase", "FIREBASE_PROJECT_ID": PROJECT})
    verifier = create_verifier(settings)
    assert isinstance(verifier, FirebaseVerifier)
    assert (verifier._project_id, verifier._keys_url) == (PROJECT, KEYS_URL)
    assert KEYS_URL.startswith("https://www.googleapis.com/")


def test_a_user_of_the_app(ready, phone, ask, key):
    response = ask(key.token())
    assert (response.status_code, response.json()) == (200, {"user_id": "user-1"})
    nearby = phone.get(
        "/v1/artworks", params={"lat": 41.89, "lon": 12.49}, headers={"Authorization": f"Bearer {key.token()}"}
    )
    assert nearby.status_code == 200
    check_response("get", "/v1/artworks", nearby)


def test_the_clocks_can_differ_a_little(ready, ask, key):
    now = int(time.time())
    assert ask(key.token(exp=now - 30)).status_code == 200
    assert ask(key.token(iat=now + 30)).status_code == 200


NOW = int(time.time())


@pytest.mark.parametrize(
    ("changes", "reason"),
    [
        ({"exp": NOW - 120}, "ExpiredSignatureError"),
        ({"exp": None}, "MissingRequiredClaimError"),
        ({"iat": NOW + 3600, "exp": NOW + 7200}, "ImmatureSignatureError"),
        ({"iat": None}, "MissingRequiredClaimError"),
        # Another Firebase project: Google signs its tokens with the same keys.
        ({"aud": "another-app", "iss": ISSUER + "another-app"}, "InvalidIssuerError"),
        ({"aud": "another-app"}, "InvalidAudienceError"),
        ({"aud": None}, "MissingRequiredClaimError"),
        ({"iss": ISSUER + "another-app"}, "InvalidIssuerError"),
        ({"iss": "https://example.org/" + PROJECT}, "InvalidIssuerError"),
        ({"iss": None}, "MissingRequiredClaimError"),
        ({"sub": None}, "MissingRequiredClaimError"),
        ({"sub": ""}, "no user"),
        ({"name": "unpublished"}, "unknown key"),
    ],
)
def test_a_wrong_token_is_refused(ready, ask, key, caplog, changes, reason):
    token = key.token(**changes)
    with caplog.at_level("INFO"):
        response = ask(token)
    check_error(response, 401, "unauthorized")
    assert response.headers["www-authenticate"] == "Bearer"
    refused = [record.fields for record in caplog.records if record.message == "token_refused"]
    assert refused == [{"reason": reason}]
    assert token not in caplog.text and token not in response.text


def _part(value: dict) -> str:
    return base64.urlsafe_b64encode(json.dumps(value).encode()).rstrip(b"=").decode()


def test_a_false_signature_is_refused(ready, ask, key, other_key):
    good = key.token()
    header, body, signature = good.split(".")
    claims = jwt.decode(good, options={"verify_signature": False})
    # The public key is known to everybody: it must not work as the secret of another algorithm.
    signed = f"{_part({'alg': 'HS256', 'typ': 'JWT', 'kid': key.name})}.{body}"
    mac = hmac.new(key.certificate.encode(), signed.encode(), hashlib.sha256).digest()
    false_tokens = [
        other_key.token(name=key.name),
        f"{header}.{_part(claims | {'sub': 'someone-else'})}.{signature}",
        f"{header}.{body}.",
        f"{header}.{body}",
        f"{_part({'alg': 'none', 'typ': 'JWT', 'kid': key.name})}.{body}.",
        f"{signed}.{base64.urlsafe_b64encode(mac).rstrip(b'=').decode()}",
        f"{_part({'alg': 'RS256', 'typ': 'JWT'})}.{body}.{signature}",
        f"{_part({'alg': 'RS256', 'kid': [key.name]})}.{body}.{signature}",
        "test-alice", "a.b.c", "...", "\xe8",
    ]  # fmt: skip
    for token in false_tokens:
        check_error(ask(token), 401, "unauthorized")
    assert ask(good).status_code == 200


def test_without_internet_at_the_start(app, google, key, monkeypatch, caplog):
    """The phone must try another node, not ask the user to sign in again."""
    monkeypatch.setattr("artlens_edge.auth.firebase._CHECK_S", 0.02)
    google.server.stop()
    app.state.verifier = FirebaseVerifier(PROJECT, google.url)
    auth = {"Authorization": f"Bearer {key.token()}"}
    with TestClient(app) as phone:
        wait_until(lambda: "user_keys_failed" in caplog.text)
        for path in ("/v1/health", "/v1/artworks"):
            response = phone.get(path, params={"lat": 41.89, "lon": 12.49}, headers=auth)
            check_error(response, 503, "unavailable")
            check_response("get", path, response)
        check_error(phone.get("/v1/user"), 401, "unauthorized")
        time.sleep(0.2)  # About ten more attempts.
        google.server.start()
        wait_until(lambda: phone.get("/v1/health").status_code == 200)
        assert phone.get("/v1/user", headers=auth).status_code == 200
    # One line for the whole interruption, not one for every attempt.
    assert [record.message for record in caplog.records].count("user_keys_failed") == 1


def test_internet_goes_away_later(google, ready, ask, key, other_key):
    google.server.stop()
    assert ask(key.token()).status_code == 200
    assert google.requests == 1  # The keys are good for an hour: nobody asked again.
    check_error(ask(key.token(exp=int(time.time()) - 120)), 401, "unauthorized")
    check_error(ask(other_key.token()), 401, "unauthorized")
    google.server.start()


@pytest.fixture
def short(google):
    """Keys that are already old when they arrive: the node asks for them all the time."""
    google.max_age_s = 0


def test_old_keys_stay_in_use_while_the_new_ones_do_not_arrive(short, google, ready, ask, key, other_key):
    for broken in (Response(status_code=500), Response("<html>"), Response("{}"), Response('{"first": "no key"}')):
        google.broken = broken
        seen = google.requests
        wait_until(lambda seen=seen: google.requests >= seen + 2)
        assert ask(key.token()).status_code == 200
        # The key of this token could be a new one: this node cannot say.
        check_error(ask(other_key.token()), 503, "unavailable")
        check_error(ask("test-alice"), 401, "unauthorized")


def test_google_changes_the_keys(short, google, ready, ask, key, other_key):
    google.publish(key, other_key)
    wait_until(lambda: ask(other_key.token()).status_code == 200)
    assert ask(key.token()).status_code == 200
    google.publish(other_key)
    wait_until(lambda: ask(key.token()).status_code != 200)
    assert ask(other_key.token()).status_code == 200
