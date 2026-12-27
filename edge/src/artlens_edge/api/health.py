from fastapi import APIRouter

router = APIRouter()


@router.get("/v1/health")
async def get_health() -> dict[str, str]:
    """Public. It only says that the node is up: it calls neither the cloud nor the model."""
    return {"status": "ok", "api_version": "v1"}
