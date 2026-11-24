#!/bin/sh
cd /c/claude/FiguraFork/server && ./gradlew --no-daemon -q shadowJar > build.log 2>&1; rc=$?; grep -E "error:|What went wrong" -A3 build.log | head -30; echo "server rc=$rc"
