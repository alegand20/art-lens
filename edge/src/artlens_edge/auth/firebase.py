"""Firebase ID tokens: signed by Google for the users of the app.

The rules are in https://firebase.google.com/docs/auth/admin/verify-id-tokens. They need the public keys of Google and
the ID of the project, no secret.
"""

import asyncio
import logging
import re
import time

import httpx2
import jwt
from cryptography.hazmat.primitives.asymmetric.types import PublicKeyTypes
from cryptography.x509 import load_pem_x509_certificate

from ..logs import log
from .verifier import InvalidToken, KeysUnavailable, User

KEYS_URL = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"

# The clock of this computer and the one of Google can differ a little.
_CLOCK_ERROR_S = 60
# How often the age of the keys is checked. A computer that wakes up after days gets the new ones at once.
_CHECK_S = 10


class FirebaseVerifier:
    def __init__(self, project_id: str, keys_url: str = KEYS_URL) -> None:
        self._project_id = project_id
        self._keys_url = keys_url
        self._keys: dict[str, PublicKeyTypes] = {}
        self._renew_at = 0.0

    @property
    def ready(self) -> bool:
        return bool(self._keys)

    async def run(self) -> None:
        """Keep the keys up to date until cancelled. Without Internet the old ones stay in use."""
        failing = False
        async with httpx2.AsyncClient(timeout=10) as http:
            while True:
                if time.time() >= self._renew_at:
                    try:
                        await self._download(http)
                    except Exception as error:
                        if not failing:
                            log("user_keys_failed", logging.WARNING, reason=type(error).__name__, keys=len(self._keys))
                        failing = True
                    else:
                        log("user_keys_updated", keys=len(self._keys), valid_s=round(self._renew_at - time.time()))
                        failing = False
                await asyncio.sleep(_CHECK_S)

    async def _download(self, http: httpx2.AsyncClient) -> None:
        response = await http.get(self._keys_url)
        response.raise_for_status()
        keys = {name: load_pem_x509_certificate(pem.encode()).public_key() for name, pem in response.json().items()}
        if not keys:
            raise ValueError("no keys")
        max_age = re.search(r"max-age=(\d+)", response.headers.get("Cache-Control", ""))
        self._keys = keys
        self._renew_at = time.time() + (int(max_age[1]) if max_age else 3600)

    async def verify(self, token: str) -> User:
        try:
            claims = jwt.decode(
                token,
                self._key(jwt.get_unverified_header(token).get("kid")),
                algorithms=["RS256"],
                audience=self._project_id,
                issuer=f"https://securetoken.google.com/{self._project_id}",
                leeway=_CLOCK_ERROR_S,
                options={"require": ["exp", "iat", "sub"]},
            )
        except jwt.InvalidTokenError as error:
            # Only the kind of problem: the message could contain a piece of the token.
            raise InvalidToken(type(error).__name__) from None
        if not claims["sub"]:
            raise InvalidToken("no user")
        return User(user_id=claims["sub"], token=token)

    def _key(self, name: str | None) -> PublicKeyTypes:
        if name in self._keys:
            return self._keys[name]
        # With old keys, or none, the token could be good and signed with a new one.
        if time.time() >= self._renew_at:
            raise KeysUnavailable
        raise InvalidToken("unknown key")
