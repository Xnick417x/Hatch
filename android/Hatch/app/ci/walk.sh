#!/usr/bin/env bash
# walk.sh <evidence folder>: the emulator walks; the app is killed from here.
set -uo pipefail

out=${1:?evidence folder}
mkdir -p "$out"
apks=app/build/outputs/apk
# A frozen launcher's "isn't responding" pop-up would cover Hatch.
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb install -r -t "$(find "$apks/full/debug" -name '*.apk' | head -1)" || exit 1
adb install -r -t "$(find "$apks/androidTest" -name '*.apk' | head -1)" || exit 1
line=$(adb shell pm list instrumentation | tr -d '\r' | grep hatch | head -1)
runner=${line#instrumentation:}
runner=${runner%% *}
app=${line##*target=}
app=${app%)}
echo "runner $runner, app $app"
marker=/storage/emulated/0/Download/.hatch-walk-running
status=0

# Waits until the emulator answers; a busy one can drop its connection.
ready() {
    for _ in $(seq 1 60); do
        [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0
        adb reconnect offline >/dev/null 2>&1
        sleep 2
    done
    echo "FAILED: the emulator stopped answering"
    return 1
}

# One test, kept in its own log; fails the job unless it ends OK.
instrument() {
    local test=$1 log=$out/$2.txt
    ready || { status=1; return; }
    timeout 900 adb shell am instrument -w -e class "io.github.xnick417x.hatch.app.$test" "$runner" |
        tr -d '\r' | tee "$log"
    grep -q '^OK (' "$log" || { echo "FAILED: $test"; status=1; }
}

instrument ExtractWalkTest extract-here

# Killed partway, so this one ends with a crash, not OK.
adb logcat -c
timeout 300 adb shell am instrument -w -e class \
    io.github.xnick417x.hatch.app.ServiceWalkTest#startThenDie "$runner" 2>&1 |
    tr -d '\r' >"$out/service-start.txt" &
starting=$!
seen=""
for _ in $(seq 1 150); do
    adb shell test -f "$marker" && { seen=1; break; }
    sleep 1
done
pid=$(adb shell pidof "$app" | tr -d '\r')
if [ -n "$seen" ] && [ -n "$pid" ]; then
    adb shell run-as "$app" kill -9 "$pid"
    sleep 2
    if [ -n "$(adb shell pidof "$app" | tr -d '\r')" ]; then
        echo "Still running, so killing it as root"
        adb root
        sleep 3
        ready
        adb shell kill -9 "$pid"
        sleep 2
    fi
    ready || exit 1
    if [ -n "$(adb shell pidof "$app" | tr -d '\r')" ]; then
        echo "FAILED: the app survived kill -9"
        status=1
    else
        echo "Killed $app ($pid) while it extracted"
    fi
else
    echo "FAILED: the run never got going, so nothing was killed"
    status=1
fi
wait "$starting"
cat "$out/service-start.txt"
ready && adb logcat -d >"$out/logcat-kill.txt"
instrument 'ServiceWalkTest#continueAfterDeath' continue-after-kill
instrument 'ServiceWalkTest#timeoutPauses' timeout-pauses
ready && adb logcat -d >"$out/logcat.txt"
exit "$status"
