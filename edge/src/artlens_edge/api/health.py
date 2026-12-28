from fastapi import APIRouter, Depends

from .ready import ready_node

router = APIRouter()


@router.get("/v1/health", dependencies=[Depends(ready_node)])
async def get_health() -> dict[str, str]:
    """Public. 503 while the models are loading or without the keys to check the tokens of the users.

    An empty catalogue or an unreachable cloud are not failures.
    """
    return {"status": "ok", "api_version": "v1"}
