#!/system/bin/sh
set -eu
python=$1
tools=$2
shift 2
export PYTHONPATH="$PYTHONPATH:$tools/nativ/decrypt"
exec "$python" -B "$tools/prepare_game.py" "$@"
