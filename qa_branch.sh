#!/data/data/com.termux/files/usr/bin/bash
# Update 01: feature branch + CI workflow + baseline tests + Pull Request (NO merge).
# Run once from the project folder after unzipping ULTRON_qa_foundation_01.zip into it.
set -euo pipefail
cd "$(dirname "$0")"
BR="feature/aira-qa-foundation-01"

command -v gh >/dev/null 2>&1 || pkg install -y gh git
gh auth status >/dev/null 2>&1 || { echo "Pehle bash github_login.sh chalao."; exit 1; }
[ -d .git ] || { echo "Ye git repo nahi hai."; exit 1; }
[ -f .github/workflows/android-ci.yml ] || { echo "android-ci.yml nahi mili; ZIP project folder mein unzip karo."; exit 1; }

# Existing workflows: do not overwrite silently.
OTHER=$(git ls-files .github/workflows | grep -v 'android-ci.yml' || true)
[ -n "$OTHER" ] && { echo "Pehle se ye workflow files maujood hain (unhein dekh lo, duplicate runs ho sakte hain):"; echo "$OTHER"; }

# Protect uncommitted work (gradle.properties is touched by build.sh on every build, so it is ignored here).
DIRTY=$(git status --porcelain --untracked-files=no | grep -v ' gradle.properties$' || true)
if [ -n "$DIRTY" ]; then
  echo "Uncommitted tabdeeliyan hain. Pehle unhein commit ya stash karo:"; echo "$DIRTY"; exit 1
fi

git fetch origin
git checkout main
git pull --ff-only origin main
git rev-parse --verify "$BR" >/dev/null 2>&1 && { echo "Branch $BR pehle se maujood hai."; exit 1; }
git checkout -b "$BR"

# Unit-test dependency (added only if missing).
if ! grep -q 'junit:junit' app/build.gradle.kts; then
  if grep -q 'implementation("com.squareup.okhttp3:okhttp:4.12.0")' app/build.gradle.kts; then
    sed -i '/implementation("com.squareup.okhttp3:okhttp:4.12.0")/a\    testImplementation("junit:junit:4.13.2")' app/build.gradle.kts
  else
    echo "dependencies block mein okhttp line nahi mili; app/build.gradle.kts mein haath se likho:"
    echo '    testImplementation("junit:junit:4.13.2")'; exit 1
  fi
fi
# The test targets Updater.newer / Updater.validRepo; skip it if this version of the app has no such functions.
if ! grep -q 'fun newer' app/src/main/java/com/sara/assistant/Updater.kt 2>/dev/null; then
  echo "Updater.newer nahi mila: UpdaterTest hata raha hoon."; rm -f app/src/test/java/com/sara/assistant/UpdaterTest.kt
fi

git add .github/workflows/android-ci.yml app/src/test app/build.gradle.kts
git commit -m "ci: Android CI workflow (unit tests, debug APK, lint) + baseline Updater tests"
if ! git push -u origin "$BR"; then
  echo
  echo "Push fail hua. Agar message mein 'workflow' scope likha hai: GitHub token mein 'workflow' scope bhi chahiye."
  echo "Naya classic token banao (repo + read:org + workflow), phir bash github_login.sh."
  git checkout main; exit 1
fi

gh pr create --base main --head "$BR" \
  --title "CI: Android build + unit tests + lint (QA foundation 01)" \
  --body "Adds GitHub Actions workflow (PR to main, push to main, manual run): testDebugUnitTest, assembleDebug, lintDebug (non-blocking), artifacts for APK/test/lint reports. Adds baseline UpdaterTest. No app features changed. Not merged: awaiting owner review." || true
PR=$(gh pr view "$BR" --json url -q .url 2>/dev/null || true)

echo "Workflow run ka intezar (har 20 second par check)..."
RUN=""
for i in 1 2 3 4 5 6; do
  sleep 20
  RUN=$(gh run list --branch "$BR" --workflow android-ci.yml --limit 1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)
  [ -n "$RUN" ] && break
done
if [ -n "$RUN" ]; then
  gh run watch "$RUN" --exit-status || true
  echo
  gh run view "$RUN" --json url,conclusion -q '"Run: " + .url + "\nNatija: " + .conclusion'
  echo "Artifacts:"; gh api "repos/{owner}/{repo}/actions/runs/$RUN/artifacts" -q '.artifacts[] | "  " + .name'
else
  echo "Run nazar nahi aaya: GitHub > Actions tab dekho."
fi
echo "Pull Request: ${PR:-(banane mein masla; GitHub par khud banao)}"
git checkout main
echo "Branch $BR push ho gayi; main par wapas aa gaya hoon. PR merge NAHI kiya."
