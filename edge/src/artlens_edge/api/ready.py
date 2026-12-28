from fastapi import Request

from ..node import Node
from .errors import ApiError


async def ready_node(request: Request) -> Node:
    """Dependency of the endpoints that need the catalogue or the models."""
    node = request.app.state.node
    if node is None or not request.app.state.verifier.ready:
        raise ApiError("unavailable", "The node is starting")
    return node
