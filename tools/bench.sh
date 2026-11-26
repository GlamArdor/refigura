#!/bin/sh
# Crowd measurement of any commit with today's test crowd (testdata/), for comparing versions on the same avatars.
# usage: tools/bench.sh <commit> <modes> [vulkan]
#   modes: crowd A/B modes of that commit's game test (e.g. 7,6 for 1.4.6: everything on, no avatars)
# The commit is checked out into build/bench/<commit>; libs/compile and testdata/ are copied in, the avatar source
# is pointed at testdata/ (older test sources read the 1.21.8 profile). Output: build/bench/<commit>-<backend>.log
set -e
cd "$(dirname "$0")/.."
root=$(pwd -W 2>/dev/null || pwd)
commit=$1
modes=$2
backend=${3:-gl}
dir=build/bench/$commit
if [ ! -d "$dir" ]; then
	git worktree add --detach "$dir" "$commit" >/dev/null
fi
mkdir -p "$dir/libs"
[ -d "$dir/libs/compile" ] || cp -r libs/compile "$dir/libs/"
[ -d "$dir/testdata" ] || cp -r testdata "$dir/"
# test avatars from testdata/ in every version
sed -i 's#systemProperty "figuratest.source", "C:/Users/you/AppData/Roaming/ModrinthApp/profiles/ContikRP 1.21.8/figura"#systemProperty "figuratest.source", "'"$root"'/'"$dir"'/testdata"#' "$dir/build.gradle"
# LuaJC before 1.4.7 closes the game on two avatars of the crowd (VerifyError): the fixed LuaJ, nothing else changed
if grep -q "figura-contik5" "$dir/build.gradle"; then
	mkdir -p "$dir/libs/maven/com/github/FiguraMC/luaj/luaj-jse"
	cp -r libs/maven/com/github/FiguraMC/luaj/luaj-jse/3.0.8-figura-contik6 "$dir/libs/maven/com/github/FiguraMC/luaj/luaj-jse/"
	sed -i 's/luaj-jse:${project.luaj}-figura-contik5/luaj-jse:${project.luaj}-figura-contik6/' "$dir/build.gradle"
fi
args="-Pfiguratest.only=crowd -Pfiguratest.rounds=${ROUNDS:-3} -Pfiguratest.warmup=0 -Pfiguratest.modes=$modes"
[ "$backend" = vulkan ] && args="$args -Pfiguratest.vulkan=1"
(cd "$dir" && ./gradlew --no-daemon runClientGameTest $args > bench-build.log 2>&1) || true
out=build/bench/$commit-$backend.log
cp "$dir/build/run/clientGameTest/port26-test.log" "$out" 2>/dev/null || { echo "no test log, see $dir/bench-build.log"; exit 1; }
grep -q "24 of 24 cached avatars load and run" "$out" || echo "WARNING: not all 24 avatars loaded"
sed -n '/averages over/,/^[^ ]/p' "$out" | grep "fps"
