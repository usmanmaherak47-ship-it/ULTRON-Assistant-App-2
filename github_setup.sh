#!/data/data/com.termux/files/usr/bin/bash
# Ek baar: naya GitHub repo banata hai (purane repos ko haath nahi lagata) aur ULTRON code upload karta hai.
# Usage: bash github_setup.sh [repo-naam]     (default: ULTRON-Assistant-App)
set -e
cd "$(dirname "$0")"
BASE="${1:-ULTRON-Assistant-App}"
pkg install -y git gh termux-tools >/dev/null 2>&1 || pkg install -y git gh
export BROWSER=termux-open-url
bash "$(dirname "$0")/github_login.sh"
gh auth setup-git >/dev/null 2>&1 || true
OWNER="$(gh api user -q .login)"
echo "Login account: $OWNER"
NAME="$BASE"; N=2
while gh repo view "$OWNER/$NAME" >/dev/null 2>&1; do
  echo "'$NAME' pehle se maujood hai, chhod raha hoon."
  NAME="$BASE-$N"; N=$((N+1))
done
echo "Naya repo banega: $OWNER/$NAME (public)"
read -r -p "Banau? (y/n): " A </dev/tty
[ "$A" = "y" ] || { echo "Ruk gaya, kuch nahi bana."; exit 0; }
git config --global user.name  >/dev/null 2>&1 || git config --global user.name  "$OWNER"
git config --global user.email >/dev/null 2>&1 || git config --global user.email "$OWNER@users.noreply.github.com"
[ -d .git ] || git init -b main
git remote remove origin >/dev/null 2>&1 || true
git add -A
git commit -m "ULTRON initial upload" || true
gh repo create "$OWNER/$NAME" --public --source=. --remote=origin --push
echo
echo "Tayyar: https://github.com/$OWNER/$NAME"
echo "ULTRON app: Settings > About > GitHub repo badlo  ->  $OWNER/$NAME"
