#!/bin/sh
# 크라운 기록·번역 글 다루기 시험 (PC, 안드로이드 없이)
set -e
HERE=$(cd "$(dirname "$0")" && pwd); REPO=$(cd "$HERE/../../.." && pwd); T=$(mktemp -d)
javac -encoding UTF-8 -d "$T" "$REPO/hub/android/app/src/main/java/io/github/hugdoublek/rw6hub/CrownText.java" "$HERE/T.java"
java -Dfile.encoding=UTF-8 -cp "$T" T "$T"
rm -rf "$T"
