#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
# Hardware-free checks. No live USB device is selected or contacted.
javac --release 11 -encoding UTF-8 -d "$stage" \
  phone/{Plan,Settings,Exchange,Wire}.java test/{PlanTest,WireTest}.java
java -cp "$stage" PlanTest
java -cp "$stage" WireTest
python3 -B -m unittest discover -s test
if [ -n "${ANDROID_HOME:-}" ];then
  bash build.sh "$stage/first.jar"
  bash build.sh "$stage/second.jar"
  cmp "$stage/first.jar" "$stage/second.jar"
  echo "PASS companion DEX build and repeatability"
fi
