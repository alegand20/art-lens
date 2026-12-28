import pytest
from contract import check_error, check_response

POSITION = {"lat": 41.89, "lon": 12.49}


def test_health_is_public(client):
    response = client.get("/v1/health")
    assert response.status_code == 200
    check_response("get", "/v1/health", response)


@pytest.mark.parametrize(
    "header", [None, "", "Bearer", "Bearer ", "Bearer alice", "Bearer test-", "Bearer test-a b", "Basic test-alice"]
)
def test_missing_or_invalid_token(client, header):
    response = client.get("/v1/artworks", params=POSITION, headers={} if header is None else {"Authorization": header})
    check_error(response, 401, "unauthorized")
    check_response("get", "/v1/artworks", response)
    assert response.headers["www-authenticate"] == "Bearer"


def test_valid_token(client, auth):
    assert client.get("/v1/artworks", params=POSITION, headers=auth).status_code == 200
    assert client.get("/v1/user", headers=auth).json() == {"user_id": "alice"}


@pytest.mark.parametrize("params", [{}, {"lat": 41.89}, {"lat": 95.123, "lon": 12.49}, {"lat": "x", "lon": 12.49}])
def test_invalid_data_is_400_and_not_422(client, auth, params):
    response = client.get("/v1/artworks", params=params, headers=auth)
    check_error(response, 400, "invalid_request")
    check_response("get", "/v1/artworks", response)
    assert "95.123" not in response.text


def test_missing_resource(client, auth):
    response = client.get("/v1/references/unknown/thumbnail", headers=auth)
    check_error(response, 404, "not_found")
    check_response("get", "/v1/references/{image_id}/thumbnail", response)


@pytest.mark.parametrize(
    ("code", "status"),
    [("image_too_large", 413), ("busy", 429), ("unavailable", 503), ("cloud_unavailable", 503), ("cloud_timeout", 503)],
)
def test_recognition_errors(client, code, status):
    response = client.post("/v1/recognize", params={"code": code})
    check_error(response, status, code)
    check_response("post", "/v1/recognize", response)


def test_unexpected_failure_does_not_show_details(client):
    response = client.post("/v1/recognize", params={"code": "bug"})
    check_error(response, 503, "unavailable")
    check_response("post", "/v1/recognize", response)
    assert "internal detail" not in response.text


def test_errors_of_the_framework_use_the_same_format(client):
    check_error(client.get("/v1/nothing"), 404, "not_found")
    check_error(client.delete("/v1/health"), 405, "invalid_request")


def test_only_the_contract_is_published(client):
    for path in ("/docs", "/redoc", "/openapi.json"):
        assert client.get(path).status_code == 404
