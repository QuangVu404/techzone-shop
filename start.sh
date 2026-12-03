#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
PYTHON=''
for candidate in python3.11 python3 python; do
    if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys; sys.exit(0 if sys.version_info[:2] == (3,11) else 1)' 2>/dev/null; then
        PYTHON=$candidate
        break
    fi
done
if [ -z "$PYTHON" ]; then
    echo 'FAILED: Python 3.11 and Docker Compose v2 are required. See docs/STARTUP_GUIDE.md.' >&2
    exit 1
fi
exec "$PYTHON" "$ROOT/tools/primary.py" "$@"
