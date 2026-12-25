#!/usr/bin/env bash
# Puts the key that signs release APKs in ~/.signing/denote-android and in the Actions secrets of the
# GitHub repository that `origin` points to. Running it again uploads the same key.
#
# Android only installs an update signed with the same key, so this never creates a second key for
# denote-io/denote-android. A fork gets its own key, which signs only the fork's releases.
#
# With --local it creates a key for builds of your own, on this computer only, and leaves GitHub alone.
set -euo pipefail

upstream="denote-io/denote-android"
folder="${SIGNING_DIR:-$HOME/.signing}/denote-android"
keystore="$folder/release.p12"
root="$(cd "$(dirname "$0")/.." && pwd)"

fail() {
  echo "$*" >&2
  exit 1
}

local_only=false
case "$*" in
  "") ;;
  --local) local_only=true ;;
  *) fail "Usage: $0 [--local]" ;;
esac
for tool in base64 keytool openssl; do
  command -v "$tool" >/dev/null || fail "Missing $tool"
done
if ! $local_only; then
  for tool in gh git; do
    command -v "$tool" >/dev/null || fail "Missing $tool"
  done
  origin="$(git -C "$root" remote get-url origin)"
  repository="$(gh repo view "$origin" --json nameWithOwner --jq .nameWithOwner)" ||
    fail "Cannot look up the repository of origin ($origin) on GitHub."
fi

if [[ ! -e "$keystore" ]]; then
  if ! $local_only; then
    [[ "$repository" != "$upstream" ]] ||
      fail "$upstream already has a key, and installed apps accept no other. Restore it to $folder. For builds of your own, use --local."
    secrets="$(gh secret list --repo "$repository" --json name --jq '.[].name')"
    ! grep -qx ANDROID_KEYSTORE_BASE64 <<<"$secrets" ||
      fail "$repository already has a key. Restore it to $folder, or delete the secret ANDROID_KEYSTORE_BASE64 to start over."
  fi
  umask 077
  mkdir -p "$folder"
  openssl rand -hex 24 >"$folder/password"
  keytool -genkeypair -keystore "$keystore" -storetype PKCS12 \
    -storepass:file "$folder/password" -alias denote -keyalg RSA -keysize 4096 \
    -validity 36500 -dname "CN=Denote"
fi
[[ -s "$folder/password" ]] || fail "$folder/password is missing. It holds the password of $keystore."

certificate="$(keytool -exportcert -keystore "$keystore" -storepass:file "$folder/password" -alias denote |
  openssl dgst -sha256 -r | cut -d' ' -f1)" || fail "$folder/password does not open $keystore."
if $local_only; then
  echo "Done: release builds on this computer are signed with $keystore."
  exit 0
fi
if [[ "$certificate" == "$(<"$root/scripts/release-certificate.sha256")" ]]; then
  [[ "$repository" == "$upstream" ]] ||
    fail "$keystore is the key of $upstream. Set SIGNING_DIR to another folder to create one for $repository."
elif [[ "$repository" == "$upstream" ]]; then
  fail "$keystore is not the key of $upstream (scripts/release-certificate.sha256). Not uploading it."
fi

base64 <"$keystore" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repository"
tr -d '\n' <"$folder/password" | gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repository"
echo "Done: $repository signs its releases with $keystore."
echo "Back up $folder: losing it means no more updates to installed apps."
