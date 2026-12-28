#!/usr/bin/env python3
"""Stage a firmware-only update for the approved, signed Polimer Test night.9 APK."""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE_SHA256 = "a9e8f039111e862288b6799ca0fd55542da11daef47ec3cfe7e6454e0aee8d77"
CERT = "2f30519bd03f4becbeb018d9639bf86294ee6b093d76a14c8f59efd3442da03e"
PACKAGE = "com.vabugeode.app.night"
FIRMWARE = "assets/firmware/"
SDK = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def version_104(data):
    # Binary XML: resolve the framework attribute through the resource map.
    # Only the versionCode value of the root element may change.
    offset = 8
    resources = ()
    while offset < len(data):
        kind, header, size = struct.unpack_from("<HHI", data, offset)
        require(8 <= header <= size <= len(data) - offset, "Malformed AXML chunk")
        if kind == 0x0180:
            resources = struct.unpack_from(f"<{(size-header)//4}I", data, offset + header)
        if kind == 0x0102:
            ext = offset + header
            start, stride, count = struct.unpack_from("<HHH", data, ext + 8)
            for i in range(count):
                attr = ext + start + stride * i
                name = struct.unpack_from("<I", data, attr + 4)[0]
                if name < len(resources) and resources[name] == 0x0101021B:
                    require(struct.unpack_from("<HBBI", data, attr + 12) == (8, 0, 16, 103),
                            "Unexpected versionCode")
                    return data[:attr + 16] + struct.pack("<I", 104) + data[attr + 20:]
            break
        offset += size
    raise SystemExit("No versionCode on manifest")


def verify_apk(apk, code):
    cert = subprocess.check_output([SDK / "apksigner", "verify", "--print-certs", apk], text=True)
    require(f"Signer #1 certificate SHA-256 digest: {CERT}" in cert and "Signer #2" not in cert,
            "Unexpected certificate for night.9")
    package = subprocess.check_output([SDK / "aapt", "dump", "badging", apk], text=True).splitlines()[0]
    require(f"name='{PACKAGE}' versionCode='{code}' versionName='0.10.75-night.9'" in package,
            "Unexpected Android package or version")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, type=Path)
    parser.add_argument("--ota", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--source-ref", required=True)
    parser.add_argument("--verify", action="store_true", help="Check signed APK at --out after signing")
    a = parser.parse_args()
    require(hashlib.sha256(a.base.read_bytes()).hexdigest() == BASE_SHA256, "Wrong night.9 input")
    verify_apk(a.base, 103)
    subprocess.run([sys.executable, ROOT / "firmware/tools/verify_ota_bundle.py", "--dir", a.ota], check=True)

    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()

    head = git("rev-parse", "HEAD")
    require(not git("status", "--porcelain"), "Source tree must be clean")
    require(a.source_ref.startswith("refs/heads/") and
            git("ls-remote", "--refs", "--exit-code", "--", "origin", a.source_ref) ==
            f"{head}\t{a.source_ref}", "Publish matching sources first")
    with zipfile.ZipFile(a.base) as old:
        changes = {FIRMWARE + n: (a.ota / n).read_bytes() for n in ("app.bin", "manifest.bin")}
        before = old.read(FIRMWARE + "manifest.bin")
        after = changes[FIRMWARE + "manifest.bin"]
        require(before[:16] == after[:16] and before[28:32] == after[28:32] and
                after[20:23] == bytes([0, 1, 64]) and
                old.read(FIRMWARE + "public.der") == (a.ota / "public.der").read_bytes(),
                "Wrong OTA version, key or board")
        changes["AndroidManifest.xml"] = version_104(old.read("AndroidManifest.xml"))
        if a.verify:
            verify_apk(a.out, 104)
            subprocess.run([SDK / "zipalign", "-c", "-P", "16", "4", a.out], check=True)
            with zipfile.ZipFile(a.out) as new:
                require(sorted(new.namelist()) == sorted(old.namelist()), "Unexpected files")
                difference = {name for name in old.namelist() if new.read(name) != old.read(name)}
                require(difference == set(changes), f"Unexpected changes: {difference}")
                for name, data in changes.items():
                    require(new.read(name) == data, f"Wrong contents of {name}")
            (a.out.parent / "source-commit.txt").write_text(head + "\n")
            print("Verified", head, hashlib.sha256(a.out.read_bytes()).hexdigest())
            return
        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "update.zip"
            with zipfile.ZipFile(archive, "x") as new:
                for item in old.infolist():
                    name = item.filename
                    data = changes[name] if name in changes else old.read(item)
                    new.writestr(item, data)
            subprocess.run([SDK / "zipalign", "-P", "16", "4", archive, a.out], check=True)


if __name__ == "__main__":
    main()
