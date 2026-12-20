#!/usr/bin/env bash
# Rebuild the signed preview and export matching sources and checksums together.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -z "${JAVA_HOME:-}" && -x .tools/jdk/bin/java ]]; then
    export JAVA_HOME="$PWD/.tools/jdk"
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$PWD/.tools/sdk}}"
./scripts/build.sh preview :mobile:testDebugUnitTest :mobile:lintDebug "$@"
apk=artifacts/Audnext-preview.apk
if command -v apksigner >/dev/null; then
    apksigner verify --verbose "$apk"
else
    signer=""
    for candidate in "$sdk"/build-tools/*/apksigner; do
        if [[ -x "$candidate" ]]; then signer="$candidate"; fi
    done
    if [[ -n "$signer" ]]; then
        "$signer" verify --verbose "$apk"
    else
        printf '%s\n' 'apksigner unavailable. Set ANDROID_HOME to verify the preview signature.' >&2
    fi
fi
# A site client must never carry a bundled catalog, audio or subtitle tracks.
python3 - "$apk" <<'CHECK_CONTENT'
from pathlib import Path
import sys, zipfile
blocked = {
    ".mp3", ".m4a", ".m4b", ".mp4", ".aac", ".ogg", ".opus", ".flac", ".wav", ".webm",
    ".srt", ".vtt", ".lrc", ".epub", ".m3u8", ".db", ".sqlite", ".sqlite3",
}
with zipfile.ZipFile(sys.argv[1]) as apk:
    found = [name for name in apk.namelist() if Path(name).suffix.lower() in blocked]
    if found:
        raise SystemExit(f"Unexpected content in APK: {found}")
    print("No packaged books, audio, subtitles or library databases detected.")
CHECK_CONTENT
python3 scripts/source_archive.py
(
    cd artifacts
    if command -v sha256sum >/dev/null; then
        sha256sum -c Audnext-Android-checksums.txt
    else
        shasum -a 256 -c Audnext-Android-checksums.txt
    fi
)
