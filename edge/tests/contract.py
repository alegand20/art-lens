"""Check the answers against `contracts/openapi.yaml`."""

import os
from pathlib import Path

import yaml
from jsonschema import Draft202012Validator
from referencing import Registry
from referencing.jsonschema import DRAFT202012

CONTRACTS = Path(os.environ.get("CONTRACTS_DIR") or Path(__file__).parents[2] / "contracts")
DOCUMENT = yaml.safe_load((CONTRACTS / "openapi.yaml").read_text(encoding="utf-8"))

_URI = "urn:artlens:contract"
_REGISTRY = Registry().with_resource(_URI, DRAFT202012.create_resource(DOCUMENT))


def _resolve(node: dict) -> dict:
    while "$ref" in node:
        target = DOCUMENT
        for part in node["$ref"].removeprefix("#/").split("/"):
            target = target[part]
        node = target
    return node


def check_schema(name: str, value: object) -> None:
    Draft202012Validator(
        {"$ref": f"{_URI}#/components/schemas/{name}"},
        registry=_REGISTRY,
        format_checker=Draft202012Validator.FORMAT_CHECKER,
    ).validate(value)


def check_response(method: str, path: str, response) -> None:
    """The status must be declared for the operation, and the body must follow its schema, if there is one."""
    responses = DOCUMENT["paths"][path][method.lower()]["responses"]
    assert str(response.status_code) in responses, f"{response.status_code} is not in the contract"
    content = _resolve(responses[str(response.status_code)]).get("content", {})
    if not content:
        assert not response.content
        return
    media_type = response.headers["content-type"].split(";")[0]
    assert media_type in content
    if media_type != "application/json":
        return
    check_schema(content[media_type]["schema"]["$ref"].rsplit("/", 1)[1], response.json())


def check_error(response, status: int, code: str) -> None:
    assert response.status_code == status
    check_schema("Error", response.json())
    assert response.json()["error"]["code"] == code
