"""Send to the cloud the photos that the edge does not recognize."""

import asyncio
from typing import Any, Literal

import httpx2
from pydantic import BaseModel, ValidationError

from ..config import Settings
from ..recognition.metadata import RecognitionMetadata

# Seconds to open the connection. Longer than this, the cloud is not reachable.
_CONNECT_TIMEOUT_S = 5


class CloudUnavailable(Exception):
    """No outcome from the cloud. The app can send it the photo again: the same request is never searched twice."""


class CloudTimeout(Exception):
    """The cloud has the photo but has not answered in time. The app can ask it for the outcome later."""


class TokenRefused(Exception):
    """The cloud does not accept the token of the user."""


class _Answer(BaseModel):
    """The little that the edge needs to know. All the rest is for the app."""

    request_id: str
    status: Literal["recognized", "uncertain", "unknown", "processing"]


class CloudRecognizer:
    def __init__(self, settings: Settings) -> None:
        self._url = f"{settings.cloud_url}/v1/recognize"
        self._timeout_s = settings.cloud_timeout_s
        # Not the client of the synchronization, which has the token of the node: here the token is of the user.
        # Redirects are not followed, so the photo and the token can only reach the configured cloud.
        self._http = httpx2.AsyncClient(timeout=httpx2.Timeout(None, connect=_CONNECT_TIMEOUT_S))

    async def close(self) -> None:
        await self._http.aclose()

    async def recognize(self, photo: bytes, metadata: RecognitionMetadata, token: str) -> tuple[int, dict[str, Any]]:
        """Status and body of the answer, as they are."""
        sent = False

        async def note(event: str, _: dict[str, Any]) -> None:
            nonlocal sent
            sent = sent or event.endswith("send_request_body.complete")

        try:
            async with asyncio.timeout(self._timeout_s):
                response = await self._http.post(
                    self._url,
                    files={
                        "image": ("photo.jpg", photo, "image/jpeg"),
                        "metadata": (None, metadata.model_dump_json(exclude_unset=True), "application/json"),
                    },
                    headers={"Authorization": f"Bearer {token}"},
                    extensions={"trace": note},
                )
        except TimeoutError:
            if sent:
                raise CloudTimeout from None
            raise CloudUnavailable("the photo could not be sent in time") from None
        except httpx2.HTTPError as error:
            raise CloudUnavailable(type(error).__name__) from None

        if response.status_code == 401:
            raise TokenRefused
        if response.status_code not in (200, 202):
            raise CloudUnavailable(f"the cloud answered {response.status_code}")
        try:
            answer = _Answer.model_validate_json(response.content)
        except ValidationError:
            raise CloudUnavailable("the answer is not valid") from None
        if answer.request_id.lower() != metadata.request_id.lower():
            raise CloudUnavailable("the answer is for another request")
        return response.status_code, response.json()
