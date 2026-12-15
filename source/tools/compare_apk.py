"""Compare the files in two Haas Voice APKs without extracting or installing either one."""

import argparse
import hashlib
from pathlib import Path
import sys
import zipfile

SIGNING_ENTRIES = frozenset(("META-INF/HAAS-VOI.RSA", "META-INF/HAAS-VOI.SF", "META-INF/MANIFEST.MF"))
REQUIRED = {"AndroidManifest.xml", "classes.dex", "resources.arsc", "lib/arm64-v8a/libhaas_android.so"}


def payload(path):
    if not 0 < path.stat().st_size <= 64 * 1024 * 1024:
        raise ValueError("APK is missing or too large")
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)) or not REQUIRED.issubset(names):
            raise ValueError("duplicate or missing APK entries")
        if sum(i.file_size for i in apk.infolist()) > 128 * 1024 * 1024:
            raise ValueError("uncompressed APK is too large")
        return {name: hashlib.sha256(apk.read(name)).hexdigest()
                for name in names if name not in SIGNING_ENTRIES}


def compare(reference, candidate):
    left = payload(reference)
    right = payload(candidate)
    changes = sorted(n for n in left.keys() | right.keys() if left.get(n) != right.get(n))
    if changes:
        print(f"Different or missing files: {len(changes)}", file=sys.stderr)
        for name in changes[:25]:
            print(ascii(name), file=sys.stderr)
        return 1
    print(f"Matched {len(left)} file contents. Verify the APK signature separately with apksigner.")
    for name in sorted(left):
        if name in REQUIRED or name.endswith(".dex"):
            print(left[name], name)
    return 0


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("reference", type=Path)
    cli.add_argument("candidate", type=Path)
    args = cli.parse_args()
    try:
        sys.exit(compare(args.reference, args.candidate))
    except (OSError, RuntimeError, ValueError, zipfile.BadZipFile) as exc:
        cli.exit(2, f"Cannot compare APKs: {exc}\n")
