#!/data/data/com.termux/files/usr/bin/bash
# GitHub login bina browser khule. Do tareeqe: 1) Token  2) Code (browser haath se kholo)
set -e
pkg install -y git gh >/dev/null 2>&1 || true
if gh auth status >/dev/null 2>&1; then
  echo "Pehle se login hai: $(gh api user -q .login)"
  gh auth setup-git >/dev/null 2>&1 || true
  exit 0
fi
echo "GitHub login ka tareeqa chuno:"
echo "  1) Token (sab se aasaan, browser Termux se nahi khulta)"
echo "  2) Code (Chrome mein github.com/login/device khud kholo)"
read -r -p "Number (1/2): " C </dev/tty
if [ "$C" = "2" ]; then
  gh auth login -h github.com -p https -w </dev/tty || true
else
  echo
  echo "Token banao: github.com > Settings > Developer settings > Personal access tokens"
  echo "> Tokens (classic) > Generate new token (classic) > scopes: repo aur read:org > Generate."
  echo "Token copy karke yahan paste karo (screen par nahi dikhega):"
  read -r -s -p "Token: " T </dev/tty
  echo
  [ -n "$T" ] || { echo "Token khali hai"; exit 1; }
  printf '%s' "$T" | gh auth login -h github.com -p https --with-token
  unset T
fi
gh auth status >/dev/null 2>&1 || { echo "Login nahi hua. Dobara try karo."; exit 1; }
gh auth setup-git >/dev/null 2>&1 || true
echo "Login ho gaya: $(gh api user -q .login)"
