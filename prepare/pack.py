"""Build one reproducible, offline Python zip application with the owner's APK."""

import argparse
import hashlib
import io
import zipfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument(
    "--language",
    choices=("en", "zh"),
    default="en",
    help="desktop language, overridable via SUIWANG_LANG",
)
parser.add_argument("apk", type=Path, help="signed release APK")
parser.add_argument("helper", type=Path, help="output of prepare/build.sh")
parser.add_argument("output", type=Path)
args = parser.parse_args()
source = Path(__file__).resolve().parent / "desktop"
if args.output.suffix != ".pyz":
    parser.error("expected a .pyz output")
with zipfile.ZipFile(args.helper) as z:
    if z.namelist() != ["classes.dex"]:
        parser.error("unexpected helper")
with zipfile.ZipFile(args.apk) as z:
    if "AndroidManifest.xml" not in z.namelist() or "classes.dex" not in z.namelist():
        parser.error("expected an Android application")
bundle = {
    "pilot.jar": args.helper.read_bytes(),
    "run.sh": (source / "run.sh").read_bytes().replace(b"\r\n", b"\n"),
    "watch.sh": (source / "watch.sh").read_bytes().replace(b"\r\n", b"\n"),
    "SuiWang.apk": args.apk.read_bytes(),
}
checksums = "".join(
    hashlib.sha256(data).hexdigest() + "  " + name + "\n"
    for name, data in bundle.items()
)
content = io.BytesIO()
content.write(b"#!/usr/bin/env python3\n")
with zipfile.ZipFile(content, "w") as z:

    def add(name, data, store=False):
        item = zipfile.ZipInfo(name, (2026, 12, 16, 0, 0, 0))
        item.create_system = 3
        item.external_attr = 0o100644 << 16
        z.writestr(
            item,
            data,
            compress_type=zipfile.ZIP_STORED if store else zipfile.ZIP_DEFLATED,
            compresslevel=9,
        )

    add("suiwang_config.py", f'DEFAULT_LANGUAGE = "{args.language}"\n'.encode("ascii"))
    for name in ("__main__.py", "bridge.py", "messages.py", "window.py"):
        add(name, (source / name).read_bytes().replace(b"\r\n", b"\n"))
    for name, data in bundle.items():
        add("payload/" + name, data, name.endswith((".apk", ".jar")))
    add("payload/sha256", checksums.encode("ascii"))
args.output.write_bytes(content.getvalue())
args.output.chmod(0o755)
