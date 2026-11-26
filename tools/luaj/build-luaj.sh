#!/bin/sh
# Builds the patched LuaJ jars into libs/maven:
#   luaj-core: tools/luaj/DebugLib.java (no lock per instruction, instruction counting for compiled Lua,
#              globals of the counting threads in a field, ConstantStrings pool)
#   luaj-jse:  tools/luaj/Java{Loader,Builder,Gen}.java, ProtoInfo.java (LuaJC under a mod class loader,
#              counting instructions, no quadratic pass over big functions, pooled string constants)
#   bcel:      BCEL 6.6.1 for LuaJC
# over Figura's LuaJ 3.0.8-figura from the gradle cache. All three are moved into Figura's packages
# (tools/luaj/Relocate.java: org.luaj.vm2 -> org.figuramc.luaj.vm2, org.apache.bcel -> org.figuramc.bcel), because
# other mods ship unrelocated copies of both (Axiom) and the game mixed their classes with ours.
set -e
root=$(cd "$(dirname "$0")/../.." && pwd)
corever=3.0.8-figura-contik4
jsever=3.0.8-figura-contik6
bcelver=6.6.1-figura-contik1
cache=~/.gradle/caches/modules-2
orig_core=$(find $cache -name "luaj-core-3.0.8-figura.jar" | head -1)
orig_jse=$(find $cache -name "luaj-jse-3.0.8-figura.jar" | head -1)
bcel=$(find $cache -name "bcel-6.6.1.jar" | head -1)
lang3=$(find $cache -name "commons-lang3-*.jar" ! -name "*sources*" | head -1)
[ -n "$orig_core" ] && [ -n "$orig_jse" ] && [ -n "$bcel" ] || { echo "LuaJ or BCEL jars missing from the gradle cache"; exit 1; }
java=$(find ~/.gradle/jdks -maxdepth 3 -name java.exe -o -maxdepth 3 -name java -type f | grep 25 | head -1)
bin=$(dirname "$java")
sep=";"; [ "$(uname -s)" = "Linux" ] && sep=":"
work=$(mktemp -d)
w() { cygpath -w "$1" 2>/dev/null || echo "$1"; }
asm=$(find $cache -name "asm-9.9.jar" | head -1)
asmc=$(find $cache -name "asm-commons-9.9.jar" | head -1)
[ -n "$asm" ] && [ -n "$asmc" ] || { echo "ASM 9.9 jars missing from the gradle cache"; exit 1; }

publish() { # artifact version classesdir
	dest="$root/libs/maven/com/github/FiguraMC/luaj/$1/$2"
	mkdir -p "$dest"
	rm -f "$dest/$1-$2.jar"
	if [ -d "$3" ]; then
		(cd "$3" && "$bin/jar" cf "$(w "$work/$1.jar")" .)
	else
		cp "$3" "$work/$1.jar"
	fi
	"$bin/java" -cp "$(w "$asm")$sep$(w "$asmc")" "$(w "$root/tools/luaj/Relocate.java")" "$(w "$work/$1.jar")" "$(w "$dest/$1-$2.jar")"
	cat > "$dest/$1-$2.pom" <<POM
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.github.FiguraMC.luaj</groupId>
  <artifactId>$1</artifactId>
  <version>$2</version>
</project>
POM
	echo "built $dest/$1-$2.jar"
}

# core
mkdir -p "$work/core" "$work/coreout"
(cd "$work/core" && "$bin/jar" xf "$(w "$orig_core")")
"$bin/javac" --release 8 -nowarn -Xlint:-options -cp "$(w "$work/core")" -d "$(w "$work/coreout")" "$(w "$root/tools/luaj/DebugLib.java")" "$(w "$root/tools/luaj/ConstantStrings.java")"
cp -r "$work/coreout/org" "$work/core/"
publish luaj-core $corever "$work/core"

# jse
mkdir -p "$work/jse" "$work/jseout"
(cd "$work/jse" && "$bin/jar" xf "$(w "$orig_jse")")
"$bin/javac" --release 8 -nowarn -Xlint:-options -cp "$(w "$work/core")$sep$(w "$work/jse")$sep$(w "$bcel")$sep$(w "$lang3")" -d "$(w "$work/jseout")" \
	"$(w "$root/tools/luaj/JavaLoader.java")" "$(w "$root/tools/luaj/JavaBuilder.java")" "$(w "$root/tools/luaj/JavaGen.java")" "$(w "$root/tools/luaj/ProtoInfo.java")"
cp -r "$work/jseout/org" "$work/jse/"
publish luaj-jse $jsever "$work/jse"

# bcel
publish bcel $bcelver "$bcel"
rm -rf "$work"
