#!/usr/bin/env bash
# Creates the key that signs release APKs and stores it as GitHub Actions
# secrets. Run once. Android only installs an update signed with the same key,
# so back up the folder this prints.
set -euo pipefail

repository="denote-io/denote-android"
folder="${DENOTE_SIGNING_DIR:-$HOME/.denote-android-signing}"

for tool in keytool openssl gh base64; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 1; }
done
if [[ -e "$folder/release.p12" ]]; then
  echo "$folder/release.p12 already exists; uploading that key." >&2
else
  umask 077
  mkdir -p "$folder"
  openssl rand -hex 24 >"$folder/password"
  keytool -genkeypair -keystore "$folder/release.p12" -storetype PKCS12 \
    -storepass:file "$folder/password" -alias denote -keyalg RSA -keysize 4096 \
    -validity 36500 -dname "CN=Denote"
fi

base64 <"$folder/release.p12" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repository"
tr -d '\n' <"$folder/password" | gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repository"
echo "Done. Back up $folder: losing it means no more updates to installed apps."
