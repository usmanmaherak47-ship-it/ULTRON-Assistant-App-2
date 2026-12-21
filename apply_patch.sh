#!/data/data/com.termux/files/usr/bin/bash
# Sirf badli hui files lagao aur GitHub par bhejo (git sirf farq bhejta hai, poora project nahi).
# Usage: bash apply_patch.sh <patch.zip> "kya badla" [release]
#   release likhne par APK bhi build ho kar GitHub Release banti hai (app Check for Updates se utha legi)
set -e
cd "$(dirname "$0")"
ZIP="$1"; MSG="${2:-update}"; MODE="$3"
[ -f "$ZIP" ] || { echo "Patch zip nahi mili: $ZIP"; exit 1; }
[ -d .git ] || { echo "Pehle bash github_setup.sh chalao."; exit 1; }
TMP="$(mktemp -d)"
unzip -oq "$ZIP" -d "$TMP"
SRC="$TMP"; [ -d "$TMP/ULTRON" ] && SRC="$TMP/ULTRON"
echo "Ye files lag rahi hain:"
(cd "$SRC" && find . -type f ! -name ".delete_list" | sed 's|^\./||')
if [ -f "$SRC/.delete_list" ]; then
  while IFS= read -r f; do
    case "$f" in ""|*..*|/*) continue;; esac
    [ -e "$f" ] && { rm -f "$f"; echo "hata di: $f"; }
  done < "$SRC/.delete_list"
  rm -f "$SRC/.delete_list"
fi
cp -a "$SRC"/. .
rm -rf "$TMP"
git add -A
git status --short
git commit -m "$MSG" || echo "Koi tabdeeli nahi thi."
git push
echo "GitHub par chala gaya."
if [ "$MODE" = "release" ]; then bash release.sh "$MSG"; fi
