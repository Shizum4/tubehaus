#!/usr/bin/env bash
set -euo pipefail
umask 077

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_apk="${1:-$root/android/android/build/outputs/apk/release/android-release.apk}"
feed="${XDG_DATA_HOME:-$HOME/.local/share}/app-updates/hikari"
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
signing="${XDG_CONFIG_HOME:-$HOME/.config}/hikari"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}"
export PATH="$JAVA_HOME/bin:$PATH"
aapt="$sdk/build-tools/36.0.0/aapt"
apksigner="$sdk/build-tools/36.0.0/apksigner"

expected="$(keytool -exportcert -keystore "$signing/signing.p12" -storepass:file "$signing/signing-password" -alias hikari | sha256sum | cut -d' ' -f1)"
actual="$("$apksigner" verify --print-certs "$source_apk" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}')"
[[ -n "$expected" && "$expected" == "$actual" ]] || { echo "The APK must use Hikari’s release key." >&2; exit 1; }

python3 - "$source_apk" "$feed" "$aapt" "${2:-Hikari release}" <<'PY'
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

apk, feed, aapt, notes = sys.argv[1:]
feed = Path(feed)
badging = subprocess.check_output([aapt, "dump", "badging", apk], text=True)
match = re.search(r"package: name='io.github.shizum4.hikari' versionCode='(\d+)' versionName='(\d+\.\d+\.\d+)'", badging)
if not match:
    sys.exit("APK does not have Hikari’s package ID and version.")
version_code, version = match.groups()
apk = Path(apk).read_bytes()
digest = hashlib.sha256(apk).hexdigest()
name = f"hikari-{version}.apk"
feed.mkdir(parents=True, exist_ok=True)
manifest = feed / "latest.json"
if manifest.exists():
    previous = json.loads(manifest.read_text())
    if previous["versionCode"] > int(version_code) or (
        previous["versionCode"] == int(version_code) and previous["sha256"] != digest
    ):
        sys.exit("The APK must have a new version code.")
for target, body in [
    (feed / name, apk),
    (manifest, json.dumps({"version": version, "versionCode": int(version_code), "url": name,
                           "sha256": digest, "notes": notes}, indent=2).encode() + b"\n"),
]:
    temporary = target.with_suffix(target.suffix + ".tmp")
    temporary.write_bytes(body)
    os.replace(temporary, target)
print(f"Hikari {version} published to the PC update feed.")
PY
