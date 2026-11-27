#!/bin/sh
# usage: tools/gametest.sh <log name> <gradle args...>: runs the client game test, keeps its log in build/<log name>.log
cd /c/claude/FiguraFork || exit 1
name=$1; shift
./gradlew --no-daemon runClientGameTest "$@" > build/$name-build.log 2>&1
cp build/run/clientGameTest/port26-test.log build/$name.log 2>/dev/null
grep -E "FAIL|PASS|natives:|avatars with known|verify:|static parts:|avatars:|vertices per frame" build/$name.log | tail -40
