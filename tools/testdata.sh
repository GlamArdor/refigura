#!/bin/sh
# Fills testdata/ (not in git: other players' avatars) with the game test's avatars:
#   testdata/avatars/<own>        the player's own avatar folder, loaded through the local loader
#   $dir/cache/avatars/*.nbt  the crowd, listed by hash in tools/testdata-avatars.txt
# Already present files are kept, so the crowd stays the same between runs.
# tools/testdata.sh heavy: the heavy crowd (physBoneAPI with midRender) into testdata-heavy/, for
# -Pfiguratest.source=<repo>/testdata-heavy
set -e
cd "$(dirname "$0")/.."
PROFILE="${PROFILE:-$APPDATA/ModrinthApp/profiles/ContikRP 1.21.8/figura}"
COLLECTION="${COLLECTION:-$USERPROFILE/Desktop/Figura - вскрытие аватаров/Аватары класть сюда}"
OWN="Пупик в чёрном пальто"
dir=testdata
list=tools/testdata-avatars.txt
if [ "$1" = heavy ]; then dir=testdata-heavy; list=tools/testdata-heavy-avatars.txt; fi
mkdir -p $dir/avatars $dir/cache/avatars
if [ ! -d "$dir/avatars/$OWN" ]; then
	cp -r "$PROFILE/avatars/$OWN" $dir/avatars/
fi
missing=0
while read -r hash; do
	hash=$(printf %s "$hash" | tr -d '\r')
	[ -z "$hash" ] && continue
	case "$hash" in \#*) continue ;; esac
	[ -f "$dir/cache/avatars/$hash.nbt" ] && continue
	for dir in "$COLLECTION" "$PROFILE/cache/avatars"; do
		if [ -f "$dir/$hash.nbt" ]; then cp "$dir/$hash.nbt" $dir/cache/avatars/; break; fi
	done
	[ -f "$dir/cache/avatars/$hash.nbt" ] || { echo "missing $hash"; missing=$((missing + 1)); }
done < $list
echo "$dir: $(ls $dir/cache/avatars | wc -l) crowd avatars, $missing missing"
