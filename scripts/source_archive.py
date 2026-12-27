#!/usr/bin/env python3
"""Package the Android project from an allowlist, excluding caches and local credentials."""

import hashlib
import os
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE = [
    ".gitignore", ".gitattributes", ".editorconfig", "settings.gradle.kts", "build.gradle.kts", "gradle.properties",
    "gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar",
    "gradle/wrapper/gradle-wrapper.properties", "mobile/build.gradle.kts",
    "mobile/proguard-rules.pro", "README.md", "LICENSE", "CHANGELOG.md",
    "docs/icon.png", "docs/glass-preview.webp", "docs/sound-effects.md", "scripts/package_release.sh",
    "scripts/glass_art.py", "scripts/build.sh", "scripts/source_archive.py", "scripts/package_preview.sh",
]
RULES = {
    "mobile/src": {".kt", ".java", ".xml", ".png", ".webp", ".txt", ".json", ".html", ".svg"},
    "mobile/schemas": {".json"},
}


def files():
    for name in BASE:
        yield ROOT / name, "Audnext-App/" + name
    for directory, allowed in RULES.items():
        for path in sorted((ROOT / directory).rglob("*")):
            if path.is_file() and path.suffix in allowed and not path.is_symlink():
                yield path, "Audnext-App/" + path.relative_to(ROOT).as_posix()


def main():
    destination = ROOT / "artifacts" / "Audnext-Android-source.zip"
    destination.parent.mkdir(exist_ok=True)
    temporary = destination.with_suffix(".tmp")
    with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for path, name in files():
            if path.is_symlink() or not path.is_file():
                raise ValueError(str(path))
            entry = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = (0o100755 if os.access(path, os.X_OK) else 0o100644) << 16
            archive.writestr(entry, path.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
    temporary.replace(destination)
    checksum = hashlib.sha256(destination.read_bytes()).hexdigest()
    destination.with_suffix(".zip.sha256").write_text(f"{checksum}  {destination.name}\n")
    apk = destination.with_name("Audnext-preview.apk")
    if apk.is_file():
        apk_digest = hashlib.sha256(apk.read_bytes()).hexdigest()
        manifest = destination.with_name("Audnext-Android-checksums.txt")
        text = f"{apk_digest}  {apk.name}\n{checksum}  {destination.name}\n"
        manifest.with_suffix(".tmp").write_text(text, encoding="utf-8")
        manifest.with_suffix(".tmp").replace(manifest)
    print(destination)


if __name__ == "__main__":
    main()
