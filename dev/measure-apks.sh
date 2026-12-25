#!/usr/bin/env bash
# Builds the APK to measure. Not to merge.
set -euo pipefail
./gradlew assembleRelease -Plookout.channel=dev
mkdir -p apks
cp app/build/outputs/apk/release/app-release.apk apks/built.apk
unzip -l apks/built.apk | grep prof
ls -l apks
