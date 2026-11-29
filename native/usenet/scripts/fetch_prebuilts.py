#!/usr/bin/env python3
"""Fetch the pinned Android release assets, verifying each SHA-256 before use."""

import hashlib
from pathlib import Path
import re
import sys
import tempfile
from urllib.error import URLError
from urllib.request import urlopen

from check_prebuilts import ABIS, ROOT, read_manifest


def fetch(root=ROOT, opener=urlopen, abis=ABIS, out=None):
    """out: a folder outside the tree to hold <abi>/libnuvio_usenet.so, shared by every worktree."""
    data = read_manifest(root)
    base = data.get("downloadBaseUrl", "")
    if not re.fullmatch(r"https://github\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[A-Za-z0-9_.-]+", base):
        raise ValueError("Manifest must pin a GitHub release downloadBaseUrl")
    target = Path(out) if out else root / "prebuilt"
    for abi in abis:
        expected = data["binarySha256"][abi]
        destination = target / abi / "libnuvio_usenet.so"
        if destination.exists() and hashlib.sha256(destination.read_bytes()).hexdigest() == expected:
            continue
        destination.parent.mkdir(parents=True, exist_ok=True)
        temporary = None
        try:
            with tempfile.NamedTemporaryFile(dir=destination.parent, suffix=".part", delete=False) as output:
                temporary = Path(output.name)
                digest = hashlib.sha256()
                size = 0
                with opener(f"{base}/libnuvio_usenet-{abi}.so", timeout=120) as response:
                    while chunk := response.read(65536):
                        size += len(chunk)
                        if size > 128 * 1024 * 1024:
                            raise ValueError(f"Usenet {abi} download exceeds 128 MiB")
                        digest.update(chunk)
                        output.write(chunk)
            if digest.hexdigest() != expected:
                raise ValueError(f"Usenet {abi} download failed SHA-256 verification")
            temporary.replace(destination)
        finally:
            if temporary is not None:
                temporary.unlink(missing_ok=True)
    print(f"Usenet release assets cached and verified in {target}: {', '.join(abis)}")


def main():
    # fetch_prebuilts.py [--abis arm64-v8a,armeabi-v7a] [--out FOLDER]
    arguments = sys.argv[1:]
    options = dict(zip(arguments[::2], arguments[1::2]))
    unknown = set(options) - {"--abis", "--out"}
    if unknown or len(arguments) % 2:
        print("Usage: fetch_prebuilts.py [--abis arm64-v8a,armeabi-v7a] [--out FOLDER]", file=sys.stderr)
        return 2
    abis = tuple(abi for abi in options.get("--abis", ",".join(ABIS)).split(",") if abi)
    if not set(abis) <= set(ABIS):
        print(f"Unknown ABI; choose from {', '.join(ABIS)}", file=sys.stderr)
        return 2
    try:
        fetch(abis=abis, out=options.get("--out"))
    except (OSError, ValueError, URLError) as exc:
        print(f"{exc}. Download failed; no unverified binary was installed.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
