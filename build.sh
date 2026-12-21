#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

ENV_FILE="$HOME/.sara_env"
if [ -f "$ENV_FILE" ]; then
  # shellcheck disable=SC1090
  . "$ENV_FILE"
else
  echo "ULTRON build environment missing. Run bash setup.sh once on this Termux install."
  exit 1
fi

cd "$(dirname "$0")"

if [ -x "$HOME/gradle-8.9/bin/gradle" ]; then
  GRADLE="$HOME/gradle-8.9/bin/gradle"
else
  GRADLE="$(command -v gradle || true)"
fi
if [ -z "$GRADLE" ] || [ ! -x "$GRADLE" ]; then
  echo "Gradle not found. Run bash setup.sh once."
  exit 1
fi

GRADLE_VERSION=$("$GRADLE" --version | sed -n 's/^Gradle \([0-9][0-9.]*\)$/\1/p' | head -n 1)
if [ "$GRADLE_VERSION" != "8.9" ]; then
  echo "Gradle 8.9 required; found ${GRADLE_VERSION:-unknown}. Run bash setup.sh to install the supported version."
  exit 1
fi

if [ -z "${ANDROID_HOME:-}" ] || [ ! -d "$ANDROID_HOME" ]; then
  echo "Android SDK not found. Run bash setup.sh once."
  exit 1
fi

echo "sdk.dir=$ANDROID_HOME" > local.properties
if ! grep -q 'android.aapt2FromMavenOverride' gradle.properties; then
  echo "android.aapt2FromMavenOverride=$PREFIX/bin/aapt2" >> gradle.properties
fi

"$GRADLE" clean assembleDebug --no-daemon --stacktrace
APK="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -f "$APK" ]; then
  echo "Build completed but APK was not found at $APK"
  exit 1
fi
OUT="$HOME/storage/downloads"
[ -d "$OUT" ] || OUT="$HOME"
cp "$APK" "$OUT/ULTRON.apk"
echo "APK ready: $OUT/ULTRON.apk"
