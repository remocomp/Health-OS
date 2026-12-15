#!/usr/bin/env bash
# Fetches whisper.cpp (MIT license) at a pinned commit into third_party/ (not committed). Used locally and by CI.
set -euo pipefail
COMMIT=c331e9ca30b539cb5104150cabd654b6d6cd011c
DIR="$(cd "$(dirname "$0")/.." && pwd)/third_party/whisper.cpp"
if [ -d "$DIR/.git" ] && [ "$(git -C "$DIR" rev-parse HEAD)" = "$COMMIT" ]; then exit 0; fi
rm -rf "$DIR" && mkdir -p "$DIR"
git -C "$DIR" init -q
git -C "$DIR" remote add origin https://github.com/ggml-org/whisper.cpp
git -C "$DIR" fetch -q --depth 1 origin "$COMMIT"
git -C "$DIR" checkout -q FETCH_HEAD
test "$(git -C "$DIR" rev-parse HEAD)" = "$COMMIT"
