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

if command -v op >/dev/null && [ "${LOOKOUT_RELEASE_1PASSWORD:-1}" = 1 ]; then
  # 1Password generates the password: it is never typed nor shown.
  vault=(); [ -n "${LOOKOUT_OP_VAULT:-}" ] && vault=(--vault "$LOOKOUT_OP_VAULT")
  item=$(op item create --category=password --title="Lookout release key" "${vault[@]}" \
    --generate-password='letters,digits,40' --format json)
  ref="op://$(jq -r .vault.id <<<"$item")/$(jq -r .id <<<"$item")/password"
  password=$(op read "$ref")
  echo "Password generated in 1Password: item \"Lookout release key\"."
else
  read -rsp "Password for the new release key (keep it in your password manager): " password
  echo
  read -rsp "Again: " again
  echo
  [ "$password" = "$again" ] || { echo "The passwords differ." >&2; exit 1; }
  [ "${#password}" -ge 16 ] || { echo "Use at least 16 characters." >&2; exit 1; }
fi
export LOOKOUT_RELEASE_PASSWORD="$password"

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
if [ -n "${ref:-}" ]; then
  op document create "$keystore" --title "Lookout release keystore" --file-name release.p12 "${vault[@]}" >/dev/null
  echo "Keystore saved in 1Password: document \"Lookout release keystore\"."
fi

read -rp "Set the three secrets on the GitHub repository now with gh? [y/N] " answer
if [ "$answer" = y ]; then
  base64 -w0 "$keystore" | gh secret set LOOKOUT_KEYSTORE_BASE64
  printf '%s' "$password" | gh secret set LOOKOUT_KEYSTORE_PASSWORD
  printf '%s' "$alias" | gh secret set LOOKOUT_KEY_ALIAS
  echo "Secrets set."
fi
[ -n "${ref:-}" ] || echo "Back up $keystore and its password: without them no update can be published that installs over this one."
