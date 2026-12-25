#!/data/data/com.termux/files/usr/bin/bash
# Naya version publish: build -> git push -> GitHub Release + APK. App "Check for Updates" se utha legi.
# Usage: bash release.sh "kya badla"      (pehle app/build.gradle.kts mein versionName/versionCode barhao)
set -e
cd "$(dirname "$0")"
VER="$(sed -n 's/.*versionName = ciVersionName ?: "\(.*\)".*/\1/p' app/build.gradle.kts | head -n 1)"
[ -n "$VER" ] || VER="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -n 1)"
NOTES="${1:-ULTRON v$VER}"
[ -n "$VER" ] || { echo "versionName nahi mila"; exit 1; }
if gh release view "v$VER" >/dev/null 2>&1; then
  echo "v$VER pehle se release hai. app/build.gradle.kts mein versionName (aur versionCode) barhao."
  exit 1
fi
bash build.sh
APK="$HOME/storage/downloads/ULTRON.apk"
[ -f "$APK" ] || APK="$HOME/ULTRON.apk"
[ -f "$APK" ] || { echo "APK nahi mili"; exit 1; }
git add -A
git commit -m "v$VER: $NOTES" || true
git push
gh release create "v$VER" "$APK#ULTRON.apk" --title "ULTRON v$VER" --notes "$NOTES"
echo "Release v$VER live. Phone par ULTRON > Settings > About > Check for Updates."
