#!/usr/bin/env bash
# Run locally on a trusted computer. Never commit the private key or password.
set -euo pipefail
umask 077
repo="overjizyday/MyRoutine"
dir="$HOME/.config/myroutine-signing"
key="$dir/myroutine.p12"
passfile="$dir/password"
alias="myroutine"

for cmd in gh keytool python3 base64; do
    command -v "$cmd" >/dev/null || { echo "Required command missing: $cmd" >&2; exit 1; }
done
gh auth status --hostname github.com
names="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
required=(MYROUTINE_KEYSTORE_B64 MYROUTINE_STORE_PASSWORD MYROUTINE_KEY_ALIAS MYROUTINE_KEY_PASSWORD)
count=0
for name in "${required[@]}"; do
    if grep -Fxq "$name" <<< "$names"; then count=$((count+1)); fi
done
if [ "$count" -eq 4 ]; then
    echo "All signing secrets already exist. Not replacing any key."
    exit 0
fi
if [ "$count" -ne 0 ]; then
    echo "Partial signing secrets exist. Stop to avoid replacing an existing signing key. Restore the original key and complete the missing secrets manually." >&2
    exit 1
fi
mkdir -p "$dir"
chmod 700 "$dir"
if [ ! -e "$key" ] && [ ! -e "$passfile" ]; then
    python3 -c 'import secrets; print(secrets.token_hex(32))' > "$passfile"
    export MYROUTINE_SIGN_PASSWORD="$(cat "$passfile")"
    keytool -genkeypair -storetype PKCS12 -keystore "$key" \
        -alias "$alias" -keyalg RSA -keysize 3072 -validity 10000 \
        -dname "CN=MyRoutine, O=Personal" \
        -storepass:env MYROUTINE_SIGN_PASSWORD -keypass:env MYROUTINE_SIGN_PASSWORD
elif [ ! -f "$key" ] || [ ! -f "$passfile" ]; then
    echo "Incomplete local backup. Do not overwrite it; inspect $dir." >&2
    exit 1
fi
chmod 600 "$key" "$passfile"
export MYROUTINE_SIGN_PASSWORD="$(cat "$passfile")"
keytool -list -storetype PKCS12 -keystore "$key" -alias "$alias" -storepass:env MYROUTINE_SIGN_PASSWORD >/dev/null
base64 < "$key" | tr -d '\r\n' | gh secret set MYROUTINE_KEYSTORE_B64 --repo "$repo"
printf '%s' "$MYROUTINE_SIGN_PASSWORD" | gh secret set MYROUTINE_STORE_PASSWORD --repo "$repo"
printf '%s' "$alias" | gh secret set MYROUTINE_KEY_ALIAS --repo "$repo"
printf '%s' "$MYROUTINE_SIGN_PASSWORD" | gh secret set MYROUTINE_KEY_PASSWORD --repo "$repo"
unset MYROUTINE_SIGN_PASSWORD
echo "Signing secrets registered. Back up $dir securely. Do not share it."
echo "Start a new build: gh workflow run build.yml --repo $repo --ref main"
