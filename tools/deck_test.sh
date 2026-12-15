#!/bin/bash
# The engine's two decks: a song on deck 1 alone renders as it does on deck
# 0, and both together are the sum. See tools/deck_test.cpp.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
CPP="$ROOT/app/src/main/cpp"
DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT

LIB=$("$ROOT/tools/host_engine.sh") || exit 1
g++ -O2 -std=c++17 -pthread -I "$CPP" "$ROOT/tools/deck_test.cpp" "$LIB" -o "$DIR/deck_test" || exit 1
"$DIR/deck_test" "$@"
