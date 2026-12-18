#!/bin/bash
# A parameter burst past the engine's queue all arrives, in order
# (param_backlog_test.cpp). Built from patch_chain_test.sh's objects in
# build/engine-replay, as host_getters_test.sh is.
set -u
set -o pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
. "$ROOT/tools/build_dir.sh"
CPP="$ROOT/app/src/main/cpp"
OUT="$BUILD/engine-replay"
"$ROOT/tools/patch_chain_test.sh" > /dev/null 2>&1 || { echo "  FAIL patch_chain_test.sh did not build"; exit 1; }
INCLUDES="-I $CPP/platform/lines -I $CPP/platform/desktop -I $CPP/platform/web -I $CPP -I $CPP/platform -I $CPP/third_party/lame/include"
objs=$(ls "$OUT"/*.o | grep -v -e tools_ -e engine_replay)
g++ -O1 -fPIC -std=c++17 -pthread $INCLUDES "$ROOT/tools/param_backlog_test.cpp" $objs \
    "$BUILD/lame-host/libmp3lame.a" -lm -o "$OUT/param_backlog_test" || exit 1
"$OUT/param_backlog_test" 2>&1 | grep -v "^[IE]/"
