import os
import subprocess
import sys

import pytest

from artlens_edge.config import ConfigError, load_settings

REQUIRED = [
    "NODE_ID", "NODE_LAT", "NODE_LON", "NODE_RADIUS_M", "NODE_BASE_URL", "NODE_TOKEN", "CLOUD_URL", "AUTH_MODE",
]  # fmt: skip


def test_valid_configuration(env):
    settings = load_settings(env | {"NODE_BASE_URL": "https://edge.example.org/"})
    assert (settings.node_id, settings.center_lat, settings.radius_m) == ("rome", 41.8902, 10000)
    assert settings.base_url == "https://edge.example.org"
    assert "node-secret" not in repr(settings)


@pytest.mark.parametrize("name", REQUIRED)
@pytest.mark.parametrize("value", [None, "", "  "])
def test_missing_value_is_named(env, name, value):
    env = {k: v for k, v in env.items() if k != name} | ({} if value is None else {name: value})
    with pytest.raises(ConfigError, match=f"^{name}: missing$"):
        load_settings(env)


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("NODE_ID", "Rome"), ("NODE_ID", "rome 1"), ("NODE_LAT", "91"), ("NODE_LAT", "nan"), ("NODE_LON", "-181"),
        ("NODE_RADIUS_M", "0"), ("NODE_RADIUS_M", "inf"), ("NODE_RADIUS_M", "far"),
        ("NODE_BASE_URL", "edge.example.org"),
        ("CLOUD_URL", "https://user:node-secret@cloud.example.org"), ("AUTH_MODE", "none"), ("LOG_LEVEL", "loud"),
        ("SIMULATED_DELAY_MS", "-1"), ("SIMULATED_DELAY_MS", "1001"), ("SIMULATED_DELAY_MS", "slow"),
        ("FIREBASE_PROJECT_ID", "https://example.org"), ("FIREBASE_PROJECT_ID", '"my-project"'),
    ],
)  # fmt: skip
def test_wrong_value_is_named_but_not_shown(env, name, value):
    with pytest.raises(ConfigError) as error:
        load_settings(env | {name: value})
    assert str(error.value).startswith(f"{name}: ")
    assert "node-secret" not in str(error.value)


def test_all_problems_are_reported_together(env):
    del env["NODE_ID"], env["NODE_TOKEN"]
    with pytest.raises(ConfigError) as error:
        load_settings(env | {"AUTH_MODE": "firebase"})
    assert str(error.value).splitlines() == ["NODE_ID: missing", "NODE_TOKEN: missing", "FIREBASE_PROJECT_ID: missing"]


def test_only_firebase_needs_a_project(env):
    assert load_settings(env).firebase_project_id is None
    settings = load_settings(env | {"AUTH_MODE": "firebase", "FIREBASE_PROJECT_ID": "my-project-1"})
    assert settings.firebase_project_id == "my-project-1"


@pytest.mark.parametrize(
    ("change", "expected"),
    [({"NODE_LAT": ""}, "NODE_LAT: missing"), ({"AUTH_MODE": "firebase"}, "FIREBASE_PROJECT_ID: missing")],
)
def test_the_process_stops_with_a_clear_message(env, change, expected):
    result = subprocess.run(
        [sys.executable, "-m", "artlens_edge"], env=os.environ | env | change, capture_output=True, text=True, timeout=30
    )
    assert result.returncode == 2
    assert expected in result.stderr
    assert "Traceback" not in result.stderr
