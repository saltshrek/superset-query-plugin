# The patched Superset image (../superset) plus pytest, for the plugin backend's tests
# (plugin/backend/tests). See plugin-backend-test.sh.
ARG SUPERSET_IMAGE=waxwing-superset:6.1.0
FROM ${SUPERSET_IMAGE}

USER root
RUN uv pip install --no-cache --python /app/.venv/bin/python pytest==8.4.2
USER superset
