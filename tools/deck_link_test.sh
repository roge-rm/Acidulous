#!/bin/bash
# The set's Link start and stop across a song-end change, against a second
# Link peer in the same process. See tools/deck_link_test.cpp.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
CPP="$ROOT/app/src/main/cpp"
DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT

LIB=$("$ROOT/tools/host_engine.sh") || exit 1
g++ -O2 -std=c++17 -w -pthread -DLINK_PLATFORM_LINUX=1 -DASIO_STANDALONE \
    -I "$CPP" -I "$ROOT/tools" -I "$CPP/third_party/link/include" -I "$CPP/third_party/asio/include" \
    "$ROOT/tools/deck_link_test.cpp" "$CPP/platform/link/LinkTimebase.cpp" "$LIB" -o "$DIR/deck_link_test" || exit 1
"$DIR/deck_link_test" "$@"
