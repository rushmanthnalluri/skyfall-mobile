"""Check 16 KiB bundle configuration and ELF load alignment when 64-bit native code is present."""

import argparse
from pathlib import Path, PurePosixPath
import re
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile


def verify(apk, config):
    with ZipFile(apk) as archive, TemporaryDirectory() as tmp:
        libs = [name for name in archive.namelist()
                if re.fullmatch(r"lib/(arm64-v8a|x86_64)/[^/]+\.so", name)]
        if not libs:
            print("No 64-bit native libraries in the Hands-Free APK.")
            return
        if not re.search(r"\bPAGE_ALIGNMENT_16K\b", config):
            raise ValueError("The bundle does not request 16 KiB native library alignment.")
        for member in libs:
            lib = Path(tmp) / PurePosixPath(member).name
            lib.write_bytes(archive.read(member))
            headers = subprocess.check_output(["readelf", "--program-headers", "--wide", str(lib)], text=True)
            loads = [line.split() for line in headers.splitlines() if re.match(r"\s*LOAD\s", line)]
            if not loads or any(int(load[-1], 16) < 16384 for load in loads):
                raise ValueError(f"ELF load segments are not 16 KiB aligned: {member}")
            print(f"Verified ELF alignment: {member}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("bundle_config", type=Path)
    args = parser.parse_args()
    verify(args.apk, args.bundle_config.read_text(encoding="utf-8"))
