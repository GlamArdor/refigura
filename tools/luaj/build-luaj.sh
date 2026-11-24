#!/bin/sh
# Builds the patched luaj-core (tools/luaj/DebugLib.java over Figura's LuaJ 3.0.8-figura) into libs/maven.
set -e
root=$(cd "$(dirname "$0")/../.." && pwd)
ver=3.0.8-figura-contik1
orig=$(find ~/.gradle/caches/modules-2 -name "luaj-core-3.0.8-figura.jar" | head -1)
[ -n "$orig" ] || { echo "original luaj-core not in the gradle cache, build once with the original first"; exit 1; }
java=$(find ~/.gradle/jdks -maxdepth 3 -name java.exe -o -maxdepth 3 -name java -type f | grep 25 | head -1)
bin=$(dirname "$java")
work=$(mktemp -d)
mkdir "$work/classes" "$work/out"
(cd "$work/classes" && "$bin/jar" xf "$orig")
"$bin/javac" --release 8 -nowarn -Xlint:-options -cp "$work/classes" -d "$work/out" "$root/tools/luaj/DebugLib.java"
cp -r "$work/out/org" "$work/classes/"
dest="$root/libs/maven/com/github/FiguraMC/luaj/luaj-core/$ver"
mkdir -p "$dest"
rm -f "$dest/luaj-core-$ver.jar"
(cd "$work/classes" && "$bin/jar" cf "$dest/luaj-core-$ver.jar" .)
cat > "$dest/luaj-core-$ver.pom" <<POM
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.github.FiguraMC.luaj</groupId>
  <artifactId>luaj-core</artifactId>
  <version>$ver</version>
</project>
POM
rm -rf "$work"
echo "built $dest/luaj-core-$ver.jar"
