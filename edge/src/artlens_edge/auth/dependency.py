from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from ..api.errors import ApiError
from .verifier import InvalidToken, User

_bearer = HTTPBearer(auto_error=False)


async def current_user(
    request: Request,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> User:
    """Dependency of every user endpoint. `/v1/health` is the only public one."""
    try:
        if credentials is None:
            raise InvalidToken("no bearer token")
        return await request.app.state.verifier.verify(credentials.credentials)
    except InvalidToken:
        raise ApiError("unauthorized", "Missing, invalid or expired token") from None
