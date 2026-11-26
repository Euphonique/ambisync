#!/usr/bin/env bash
# Builds a signed release APK into dist/AmbiSync-<version>.apk.
# Needs the release key configured in ~/.gradle/gradle.properties (AMBISYNC_KEYSTORE, ...).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/share/jdk/jdk-17.0.21.1+2}"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$ROOT"
./gradlew -q --console=plain :core:test :app:assembleRelease
VERSION=$(grep -m1 'versionName' app/build.gradle.kts | sed -E 's/.*"(.*)".*/\1/')
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "dist/AmbiSync-$VERSION.apk"
"$HOME/Android/Sdk/build-tools/35.0.0/apksigner" verify --print-certs "dist/AmbiSync-$VERSION.apk" | grep -m1 "certificate DN"
ls -lh "dist/AmbiSync-$VERSION.apk"
