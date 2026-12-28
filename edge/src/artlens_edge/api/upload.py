"""Read the photo and its metadata from `multipart/form-data`.

The form reader of the framework writes files bigger than 1 MB to the disk. The photos of the users must
stay in memory only, so the body is read here.
"""

from email.message import Message
from email.parser import BytesHeaderParser

from fastapi import Request
from pydantic import ValidationError

from ..recognition.metadata import RecognitionMetadata
from .errors import ApiError

# Limit of the contract.
MAX_PHOTO_BYTES = 5_000_000
# Room for the metadata and for the separators.
_MAX_BODY_BYTES = MAX_PHOTO_BYTES + 100_000


async def read_recognition_request(request: Request) -> tuple[bytes, RecognitionMetadata]:
    parts = _split(request.headers.get("content-type", ""), await _read_body(request))
    for name in ("image", "metadata"):
        if name not in parts:
            raise ApiError("invalid_request", f"{name}: missing")
    photo = parts["image"]
    if len(photo) > MAX_PHOTO_BYTES:
        raise ApiError("image_too_large", f"The photo is larger than {MAX_PHOTO_BYTES} bytes")
    if not photo.startswith(b"\xff\xd8\xff"):
        raise ApiError("invalid_request", "image: not a JPEG")
    try:
        return photo, RecognitionMetadata.model_validate_json(parts["metadata"])
    except ValidationError as error:
        # Only where and why: the received values may be personal data, such as the position.
        problems = [
            ".".join(["metadata", *map(str, item["loc"])]) + f": {item['msg']}"
            for item in error.errors(include_input=False, include_url=False, include_context=False)
        ]
        raise ApiError("invalid_request", "; ".join(problems)) from None


async def _read_body(request: Request) -> bytes:
    body, size = bytearray(), 0
    async for chunk in request.stream():
        size += len(chunk)
        if size <= _MAX_BODY_BYTES:
            body += chunk
        elif size > 4 * _MAX_BODY_BYTES:
            break
        # In between nothing is kept, but the body is read to the end: the phone listens when it has finished.
    if size > _MAX_BODY_BYTES:
        raise ApiError("image_too_large", f"The photo is larger than {MAX_PHOTO_BYTES} bytes")
    return bytes(body)


def _split(content_type: str, body: bytes) -> dict[str, bytes]:
    """The parts by name (RFC 7578). The separator never appears inside the content."""
    header = Message()
    header["content-type"] = content_type
    boundary = header.get_boundary()
    if header.get_content_type() != "multipart/form-data" or not boundary:
        raise ApiError("invalid_request", "The body must be multipart/form-data")

    parts: dict[str, bytes] = {}
    # The first separator is at the very beginning, all the others start on a new line.
    _, *sections = (b"\r\n" + body).split(b"\r\n--" + boundary.encode("latin-1", "replace"))
    for section in sections:
        if section.startswith(b"--"):
            return parts
        head, _, content = section.partition(b"\r\n\r\n")
        # What is left of the line of the separator is only spaces.
        headers = BytesHeaderParser().parsebytes(head.partition(b"\r\n")[2])
        name = headers.get_param("name", header="content-disposition")
        if not isinstance(name, str) or name in parts:
            raise ApiError("invalid_request", "The body has a part without a name or a repeated part")
        parts[name] = content
    raise ApiError("invalid_request", "The body is not complete")
