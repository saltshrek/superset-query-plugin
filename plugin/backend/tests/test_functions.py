"""GET /extensions/quillfern/sql-examples/code-source/functions

docs/features/019-functions-tab.md, "plugin backend".
"""

from typing import Any

from flask.testing import FlaskClient

from conftest import GAMMA_USER, SQL_LAB_USER

FUNCTIONS = "/extensions/quillfern/sql-examples/code-source/functions"


def get_functions(client: FlaskClient, token: str, **params: str) -> Any:
    return client.get(
        FUNCTIONS, query_string=params, headers={"Authorization": f"Bearer {token}"}
    )


def test_returns_code_sources_catalogue(client, token_for, code_source_body):
    response = get_functions(client, token_for(SQL_LAB_USER))

    assert response.status_code == 200
    assert response.json == {"result": code_source_body("/api/v1/functions")}
    assert [f["name"] for f in response.json["result"]["functions"]] == [
        "haversine_km"
    ]


def test_passes_no_parameters_on(client, token_for, code_source_body):
    response = get_functions(client, token_for(SQL_LAB_USER), limit="1", q="x")

    assert response.status_code == 200
    assert response.json == {"result": code_source_body("/api/v1/functions")}


def test_passes_through_not_ready(client, token_for, code_source_url, not_ready_url):
    code_source_url(not_ready_url)

    response = get_functions(client, token_for(SQL_LAB_USER))

    assert response.status_code == 503
    assert response.json["code"] == "not_ready"


def test_unreachable_code_source_is_a_bad_gateway(client, token_for, code_source_url):
    code_source_url("http://nothing-listens-here.invalid:8080")

    response = get_functions(client, token_for(SQL_LAB_USER))

    assert response.status_code == 502
    assert response.json["message"]


def test_missing_configuration_is_a_server_error(client, token_for, code_source_url):
    code_source_url(None)

    response = get_functions(client, token_for(SQL_LAB_USER))

    assert response.status_code == 500
    assert "SQL_EXAMPLES_CODE_SOURCE_URL" in response.json["message"]


def test_requires_login(client):
    assert client.get(FUNCTIONS).status_code == 401


def test_requires_sql_lab_access(client, token_for):
    response = get_functions(client, token_for(GAMMA_USER))

    assert response.status_code == 403
