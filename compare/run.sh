#!/bin/sh
# usage: compare/run.sh <figura jar> [testdata|testdata-heavy] [label]
# One harness run (compare/harness): the crowd's frame rate on Vulkan with only Fabric API and that jar.
cd "$(dirname "$0")/harness" || exit 1
rm -f run/compare.log
./gradlew --no-daemon runClient -Pjar="$1" -Pcrowd="${2:-testdata}" > run.log 2>&1
grep -E "error:|What went wrong" -A3 run.log | head -8
mkdir -p ../results
label=${3:-$(basename "$1" .jar)}
cp run/compare.log "../results/$label-${2:-testdata}.log" 2>/dev/null
cat run/compare.log
