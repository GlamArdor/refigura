#!/bin/sh
# usage: tools/build.sh [task]; prints only compiler errors
cd /c/claude/FiguraFork || exit 1
task=${1:-build}
./gradlew --no-daemon $task $GRADLE_ARGS > build.log 2>&1
rc=$?
grep -E "error:|FAILURE|What went wrong" -A2 build.log | grep -vE "^--$" | head -${LINES_MAX:-60}
echo "errors: $(grep -cE 'error:' build.log)  rc=$rc"
