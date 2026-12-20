#!/usr/bin/env bash
# Build from this repository alone. Key files and password files are operator inputs.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -z "${JAVA_HOME:-}" && -x .tools/jdk/bin/java ]]; then export JAVA_HOME="$PWD/.tools/jdk"; fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$PWD/.tools/sdk}}"
signer="$(command -v apksigner || true)"
if [[ -z "$signer" ]]; then
    for candidate in "$sdk"/build-tools/*/apksigner; do
        if [[ -x "$candidate" ]]; then signer="$candidate"; fi
    done
fi
if [[ ! -x "$signer" ]]; then echo "Android SDK Build Tools required" >&2; exit 1; fi
keydir="${AUDNEXT_SIGNING_DIR:-$PWD/.tools/signing}"
if [[ -z "${AUDNEXT_ANDROID_KEYSTORE:-}" ]]; then
    for file in lineage previous.keystore previous-pass release.p12 store-pass; do
        [[ -f "$keydir/$file" ]] || { echo "Missing signing input $file" >&2; exit 1; }
    done
fi
./scripts/build.sh release :mobile:testDebugUnitTest :mobile:lintDebug "$@"
version="$(python3 - <<'PY'
import json, re
from pathlib import Path
meta=json.loads(Path('mobile/build/outputs/apk/release/output-metadata.json').read_text())
if meta['applicationId'] != 'com.audnext.reader': raise SystemExit('Incorrect package')
entry, = meta['elements']
name = entry['versionName']
if not re.fullmatch(r'(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}',name):
    raise SystemExit('Use a numeric release version')
print(name)
PY
)"
apk="artifacts/Audnext-$version.apk"
if [[ -z "${AUDNEXT_ANDROID_KEYSTORE:-}" ]]; then
    # Android 8 retains the first signer. Newer systems use the rotated signing identity.
    "$signer" sign --out "$apk" --v4-signing-enabled false --lineage "$keydir/lineage" \
        --rotation-min-sdk-version 28 \
        --ks "$keydir/previous.keystore" --ks-key-alias androiddebugkey --ks-pass "file:$keydir/previous-pass" \
        --next-signer --ks "$keydir/release.p12" --ks-key-alias audnext --ks-pass "file:$keydir/store-pass" \
        artifacts/Audnext-release-unsigned.apk
else
    cp artifacts/Audnext-release.apk "$apk"
fi
"$signer" verify --verbose --print-certs "$apk"
python3 scripts/source_archive.py
python3 - "$apk" "$version" <<'PY'
from pathlib import Path
import hashlib, shutil, sys, zipfile
apk = Path(sys.argv[1])
source = apk.with_name(f"Audnext-App-{sys.argv[2]}-source.zip")
shutil.copyfile(apk.with_name("Audnext-Android-source.zip"),source)
for f in [apk,source]:
    with zipfile.ZipFile(f) as z:
        if z.testzip() is not None: raise SystemExit('Corrupt archive')
        for entry in z.namelist():
            if entry.lower().endswith(('.db','.sqlite','.mp3','.m4a','.mp4','.ogg','.wav','.flac','.p12','.jks','.keystore','.pem','.key','.srt','.lrc','.vtt')):
                raise SystemExit('Unexpected file '+entry)
    checksum = hashlib.sha256(f.read_bytes()).hexdigest()
    f.with_name(f.name+'.sha256').write_text(f'{checksum}  {f.name}\n')
    print(f"Ready: {f.name}")
PY
