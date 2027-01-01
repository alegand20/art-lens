"""Offline regressions for ambiguous titles and interrupted Vertex connections."""

from unittest.mock import Mock

import pytest
import requests
from google.auth.credentials import AnonymousCredentials
from google.auth.transport.requests import AuthorizedSession
from requests.exceptions import SSLError

from lens import gemini, sources
from lens.core import InferenceTimeout, Memory, Problem
from lens.gemini import Gemini


def page(qid, **props):
    return {"ns": 0, "pageprops": {"wikibase_item": qid, **props}}


def test_author_qualifies_ambiguous_title(monkeypatch):
    wiki = Mock(
        side_effect=[
            [page("Q3930501", disambiguation="")],
            [{"ns": 0, "missing": True}, page("Q2352789")],
        ]
    )
    monkeypatch.setattr(sources, "query", wiki)
    assert (
        sources.resolve_artwork("Ratto di Proserpina", "Gian Lorenzo Bernini")
        == "Q2352789"
    )
    assert wiki.call_args.kwargs["titles"] == (
        "Ratto di Proserpina (Gian Lorenzo Bernini)|Ratto di Proserpina (Bernini)"
    )
    assert all("disambiguation" in c.kwargs["ppprop"] for c in wiki.call_args_list)


@pytest.mark.parametrize("author", ["", "  ", "A|B"])
def test_no_guess_without_usable_author(monkeypatch, author):
    wiki = Mock(return_value=[page("Q12", disambiguation="")])
    monkeypatch.setattr(sources, "query", wiki)
    assert sources.resolve_artwork("Test", author) is None
    assert wiki.call_count == 1


def test_reject_ambiguous_variants(monkeypatch):
    wiki = Mock(side_effect=[[{"ns": 0, "missing": True}], [page("Q1"), page("Q2")]])
    monkeypatch.setattr(sources, "query", wiki)
    assert sources.resolve_artwork("Opera (scultura)", "Nome Cognome") is None
    assert wiki.call_args.kwargs["titles"] == "Opera (Nome Cognome)|Opera (Cognome)"


def test_exact_title_needs_no_second_lookup(monkeypatch):
    wiki = Mock(return_value=[page("Q2352789")])
    monkeypatch.setattr(sources, "query", wiki)
    assert (
        sources.resolve_artwork("Ratto di Proserpina (Bernini)", "Bernini")
        == "Q2352789"
    )
    assert wiki.call_count == 1


@pytest.fixture
def transport(monkeypatch):
    import google.auth

    monkeypatch.setattr(
        google.auth, "default", lambda **kw: (AnonymousCredentials(), None)
    )
    post = Mock()
    monkeypatch.setattr(AuthorizedSession, "post", post)
    monkeypatch.setattr(gemini, "time", Mock(monotonic=Mock(return_value=100)))
    return post


def run(db, cap=2):
    return Gemini("demo", cap).ask(
        db, "test", "compare", [b"a", b"b"], gemini.COMPARISON
    )


@pytest.mark.parametrize(
    "fault",
    [
        requests.ConnectTimeout(),
        requests.ConnectionError("reset"),
        SSLError("EOF occurred in violation of protocol"),
    ],
)
def test_transient_error_retries_only_the_failed_stage(transport, fault):
    response = Mock(status_code=200)
    response.json.return_value = {
        "candidates": [
            {
                "finishReason": "STOP",
                "content": {
                    "parts": [
                        {"text": '{"same":true,"distinctive_features":"matches"}'}
                    ]
                },
            }
        ]
    }
    transport.side_effect = [fault, response]
    gemini.time.monotonic.side_effect = [100, 102, 102.25]
    db = Memory()
    assert run(db)["same"]
    assert db.get("system/gemini")["used"] == transport.call_count == 2
    first, second = [c.kwargs for c in transport.call_args_list]
    assert first["json"] == second["json"]
    assert second["timeout"][0] == 3 and 0 < second["timeout"][1] < 40
    assert all(c.get("verify", True) for c in [first, second])


@pytest.mark.parametrize(
    "fault",
    [
        requests.ReadTimeout(),
        SSLError("CERTIFICATE_VERIFY_FAILED: closed"),
        SSLError("hostname mismatch"),
        SSLError("wrong version number"),
    ],
)
def test_no_unsafe_retries(transport, fault):
    transport.side_effect = fault
    db = Memory()
    with pytest.raises(InferenceTimeout):
        run(db)
    assert db.get("system/gemini")["used"] == transport.call_count == 1


def test_stop_after_one_retry(transport):
    transport.side_effect = requests.ConnectTimeout()
    db = Memory()
    with pytest.raises(InferenceTimeout):
        run(db, cap=10)
    assert db.get("system/gemini")["used"] == transport.call_count == 2


def test_skip_retry_when_time_is_short(transport):
    gemini.time.monotonic.side_effect = [100, 137]
    transport.side_effect = SSLError("connection reset")
    with pytest.raises(InferenceTimeout):
        run(Memory())
    assert transport.call_count == 1


def test_retry_cannot_bypass_quota(transport):
    transport.side_effect = requests.ConnectTimeout()
    db = Memory()
    with pytest.raises(Problem) as exc:
        run(db, cap=1)
    assert exc.value.status == 429
    assert db.get("system/gemini")["used"] == transport.call_count == 1


def test_attempt_timings_include_failed_calls(transport, capsys, monkeypatch):
    import json

    monkeypatch.setattr(gemini, "perf_counter", Mock(side_effect=[1, 1.1, 2, 2.25]))
    transport.side_effect = [requests.ConnectTimeout(), Mock(status_code=429)]
    with pytest.raises(Problem):
        run(Memory())
    events = [json.loads(line) for line in capsys.readouterr().out.splitlines()]
    timings = [e for e in events if e["event"] == "gemini_timing"]
    assert [
        (e["request_id"], e["stage"], e["attempt"], e["gemini_ms"], e["status"])
        for e in timings
    ] == [("test", "comparison", 1, 100, None), ("test", "comparison", 2, 250, 429)]
