#!/bin/sh
# Post-install smoke check for an explicitly requested launcher app on a privileged shell.
set -eu
pkg=${1:?expected package}
case "$pkg" in *[!A-Za-z0-9_.]*|.*|*..*|*.) exit 64;; *.*) ;; *) exit 64;; esac
pm path "$pkg" | grep -q '^package:' || { echo "MISSING $pkg"; exit 2; }
am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "$pkg" || exit 3
sleep 2
if ! dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity:' | grep -Fq " $pkg/"; then
    echo "FOREGROUND_UNVERIFIED $pkg"
    exit 4
fi
pidof "$pkg" >/dev/null || { echo "PROCESS_UNVERIFIED $pkg"; exit 5; }
echo "LAUNCH_CONFIRMED $pkg — verify the requested behavior separately"
