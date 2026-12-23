#!/usr/bin/env bash
# Makes WellShare's permanent signing key and saves it in this repository's Actions secrets.
# Run it once, in a GitHub Codespace:   bash setup-key.sh
#
# The key and its password never leave the codespace, except as encrypted GitHub secrets
# and the backup file you download. Nothing is committed, and nothing secret is printed.
set -euo pipefail
umask 077
cd "$(dirname "$0")"

DIR="signing-key"
JKS="$DIR/wellshare.jks"
PASSFILE="$DIR/password.txt"
BACKUP="$DIR/wellshare-key-backup.zip"
ALIAS="wellshare"

say()  { printf '\n%s\n' "$*"; }
stop() { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

REPO="${GITHUB_REPOSITORY:-$(git remote get-url origin | sed -E 's#^.*github\.com[:/]##; s#\.git$##')}"
command -v gh >/dev/null || stop "the GitHub command line tool (gh) is missing. Run this in a GitHub Codespace."
if ! command -v keytool >/dev/null; then
  say "Installing Java..."
  sudo apt-get update -qq && sudo apt-get install -y -qq default-jre-headless >/dev/null
fi
for F in "$JKS" "$PASSFILE" "$BACKUP"; do
  git check-ignore -q "$F" || stop "$F is not in .gitignore, so it could be committed by mistake."
done

# 1. Sign in. A codespace's own token can't save secrets, so this asks for yours. It's
#    kept in a temporary folder and deleted when the script ends.
unset GITHUB_TOKEN GH_TOKEN
GH_CONFIG_DIR="$(mktemp -d)"
export GH_CONFIG_DIR
trap 'rm -rf -- "${GH_CONFIG_DIR:?}"' EXIT
say "Step 1 of 3: sign in to GitHub
Copy the code shown below, open https://github.com/login/device and enter it there."
gh auth login --hostname github.com --git-protocol https --web || stop "the GitHub sign-in didn't finish. Run the script again."

# 2. Never replace a key that is already in use: phones would refuse every later update.
SAVED="$(gh secret list --repo "$REPO" --json name --jq '.[].name')" || stop "this GitHub account can't manage the secrets of $REPO."
if grep -qx ANDROID_KEYSTORE_BASE64 <<<"$SAVED" && [ ! -f "$JKS" ]; then
  stop "$REPO already has a signing key. It was not changed."
fi

say "Step 2 of 3: making the key"
if [ -f "$JKS" ] && [ -f "$PASSFILE" ]; then
  echo "Using the key this codespace already made."
else
  mkdir -p "$DIR"
  openssl rand -hex 24 | tr -d '\n' > "$PASSFILE"
  KS_PASS="$(cat "$PASSFILE")" keytool -genkeypair -keystore "$JKS" -storetype PKCS12 -alias "$ALIAS" \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=WellShare" -storepass:env KS_PASS >/dev/null 2>&1 \
    || stop "the key could not be made. Delete the $DIR folder and run this again."
fi
KS_PASS="$(cat "$PASSFILE")" keytool -list -keystore "$JKS" -alias "$ALIAS" -storepass:env KS_PASS >/dev/null 2>&1 \
  || stop "the key can't be opened with its password. Delete the $DIR folder and run this again."
python3 - "$BACKUP" "$JKS" "$PASSFILE" <<'PY'
import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    for f in sys.argv[2:]:
        z.write(f, os.path.basename(f))
PY

say "Step 3 of 3: saving it in GitHub"
base64 < "$JKS" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$REPO"
gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$REPO" < "$PASSFILE"
printf '%s' "$ALIAS" | gh secret set ANDROID_KEY_ALIAS --repo "$REPO"
gh secret set ANDROID_KEY_PASSWORD --repo "$REPO" < "$PASSFILE"
SAVED="$(gh secret list --repo "$REPO" --json name --jq '.[].name')"
for S in ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
  grep -qx "$S" <<<"$SAVED" || stop "$S was not saved. Run the script again."
done

say "DONE. All four secrets are saved.

One last thing: download the backup now.
  In the file list, open the folder $DIR, press and hold (or right-click)
  wellshare-key-backup.zip, and choose Download.
Keep it somewhere private, and don't send it to anyone. Without it, the key can't be
recovered if the GitHub secrets are ever lost. Then you can delete this codespace."
