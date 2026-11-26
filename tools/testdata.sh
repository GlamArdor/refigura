#!/bin/sh
# Fills testdata/ (not in git: other players' avatars) with the game test's avatars:
#   testdata/avatars/<own>        the player's own avatar folder, loaded through the local loader
#   testdata/cache/avatars/*.nbt  the crowd, listed by hash in tools/testdata-avatars.txt
# Already present files are kept, so the crowd stays the same between runs.
set -e
cd "$(dirname "$0")/.."
PROFILE="${PROFILE:-$APPDATA/ModrinthApp/profiles/ContikRP 1.21.8/figura}"
COLLECTION="${COLLECTION:-$USERPROFILE/Desktop/Figura - вскрытие аватаров/Аватары класть сюда}"
OWN="Пупик в чёрном пальто"
mkdir -p testdata/avatars testdata/cache/avatars
if [ ! -d "testdata/avatars/$OWN" ]; then
	cp -r "$PROFILE/avatars/$OWN" testdata/avatars/
fi
missing=0
while read -r hash; do
	hash=$(printf %s "$hash" | tr -d '\r')
	[ -z "$hash" ] && continue
	case "$hash" in \#*) continue ;; esac
	[ -f "testdata/cache/avatars/$hash.nbt" ] && continue
	for dir in "$COLLECTION" "$PROFILE/cache/avatars"; do
		if [ -f "$dir/$hash.nbt" ]; then cp "$dir/$hash.nbt" testdata/cache/avatars/; break; fi
	done
	[ -f "testdata/cache/avatars/$hash.nbt" ] || { echo "missing $hash"; missing=$((missing + 1)); }
done < tools/testdata-avatars.txt
echo "testdata: $(ls testdata/cache/avatars | wc -l) crowd avatars, $missing missing"
