import json
import os
import re

from . import jobs
from .api import create
from .core import Firestore, Problem
from .gemini import Gemini


def backend():
    return Firestore("project-mobile-1", os.environ["ASSET_BUCKET"])


def production():
    import firebase_admin
    from firebase_admin import auth

    if any(
        os.getenv(k)
        for k in (
            "FIREBASE_AUTH_EMULATOR_HOST",
            "FIRESTORE_EMULATOR_HOST",
            "STORAGE_EMULATOR_HOST",
        )
    ):
        raise RuntimeError("Emulators are local only")
    app = firebase_admin.initialize_app(options={"projectId": "project-mobile-1"})
    hashes = json.loads(os.environ["NODE_HASHES"])
    if (
        not hashes
        or len(set(hashes.values())) != len(hashes)
        or not all(re.fullmatch("[a-f0-9]{64}", v) for v in hashes.values())
    ):
        raise RuntimeError("Provide unique node token digests")

    def verify(token):
        try:
            claims = auth.verify_id_token(token, app=app)
        except (ValueError, auth.InvalidIdTokenError):
            raise Problem(401) from None
        if claims.get("firebase", {}).get("sign_in_provider") != "password":
            raise Problem(401)
        return claims["uid"]

    frozen = os.getenv("FREEZE_CATALOG") == "true"
    job = os.getenv("POPULATION_JOB")
    minimum = int(os.getenv("MIN_ARTWORKS", "20"))
    store = backend()

    def schedule(cat):
        jobs.schedule(store, cat, minimum, lambda: jobs.launch(job))

    return create(
        store,
        verify,
        hashes,
        Gemini(
            "project-mobile-1",
            int(os.getenv("GEMINI_CALL_LIMIT", "0")),
            freeze_catalog=frozen,
        ),
        schedule=schedule if job and not frozen else None,
    )
