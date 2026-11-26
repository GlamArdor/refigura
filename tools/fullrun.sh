#!/bin/sh
cd /c/claude/FiguraFork/fullrun && ./gradlew --no-daemon runClient --no-configuration-cache $FULLRUN_ARGS > run.log 2>&1; rc=$?; grep -E "error:|What went wrong" -A3 run.log | head -20; echo "fullrun rc=$rc"
