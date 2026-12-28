"""User authentication. The endpoints only know `current_user`, not how the token is verified."""

from ..config import Settings
from .dependency import current_user
from .firebase import FirebaseVerifier
from .verifier import InvalidToken, KeysUnavailable, TestVerifier, TokenVerifier, User

__all__ = ["InvalidToken", "KeysUnavailable", "TokenVerifier", "User", "create_verifier", "current_user"]


def create_verifier(settings: Settings) -> TokenVerifier:
    if settings.auth_mode == "test":
        return TestVerifier()
    return FirebaseVerifier(settings.firebase_project_id)
