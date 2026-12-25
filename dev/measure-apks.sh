#!/usr/bin/env bash
# Builds the APKs to compare. Not to merge.
set -euo pipefail
out=app/build/outputs/apk/release
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
mkdir -p apks
build() {
  ./gradlew assembleRelease -Plookout.channel=dev
  find "$out" -type f -exec ls -l {} +
  cat "$out/output-metadata.json"
  cp "$out"/*.apk "apks/$1.apk"
  unzip -l "apks/$1.apk" | grep -i "prof\|classes" || true
  # The same APK with its profile where Android 15 and later looks for one at the install.
  rm -rf dm && mkdir -p dm/assets/art-profile
  dm=$(python3 - "$out/output-metadata.json" <<'P'
import json, sys
said = json.load(open(sys.argv[1])).get("baselineProfiles", [])
print(next(p for b in said if b["minApi"] >= 31 for p in b["baselineProfiles"]))
P
)
  unzip -l "$out/$dm"
  unzip -p "$out/$dm" primary.prof > dm/assets/art-profile/baseline.prof
  head -c 8 dm/assets/art-profile/baseline.prof | xxd
  cp "apks/$1.apk" "apks/$1-in.apk"
  (cd dm && zip -q "../apks/$1-in.apk" assets/art-profile/baseline.prof)
  "$tools/zipalign" -P 16 -f 4 "apks/$1-in.apk" "apks/$1-art.apk"
  rm "apks/$1-in.apk"
  "$tools/apksigner" sign --ks dev/debug.keystore --ks-pass pass:android "apks/$1-art.apk"
  ls -l apks
}
build libraries
mkdir -p app/src/main/baselineProfiles
cat > app/src/main/baselineProfiles/own.txt <<'P'
HSPLcasa/nerds/lookout/**->**(**)**
Lcasa/nerds/lookout/**;
HPLkotlinx/serialization/**->**(**)**
HPLkotlinx/coroutines/**->**(**)**
HPLokhttp3/**->**(**)**
HPLokio/**->**(**)**
P
build own
rm apks/own.apk
