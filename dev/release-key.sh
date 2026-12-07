#!/usr/bin/env bash
# Creates Lookout's release key, the rotation lineage that lets it take over
# from dev/debug.keystore, and the GitHub secrets the release workflow reads.
# Run once, by the owner of the repository. See docs/releasing.md.
set -euo pipefail

dir="${LOOKOUT_RELEASE_DIR:-$HOME/.local/share/lookout-release}"
keystore="$dir/release.p12"
alias=lookout
lineage=dev/signing-lineage.bin
apksigner=$(ls "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/apksigner | sort -V | tail -1)

cd "$(git rev-parse --show-toplevel)"
if [ -e "$keystore" ]; then
  echo "$keystore exists already: nothing done." >&2
  exit 1
fi
mkdir -p "$dir"
chmod 700 "$dir"

# The password comes from LOOKOUT_RELEASE_PASSWORD (from a password manager,
# say), or is asked for.
if [ -z "${LOOKOUT_RELEASE_PASSWORD:-}" ]; then
  read -rsp "Password for the new release key (keep it in your password manager): " password
  echo
  read -rsp "Again: " again
  echo
  [ "$password" = "$again" ] || { echo "The passwords differ." >&2; exit 1; }
  export LOOKOUT_RELEASE_PASSWORD="$password"
fi
[ "${#LOOKOUT_RELEASE_PASSWORD}" -ge 16 ] || { echo "Use at least 16 characters." >&2; exit 1; }

keytool -genkeypair -storetype PKCS12 -keystore "$keystore" -alias "$alias" \
  -storepass:env LOOKOUT_RELEASE_PASSWORD -keypass:env LOOKOUT_RELEASE_PASSWORD \
  -keyalg EC -groupname secp256r1 -validity 36500 -dname "CN=Lookout" >/dev/null
chmod 600 "$keystore"

"$apksigner" rotate --out "$lineage" \
  --old-signer --ks dev/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey \
  --new-signer --ks "$keystore" --ks-pass env:LOOKOUT_RELEASE_PASSWORD --ks-key-alias "$alias"

digest=$(keytool -list -v -keystore "$keystore" -alias "$alias" -storepass:env LOOKOUT_RELEASE_PASSWORD | sed -n 's/^.*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f')
echo "Release key: $keystore"
echo "Certificate SHA-256: $digest"
echo "Lineage: $lineage (public, commit it)"

read -rp "Set the three secrets on the GitHub repository now with gh? [y/N] " answer
if [ "$answer" = y ]; then
  base64 -w0 "$keystore" | gh secret set LOOKOUT_KEYSTORE_BASE64
  printf '%s' "$LOOKOUT_RELEASE_PASSWORD" | gh secret set LOOKOUT_KEYSTORE_PASSWORD
  printf '%s' "$alias" | gh secret set LOOKOUT_KEY_ALIAS
  echo "Secrets set."
fi
echo "Back up $keystore and its password: without them no update can be published that installs over this one."
