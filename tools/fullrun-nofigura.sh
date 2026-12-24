#!/bin/sh
cd "$(dirname "$0")/../.."/_port26/fullrun && ./gradlew --no-daemon runClient > run.log 2>&1; echo "rc=$?"
