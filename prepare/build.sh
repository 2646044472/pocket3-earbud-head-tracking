#!/bin/bash
set -euo pipefail
# Usage: bash prepare/build.sh /absolute/path/to/output.jar
if [[ $# != 1 || $1 != *.jar ]]; then
  echo "Usage: bash prepare/build.sh path/to/output.jar" >&2
  exit 2
fi
out=$(python3 -c 'import os,sys; print(os.path.abspath(sys.argv[1]))' "$1")
cd "$(dirname "$0")"
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
jar="$ANDROID_HOME/platforms/android-35/android.jar"
test -f "$jar"
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
javac -encoding UTF-8 --release 11 -cp "$jar" -d "$stage" phone/*.java
d8 --min-api 33 --lib "$jar" --output "$stage/lab.jar" "$stage"/*.class
python3 - "$stage/lab.jar" "$out" <<'PY'
import sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as f:
    assert f.namelist()==["classes.dex"]
    data=f.read('classes.dex')
with zipfile.ZipFile(sys.argv[2],'w') as f:
    item=zipfile.ZipInfo('classes.dex',(2026,12,16,0,0,0))
    item.external_attr=0o100644<<16
    f.writestr(item,data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
PY
