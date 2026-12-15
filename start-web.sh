#!/usr/bin/env sh
set -eu
SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
exec java -cp "$SCRIPT_DIR/out/main" com.library.app.Main --web --port 8080 --base-dir "$SCRIPT_DIR" "$@"
