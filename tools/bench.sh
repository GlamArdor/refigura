#!/bin/sh
# Crowd measurement of any commit on today's test crowds, for comparing versions on the same avatars.
# usage: tools/bench.sh <commit> <mode> [gl|vulkan] [testdata|testdata-heavy]
#   mode: the crowd A/B mode of that commit's game test with everything of that version on
#         (1.4.6: 7, 1.4.7-1.4.9: 8, 1.5.0: 9, 1.5.1 and later: 10); measured alone, steady (no mode before it)
# The commit is checked out into build/bench/<commit>; libs/compile is copied in and the avatars are read from
# this repo's testdata folders (older test sources read the 1.21.8 profile). LuaJ before 1.4.7 closes the game on
# two avatars of the crowd (VerifyError), so those commits get the fixed luaj-jse, nothing else changes.
# Output: build/bench/<commit>-<backend>-<crowd>.log, and the averages line.
set -e
cd "$(dirname "$0")/.."
root=$(pwd -W 2>/dev/null || pwd)
commit=$1
mode=$2
backend=${3:-gl}
crowd=${4:-testdata}
dir=build/bench/$commit
if [ ! -d "$dir" ]; then
	git worktree add --detach "$dir" "$commit" >/dev/null
fi
mkdir -p "$dir/libs"
[ -d "$dir/libs/compile" ] || cp -r libs/compile "$dir/libs/"
python - "$dir/build.gradle" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p, 'rb').read().decode('utf8')
# any fixed avatar source becomes the -Pfiguratest.source property
s = re.sub(r'systemProperty "figuratest\.source", "[^"]*"', 'systemProperty "figuratest.source", findProperty("figuratest.source")', s)
if 'figura-contik5' in s:
    s = s.replace('luaj-jse:${project.luaj}-figura-contik5', 'luaj-jse:${project.luaj}-figura-contik6')
open(p, 'wb').write(s.encode('utf8'))
PY
if [ ! -d "$dir/libs/maven/com/github/FiguraMC/luaj/luaj-jse/3.0.8-figura-contik6" ]; then
	mkdir -p "$dir/libs/maven/com/github/FiguraMC/luaj/luaj-jse"
	cp -r libs/maven/com/github/FiguraMC/luaj/luaj-jse/3.0.8-figura-contik6 "$dir/libs/maven/com/github/FiguraMC/luaj/luaj-jse/"
fi
args="-Pfiguratest.only=crowd -Pfiguratest.rounds=${ROUNDS:-3} -Pfiguratest.warmup=0 -Pfiguratest.modes=$mode -Pfiguratest.source=$root/$crowd"
[ "$backend" = vulkan ] && args="$args -Pfiguratest.vulkan=1"
(cd "$dir" && ./gradlew --no-daemon runClientGameTest $args > bench-build.log 2>&1) || true
out=build/bench/$commit-$backend-$crowd.log
cp "$dir/build/run/clientGameTest/port26-test.log" "$out" 2>/dev/null || { echo "no test log, see $dir/bench-build.log"; exit 1; }
grep -q "24 of 24 cached avatars load and run" "$out" || echo "WARNING: not all 24 avatars loaded"
sed -n '/averages over/,$p' "$out" | grep "fps" | grep -v "no avatars"
