#!/usr/bin/env bash
# Optional. Only use an isolated Android emulator created for this QA run.
# Usage from the Android project: bash prepare/test_avd.sh emulator-5586 managed
set -eu -o pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in emulator-[0-9]*) ;; *) echo "Pass an explicit emulator serial";exit 2;; esac
case "${2:-loss}" in loss|camera|gap|resume|relock|restop|recancel|reopen|redrop|readerretry|hiccup|background|notify|lock|managed|stop|cancel|stall|reader|backlog|startloss|layout|calcut) scenario=${2:-loss};; *) exit 2;; esac
serial=$1
function device() { adb -s "$serial" "$@"; }
[ "$(device shell getprop ro.kernel.qemu)" = 1 ]
case "$(device shell getprop ro.hardware)" in ranchu|goldfish) ;; *) exit 2;; esac
pkg=dev.headbridge.pocket.local
apk=app/build/outputs/apk/debug/app-debug.apk
[ -f "$apk" ] || { echo "Build :app:assembleDebug first";exit 2; }
# Skip reinstalling the *identical* debug APK between scenarios. This
# avoids restarting dex optimisation while measuring the next run.
local_sha=$(sha256sum "$apk" | cut -d' ' -f1)
remote_sha=$(device shell 'f=$(pm path dev.headbridge.pocket.local | cut -d: -f2); if [ -f "$f" ];then sha256sum "$f";fi' |cut -d' ' -f1)
if [ "$local_sha" != "$remote_sha" ];then device install -r "$apk";fi
device shell am force-stop "$pkg"
device shell run-as "$pkg" rm -f files/qa-waiting
device shell pm grant "$pkg" android.permission.BLUETOOTH_CONNECT
device shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
device shell input keyevent KEYCODE_WAKEUP
device shell wm dismiss-keyguard
device shell content call --uri content://dev.headbridge.pocket.local.preparation --method restored >/dev/null
stage=$(mktemp -d)
helper=""
function clean() {
    if [ -n "$helper" ];then device shell rm -f "$helper"/qa.jar || :;device shell rmdir "$helper" || :;fi
    rm -rf -- "$stage"
}
trap clean EXIT
if [ "$scenario" = managed ];then
    android="$ANDROID_HOME/platforms/android-35/android.jar"
    javac --release 11 -encoding UTF-8 -cp "$android" -d "$stage" prepare/phone/*.java prepare/test/{PlanTest,AvdPlan}.java
    "$ANDROID_HOME/build-tools/35.0.0/d8" --min-api 33 --lib "$android" --output "$stage/qa.jar" "$stage"/*.class
    candidate=$(device shell mktemp -d /data/local/tmp/suiwang-avd.XXXXXXXX)
    [[ "$candidate" =~ ^/data/local/tmp/suiwang-avd\.[a-zA-Z0-9]{8}$ ]]
    helper=$candidate
    device push "$stage/qa.jar" "$helper/qa.jar" >/dev/null
    device shell chmod 400 "$helper/qa.jar"
fi
device shell am instrument -w -e scenario "$scenario" "$pkg/dev.headbridge.pocket.X3VirtualRun" > "$stage/android.txt" &
job=$!
if [ "$scenario" = managed ];then
    for _ in $(seq 1 32);do
        if device shell run-as "$pkg" test -f files/qa-waiting;then break;fi
        kill -0 "$job" 2>/dev/null || break
        sleep .4
    done
    device shell run-as "$pkg" test -f files/qa-waiting
    device shell "export CLASSPATH=$helper/qa.jar; timeout 120 app_process /system/bin AvdPlan" |tee "$stage/cli.txt"
fi
if ! wait "$job";then cat "$stage/android.txt";exit 1;fi
cat "$stage/android.txt"
grep -q PASS "$stage/android.txt"
if [ "$scenario" = managed ];then
    grep -q 'AVD signal active' "$stage/cli.txt"
    grep -q 'AVD signal waiting' "$stage/cli.txt"
    grep -q 'SW7 RESTORED' "$stage/cli.txt"
fi
