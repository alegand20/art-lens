from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from ..api.errors import ApiError
from ..logs import log
from .verifier import InvalidToken, KeysUnavailable, User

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
    except InvalidToken as error:
        log("token_refused", reason=str(error))
        raise ApiError("unauthorized", "Missing, invalid or expired token") from None
    except KeysUnavailable:
        raise ApiError("unavailable", "The node cannot check the tokens now") from None
