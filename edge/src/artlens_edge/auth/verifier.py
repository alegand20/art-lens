import re
from dataclasses import dataclass, field
from typing import Protocol

from ..config import ConfigError


class InvalidToken(Exception):
    """The token is not valid. The reason must not contain the token."""


@dataclass(frozen=True)
class User:
    user_id: str
    # Needed to forward the request to the cloud. Out of `repr`, so it cannot end in the logs.
    token: str = field(repr=False)


class TokenVerifier(Protocol):
    async def verify(self, token: str) -> User: ...


class TestVerifier:
    """Development only: accepts `test-<user id>` and checks nothing else."""

    __test__ = False  # Not a pytest class.

    _TOKEN = re.compile(r"test-([A-Za-z0-9_-]{1,64})")

    async def verify(self, token: str) -> User:
        match = self._TOKEN.fullmatch(token)
        if match is None:
            raise InvalidToken("not a test token")
        return User(user_id=match[1], token=token)


def create_verifier(mode: str) -> TokenVerifier:
    if mode == "test":
        return TestVerifier()
    raise ConfigError(f"AUTH_MODE: `{mode}` is not available yet, use `test`")
