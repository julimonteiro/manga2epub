#!/bin/bash
# Build the Android launcher and put the APK where the download service serves it (android-launcher/dist/l.apk).
# The launcher's "Update launcher" row downloads http://<this Mac>:8777/l.apk.
# Usage: scripts/publish_launcher.sh
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/android-launcher"
./gradlew :app:assembleDebug -q
mkdir -p dist
cp app/build/outputs/apk/debug/app-debug.apk dist/l.apk
ls -la dist/l.apk
