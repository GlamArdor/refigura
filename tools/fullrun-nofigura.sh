#!/bin/sh
cd /c/claude/_port26/fullrun && ./gradlew --no-daemon runClient > run.log 2>&1; echo "rc=$?"
