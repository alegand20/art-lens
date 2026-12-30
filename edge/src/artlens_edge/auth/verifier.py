import re
from dataclasses import dataclass, field
from typing import Protocol


class InvalidToken(Exception):
    """The token is not valid. The reason must not contain the token."""


class KeysUnavailable(Exception):
    """The node cannot say if the token is valid: it does not have the public keys of Google."""


@dataclass(frozen=True)
class User:
    user_id: str
    # Needed to forward the request to the cloud. Out of `repr`, so it cannot end in the logs.
    token: str = field(repr=False)


class TokenVerifier(Protocol):
    @property
    def ready(self) -> bool: ...

    async def run(self) -> None:
        """What the verifier does in the background, until cancelled."""

    async def verify(self, token: str) -> User:
        """Raise `InvalidToken` or `KeysUnavailable` if there is no user."""


class TestVerifier:
    """Development only: accepts `test-<user id>` and checks nothing else."""

    __test__ = False  # Not a pytest class.
    ready = True

    _TOKEN = re.compile(r"test-([A-Za-z0-9_-]{1,64})")

    async def run(self) -> None:
        """Nothing to do."""

    async def verify(self, token: str) -> User:
        match = self._TOKEN.fullmatch(token)
        if match is None:
            raise InvalidToken("not a test token")
        return User(user_id=match[1], token=token)
