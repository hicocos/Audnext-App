#!/usr/bin/env bash
# Build inside app/, regardless of the caller's current directory.
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"

if [[ -z "${JAVA_HOME:-}" && -x .tools/jdk/bin/java ]]; then
    export JAVA_HOME="$root/.tools/jdk"
fi
if [[ -z "${ANDROID_HOME:-}" && -d .tools/sdk ]]; then
    export ANDROID_HOME="$root/.tools/sdk"
fi
if [[ -d .tools/gradle-home && -z "${GRADLE_USER_HOME:-}" ]]; then
    export GRADLE_USER_HOME="$root/.tools/gradle-home"
fi
if [[ -d .tools/home/.android && -z "${ANDROID_USER_HOME:-}" ]]; then
    export ANDROID_USER_HOME="$root/.tools/home/.android"
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
if [[ -n "${ANDROID_HOME:-}" ]]; then export PATH="$ANDROID_HOME/platform-tools:$PATH"; fi

variant="${1:-preview}"
if [[ $# -gt 0 ]]; then shift; fi
case "$variant" in
    preview) task=:mobile:assemblePreview ;;
    debug) task=:mobile:assembleDebug ;;
    release) task=:mobile:assembleRelease ;;
    bundle) task=:mobile:bundleRelease ;;
    --help|-h) printf '%s\n' 'Usage: scripts/build.sh [preview|debug|release|bundle] [Gradle flags]'; exit 0 ;;
    *) printf 'Unknown build type %s\n' "$variant" >&2; exit 2 ;;
esac
./gradlew "$task" "$@"

suffix="$variant.apk"
src="mobile/build/outputs/apk/$variant/mobile-$suffix"
if [[ "$variant" == bundle ]]; then
    src="mobile/build/outputs/bundle/release/mobile-release.aab"
    suffix="release.aab"
    if [[ -z "${AUDNEXT_ANDROID_KEYSTORE:-}" ]]; then suffix="release-unsigned.aab"; fi
elif [[ "$variant" == release && -z "${AUDNEXT_ANDROID_KEYSTORE:-}" ]]; then
    src="mobile/build/outputs/apk/release/mobile-release-unsigned.apk"
    suffix="release-unsigned.apk"
fi
mkdir -p artifacts
destination="artifacts/Audnext-$suffix"
cp "$src" "$destination.tmp"
mv "$destination.tmp" "$destination"
if command -v sha256sum >/dev/null; then
    (cd artifacts && sha256sum "Audnext-$suffix" >"Audnext-$suffix.sha256")
else
    (cd artifacts && shasum -a 256 "Audnext-$suffix" >"Audnext-$suffix.sha256")
fi
printf 'Built %s/%s\n' "$root" "$destination"
