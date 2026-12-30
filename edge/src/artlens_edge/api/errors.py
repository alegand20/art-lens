"""Errors in the format of the contract: `{"error": {"code": ..., "message": ...}}`."""

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException

STATUS_BY_CODE = {
    "invalid_request": 400,
    "unauthorized": 401,
    "not_found": 404,
    "image_too_large": 413,
    "busy": 429,
    "unavailable": 503,
    "cloud_unavailable": 503,
    "cloud_timeout": 503,
}

# Errors raised by the framework, for example an unknown path.
_CODE_BY_STATUS = {401: "unauthorized", 403: "forbidden", 404: "not_found", 413: "image_too_large", 429: "busy"}


class ApiError(Exception):
    """Expected error. The message is for developers: no tokens and no personal data."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status = STATUS_BY_CODE[code]


def error_response(status: int, code: str, message: str, headers: dict[str, str] | None = None) -> JSONResponse:
    return JSONResponse({"error": {"code": code, "message": message}}, status_code=status, headers=headers)


def _api_error(_: Request, error: ApiError) -> JSONResponse:
    headers = {"WWW-Authenticate": "Bearer"} if error.status == 401 else None
    return error_response(error.status, error.code, error.message, headers)


def _validation_error(_: Request, error: RequestValidationError) -> JSONResponse:
    # Only where and why: the received values may be personal data, such as the position.
    problems = [f"{'.'.join(str(part) for part in item['loc'])}: {item['msg']}" for item in error.errors()]
    return error_response(400, "invalid_request", "; ".join(problems))


def _http_error(_: Request, error: HTTPException) -> JSONResponse:
    fallback = "unavailable" if error.status_code >= 500 else "invalid_request"
    code = _CODE_BY_STATUS.get(error.status_code, fallback)
    return error_response(error.status_code, code, str(error.detail), dict(error.headers or {}))


def add_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(ApiError, _api_error)
    app.add_exception_handler(RequestValidationError, _validation_error)
    app.add_exception_handler(HTTPException, _http_error)
