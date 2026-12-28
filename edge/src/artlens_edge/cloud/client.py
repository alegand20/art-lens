import os
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from hashlib import sha256
from pathlib import Path

import httpx2
from pydantic import ValidationError

from ..catalog.models import SyncAnswer
from ..config import Settings

# Seconds without receiving anything. The cloud may need some to start its container.
_TIMEOUT = httpx2.Timeout(20, connect=5)


class CloudError(Exception):
    """The cloud did not do what was asked. The node keeps what it has and tries again later."""


class NodeNotRegistered(CloudError):
    """The cloud does not know this node (any more)."""


class CloudClient:
    def __init__(self, settings: Settings) -> None:
        self._url = settings.cloud_url
        self._node_id = settings.node_id
        self._area = {
            "center": {"lat": settings.center_lat, "lon": settings.center_lon},
            "radius_m": settings.radius_m,
            "base_url": settings.base_url,
        }
        # Redirects are not followed, so the token can only reach the configured cloud.
        token = settings.node_token.get_secret_value()
        self._http = httpx2.AsyncClient(headers={"Authorization": f"Bearer {token}"}, timeout=_TIMEOUT)

    async def close(self) -> None:
        await self._http.aclose()

    async def register(self, compute_level: int) -> None:
        body = self._area | {"compute_level": compute_level}
        async with self._request("registration", "PUT", f"/v1/nodes/{self._node_id}", json=body) as response:
            _expect(response, 204, "registration")

    async def sync(self, applied_version: int | None) -> SyncAnswer:
        path, body = f"/v1/nodes/{self._node_id}/sync", {"applied_version": applied_version}
        async with self._request("synchronization", "POST", path, json=body) as response:
            if response.status_code == 404:
                raise NodeNotRegistered("the cloud does not know this node")
            _expect(response, 200, "synchronization")
            content = await response.aread()
        try:
            answer = SyncAnswer.model_validate_json(content)
        except ValidationError as error:
            first = error.errors(include_input=False, include_url=False, include_context=False)[0]
            place = ".".join(str(part) for part in first["loc"])
            raise CloudError(f"invalid catalogue, {error.error_count()} problems, first: {place} {first['msg']}") from None
        if answer.node_id != self._node_id:
            raise CloudError("the catalogue is for another node")
        if answer.unchanged and answer.catalog_version != applied_version:
            raise CloudError("the cloud says `unchanged`, but the version is not the one of this node")
        return answer

    async def download(self, asset_path: str, expected_sha256: str, target: Path) -> None:
        """`target` appears only when the image is complete and its hash is right."""
        partial = target.with_suffix(".part")
        digest = sha256()
        async with self._request("image download", "GET", asset_path) as response:
            _expect(response, 200, f"download of {asset_path}")
            with partial.open("wb") as file:
                async for chunk in response.aiter_bytes():
                    digest.update(chunk)
                    file.write(chunk)
                # On disk for real before the final name exists, also if the computer switches off.
                file.flush()
                os.fsync(file.fileno())
        if digest.hexdigest() != expected_sha256:
            raise CloudError(f"download of {asset_path}: the hash is wrong")
        partial.replace(target)

    @asynccontextmanager
    async def _request(self, what: str, method: str, path: str, **options) -> AsyncIterator[httpx2.Response]:
        """Every network problem, also in the middle of the answer, becomes a `CloudError`."""
        try:
            async with self._http.stream(method, self._url + path, **options) as response:
                yield response
        except httpx2.HTTPError as error:
            raise CloudError(f"{what}: {type(error).__name__}") from None


def _expect(response: httpx2.Response, status: int, what: str) -> None:
    if response.status_code != status:
        hint = ", check NODE_ID and NODE_TOKEN" if response.status_code in (401, 403) else ""
        raise CloudError(f"{what}: the cloud answered {response.status_code}{hint}")
