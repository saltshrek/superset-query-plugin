#!/usr/bin/env bash
# Checks the patched Superset image (docs/features/017-superset-image.md):
# that it's a drop-in for apache/superset:6.1.0, started as a test harness
# would start that (its own config and command), and that it serves the
# patched SQL Lab.
#
#   superset/image-test.sh
#
# Needs Docker, curl and python3. IMAGE=<tag> tests an existing image
# instead of building one. Takes a minute or two beyond the build:
# Superset migrates a fresh metadata database.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
image=${IMAGE:-}
if [[ -z $image ]]; then
  image=waxwing-superset:image-test
  echo "Building the image"
  docker build -q -t "$image" "$here" >/dev/null
fi

fail() { echo "FAIL: $*" >&2; exit 1; }

work=$(mktemp -d)
container=
cleanup() {
  [[ -n $container ]] && docker rm -f "$container" >/dev/null 2>&1
  rm -rf "$work"
}
trap cleanup EXIT

in_image() { docker run --rm --entrypoint bash "$image" -c "$1"; }

echo "It runs as superset (uid 1000), with upstream's Python, CLI and entrypoint"
[[ $(in_image 'id -un; id -u') == $'superset\n1000' ]] || fail "not running as superset/1000"
in_image 'test "$(command -v superset)" = /app/.venv/bin/superset' \
  || fail "superset CLI isn't /app/.venv/bin/superset"
in_image 'test -x /usr/bin/run-server.sh' || fail "no /usr/bin/run-server.sh"

# Except ../service-worker.js, outside the assets: upstream's manifest names
# it too, and upstream's image doesn't have it either.
echo "Every asset the frontend manifest names is in the image"
in_image 'cd /app/superset/static/assets && /app/.venv/bin/python -c "
import json, os, sys
manifest = json.load(open(\"manifest.json\"))
names = [f for entry in manifest[\"entrypoints\"].values() for files in entry.values() for f in files]
names = [n.split(\"/static/assets/\")[-1] for n in names]
missing = [n for n in names if not n.startswith(\"../\") and not os.path.exists(n)]
sys.exit(\"missing: %s\" % missing if missing else 0)
"' || fail "the manifest names files that aren't there"

echo "The patch's view location is in the built frontend"
patched=$(in_image 'cd /app/superset/static/assets && grep -l "sqllab.leftSidebarBottom" *.js | head -1')
[[ -n $patched ]] || fail "no built asset mentions sqllab.leftSidebarBottom"

# Configured as a harness would: its own config file and command, extensions
# on, an extensions directory. Port 8088, as upstream.
mkdir -p "$work/extensions"
cat >"$work/superset_config.py" <<'PY'
SECRET_KEY = "image-test-only"
SQLALCHEMY_DATABASE_URI = "sqlite:////app/superset_home/superset.db"
FEATURE_FLAGS = {"ENABLE_EXTENSIONS": True}
EXTENSIONS_PATH = "/app/extensions"
PY
chmod -R a+rX "$work"

container=$(docker run -d \
  -v "$work/superset_config.py:/app/test/superset_config.py:ro" \
  -v "$work/extensions:/app/extensions:ro" \
  -e SUPERSET_CONFIG_PATH=/app/test/superset_config.py \
  -p 127.0.0.1::8088 \
  "$image" \
  bash -c 'superset db upgrade >/dev/null 2>&1 \
    && superset fab create-admin --username admin --password admin \
         --firstname a --lastname a --email a@example.com >/dev/null 2>&1 \
    && superset init >/dev/null 2>&1 \
    && exec /usr/bin/run-server.sh')
port=$(docker port "$container" 8088 | head -1 | sed 's/.*://')
superset=http://127.0.0.1:$port

echo "Superset starts with its own config and command"
for _ in $(seq 180); do
  [[ $(curl -s -o /dev/null -w '%{http_code}' "$superset/health") == 200 ]] && break
  [[ $(docker inspect -f '{{.State.Running}}' "$container") == true ]] \
    || { docker logs "$container" >&2; fail "the container exited"; }
  sleep 1
done
[[ $(curl -s "$superset/health") == OK ]] || { docker logs "$container" >&2; fail "/health never answered OK"; }

token=$(curl -fsS -X POST "$superset/api/v1/security/login" \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin","provider":"db"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])') \
  || fail "could not log in"

# Superset reads its version from the built frontend's package.json.
echo "It reports Superset 6.1.0"
version=$(docker exec "$container" python -c \
  'from superset import config; print(config.VERSION_STRING)' 2>/dev/null | tail -1)
[[ $version == 6.1.0 ]] || fail "version is '$version', expected 6.1.0"

echo "Extensions are on, read from EXTENSIONS_PATH"
code=$(curl -s -o /dev/null -w '%{http_code}' "$superset/api/v1/extensions/" -H "Authorization: Bearer $token")
[[ $code == 200 ]] || fail "/api/v1/extensions/ answered $code, expected 200"

echo "It serves the patched frontend"
served=$(curl -fsS "$superset/static/assets/$patched") || fail "could not fetch /static/assets/$patched"
[[ $served == *sqllab.leftSidebarBottom* ]] || fail "/static/assets/$patched doesn't have the patch"

echo "OK"
