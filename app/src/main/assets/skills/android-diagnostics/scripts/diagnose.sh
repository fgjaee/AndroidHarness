#!/system/bin/sh
# AndroidHarness device diagnostics. READ-ONLY: this script never deletes,
# writes settings, kills, installs or uninstalls anything.
#
# Usage: sh diagnose.sh <topic> [package]
# Topics: storage large-files app-cache crashes cpu memory battery background
#         network apps app-version root access apk-install logcat all
#
# The full raw output goes to a report file; stdout gets a short summary with
# the report path, so the agent reads only the parts it needs (grep/read_file).
# A machine-readable copy of the summary (schema 1) is written next to it as
# <report>.json: topic, package, device, privilege, findings, unavailable
# sections and every section's exit code. Comparing two of them gives a
# before/after check for a fix.
# Commands that need Shizuku/ADB shell or root report "unavailable" instead of
# failing the run. Run it with shell access="shizuku" for system-wide data.

TOPIC="${1:-all}"
PKG="$2"
TOPICS="storage large-files app-cache crashes cpu memory battery background network apps app-version root access apk-install logcat all"
case " $TOPICS " in *" $TOPIC "*) ;; *) echo "Unknown topic: $TOPIC"; echo "Topics: $TOPICS"; exit 2 ;; esac
BASE="${HARNESS_DIAG_DIR:-.harness/diagnostics/reports}"
mkdir -p "$BASE" 2>/dev/null || BASE="${TMPDIR:-/data/local/tmp}"
STAMP=$(date +%Y%m%d-%H%M%S 2>/dev/null || echo now)
REPORT="$BASE/$TOPIC-$STAMP.txt"
JSON="${REPORT%.txt}.json"
SUMMARY=""
UNAVAILABLE=""
SECTIONS=""

note() { SUMMARY="$SUMMARY
- $*"; }
unavailable() { UNAVAILABLE="$UNAVAILABLE $1"; }
have() { command -v "$1" >/dev/null 2>&1; }
# Bounded command: section name, timeout seconds, command...
run() {
  name="$1"; secs="$2"; shift 2
  {
    echo
    echo "===== $name ====="
    echo "\$ $*"
  } >>"$REPORT"
  if have timeout; then timeout "$secs" sh -c "$*" >>"$REPORT" 2>&1; rc=$?
  else sh -c "$*" >>"$REPORT" 2>&1; rc=$?; fi
  echo "[exit $rc]" >>"$REPORT"
  SECTIONS="$SECTIONS
$rc	$name"
  return $rc
}
section_body() { # the named section's output, without the echoed command or exit line
  awk -v n="===== $1 =====" '$0==n{f=1;next} /^===== /{f=0} f' "$REPORT" | grep -v '^\$ \|^\[exit'
}
section_ok() { # true when the named section printed something other than errors
  awk -v n="===== $1 =====" '$0==n{f=1;next} /^===== /{f=0} f' "$REPORT" | grep -v '^\$ \|^\[exit' | grep -qv -i 'permission denied\|not found\|inaccessible\|can.t find service\|requires .*permission'
}

{
  echo "AndroidHarness diagnostics: $TOPIC"
  echo "Generated: $(date 2>/dev/null)"
  echo "User: $(id 2>/dev/null)"
  echo "Device: $(getprop ro.product.manufacturer 2>/dev/null) $(getprop ro.product.model 2>/dev/null), Android $(getprop ro.build.version.release 2>/dev/null) (API $(getprop ro.build.version.sdk 2>/dev/null)), build $(getprop ro.build.fingerprint 2>/dev/null)"
} >"$REPORT"

uid=$(id -u 2>/dev/null)
case "$uid" in 0) note "Running as root (uid 0).";; 2000) note "Running as ADB shell (uid 2000).";; *) note "Running as app uid $uid: system-wide data may be unavailable; use shell access=\"shizuku\" when connected.";; esac

topic_storage() {
  run "df" 20 "df -h /data /sdcard /storage/emulated/0 2>/dev/null || df -h"
  pct=$(df /data 2>/dev/null | awk 'NR==2{print $5}')
  [ -n "$pct" ] && note "/data is $pct full."
  run "diskstats" 30 "dumpsys diskstats" && section_ok diskstats || unavailable diskstats
  free_line=$(grep -m1 'Data-Free' "$REPORT" 2>/dev/null); [ -n "$free_line" ] && note "diskstats: $free_line"
  run "sdcard top folders" 60 "du -k -d 1 /sdcard 2>/dev/null | sort -rn | head -n 15"
  top=$(awk '/===== sdcard top folders =====/{f=1;next} /^=====/{f=0} f && $1 ~ /^[0-9]+$/ {print}' "$REPORT" | sed -n '2,4p' | awk '{printf "%s (%d MB); ", $2, $1/1024}')
  [ -n "$top" ] && note "Largest /sdcard folders: $top"
}
topic_large_files() {
  run "files over 100MB on /sdcard" 90 "find /sdcard -xdev -type f -size +102400k 2>/dev/null | head -n 50 | while read f; do ls -l \"\$f\"; done"
  n=$(awk '/===== files over 100MB/{f=1;next} /^=====/{f=0} f && /^-/' "$REPORT" | wc -l)
  note "$n files over 100 MB on /sdcard (list in report)."
}
topic_app_cache() {
  run "package sizes" 60 "dumpsys diskstats | grep -A3 -i 'Package Names\\|App Sizes\\|Cache Sizes'" && section_ok "package sizes" || unavailable app-cache-sizes
  run "app cache folders (/sdcard/Android/data)" 90 "du -k -d 2 /sdcard/Android/data 2>/dev/null | grep '/cache\$' | sort -rn | head -n 15"
  top=$(awk '/app cache folders/{f=1;next} /^=====/{f=0} f && $1 ~ /^[0-9]+$/ {print}' "$REPORT" | head -n 3 | awk '{printf "%s (%d MB); ", $2, $1/1024}')
  [ -n "$top" ] && note "Largest external app caches: $top"
  note "Cache can be cleared per app in Settings > Apps, or with 'pm trim-caches' (system-wide, needs approval). This script does not clear anything."
}
topic_crashes() {
  run "crash buffer" 20 "logcat -d -b crash -t 300 2>/dev/null"
  n=$(grep -c 'FATAL EXCEPTION\|Fatal signal' "$REPORT" 2>/dev/null)
  note "$n crash entries in the crash log buffer."
  run "recent ANRs and crashes (dropbox)" 30 "dumpsys dropbox --print 2>/dev/null | grep -E 'data_app_crash|data_app_anr|system_app_crash|SYSTEM_TOMBSTONE' | tail -n 20" || unavailable dropbox
  last=$(grep -m1 -A1 'FATAL EXCEPTION' "$REPORT" | tail -n 1)
  [ -n "$last" ] && note "First crash in buffer: $last"
}
topic_cpu() {
  run "top" 20 "top -b -n 1 -m 15 2>/dev/null || top -n 1 -m 15"
  run "cpuinfo" 20 "dumpsys cpuinfo | head -n 25" && section_ok cpuinfo || unavailable cpuinfo
  load=$(cat /proc/loadavg 2>/dev/null); [ -n "$load" ] && note "Load average: $load"
  topproc=$(awk '/===== cpuinfo =====/{f=1;next} /^=====/{f=0} f && /%/' "$REPORT" | sed -n '2,4p' | tr -s ' ' | sed 's/^ //' | tr '\n' ';')
  [ -n "$topproc" ] && note "Top CPU (dumpsys cpuinfo): $topproc"
}
topic_memory() {
  run "meminfo" 10 "cat /proc/meminfo | head -n 20"
  total=$(awk '/^MemTotal/{print int($2/1024)}' /proc/meminfo 2>/dev/null); avail=$(awk '/^MemAvailable/{print int($2/1024)}' /proc/meminfo 2>/dev/null)
  [ -n "$avail" ] && note "Memory available: ${avail} MB of ${total} MB."
  run "top memory users" 30 "dumpsys meminfo | sed -n '/Total PSS by process/,/Total PSS by OOM/p' | head -n 20" && section_ok "top memory users" || unavailable meminfo-by-process
  topm=$(awk '/===== top memory users =====/{f=1;next} /^=====/{f=0} f && /K:/' "$REPORT" | sed -n '1,3p' | tr -s ' ' | sed 's/^ //' | tr '\n' ';')
  [ -n "$topm" ] && note "Top memory: $topm"
}
topic_battery() {
  run "battery" 15 "dumpsys battery" && section_ok battery || unavailable battery
  lvl=$(awk '/level:/{print $2; exit}' "$REPORT"); tmp=$(awk '/temperature:/{print $2/10; exit}' "$REPORT")
  [ -n "$lvl" ] && note "Battery $lvl%, temperature ${tmp}C."
  run "batterystats (per-app since charge)" 60 "dumpsys batterystats --charged 2>/dev/null | sed -n '/Estimated power use/,/^$/p' | head -n 25" && section_ok "batterystats (per-app since charge)" || unavailable batterystats
  run "wakelocks" 30 "dumpsys power | grep -i 'wake lock\\|PARTIAL_WAKE_LOCK' | head -n 20" || unavailable power
}
topic_background() {
  run "running services" 30 "dumpsys activity services 2>/dev/null | grep -E 'ServiceRecord\\{' | head -n 40" && section_ok "running services" || unavailable activity-services
  n=$(awk '/===== running services =====/{f=1;next} /^=====/{f=0} f && /ServiceRecord/' "$REPORT" | wc -l)
  note "$n running services listed."
  run "standby buckets" 30 "am get-standby-bucket 2>/dev/null | head -n 40" || unavailable standby-buckets
  run "jobs" 30 "dumpsys jobscheduler 2>/dev/null | grep -E '^  JOB #|Pending queue' | head -n 30" || unavailable jobscheduler
}
topic_network() {
  run "interfaces" 10 "ip addr 2>/dev/null || ifconfig"
  run "routes" 10 "ip route 2>/dev/null"
  run "dns" 10 "getprop net.dns1; getprop net.dns2; settings get global private_dns_mode 2>/dev/null; settings get global private_dns_specifier 2>/dev/null"
  run "connectivity" 20 "dumpsys connectivity 2>/dev/null | grep -E 'NetworkAgentInfo|VALIDATED|Active default network' | head -n 15" && section_ok connectivity || unavailable connectivity
  run "reachability" 20 "ping -c 2 -W 3 1.1.1.1 2>&1 | tail -n 2; ping -c 1 -W 3 dns.google 2>&1 | tail -n 2"
  if grep -q ' 0% packet loss' "$REPORT"; then note "Internet reachable (ping)."; else note "Ping failed or blocked: check the reachability section (some networks block ICMP)."; fi
  section_body connectivity | grep -q 'VALIDATED' && note "Android reports a validated network."
}
topic_apps() {
  run "third-party apps" 30 "pm list packages -3 2>/dev/null | sort"
  n=$(grep -c '^package:' "$REPORT"); note "$n third-party apps installed."
  run "disabled apps" 30 "pm list packages -d 2>/dev/null | sort"
}
topic_app_version() {
  [ -z "$PKG" ] && { note "app-version needs a package name: sh diagnose.sh app-version com.example"; return; }
  run "package $PKG" 30 "dumpsys package $PKG 2>/dev/null | grep -E 'versionName|versionCode|firstInstallTime|lastUpdateTime|installerPackageName|targetSdk|minSdk|signatures|pkgFlags' | head -n 20" && section_ok "package $PKG" || unavailable "package-$PKG"
  v=$(grep -m1 'versionName' "$REPORT" | tr -s ' '); [ -n "$v" ] && note "$PKG:$v"
  run "path $PKG" 10 "pm path $PKG 2>/dev/null"
}
topic_root() {
  run "root markers" 15 "id; ls -l /system/bin/su /system/xbin/su /sbin/su /debug_ramdisk/su 2>/dev/null; getprop ro.boot.verifiedbootstate; getprop ro.boot.flash.locked; getprop ro.debuggable; getprop ro.build.tags"
  vb=$(getprop ro.boot.verifiedbootstate 2>/dev/null); note "Verified boot state: ${vb:-unknown}; this script does not call su."
  run "magisk/kernelsu" 10 "ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap 2>/dev/null"
}
topic_access() {
  run "shizuku" 10 "pm path moe.shizuku.privileged.api 2>/dev/null; dumpsys activity services moe.shizuku.privileged.api 2>/dev/null | head -n 5"
  run "adb" 10 "getprop init.svc.adbd; getprop service.adb.tcp.port; settings get global adb_enabled 2>/dev/null; settings get global adb_wifi_enabled 2>/dev/null"
  st=$(getprop init.svc.adbd 2>/dev/null); note "adbd: ${st:-unknown}; wireless debugging setting: $(settings get global adb_wifi_enabled 2>/dev/null || echo unavailable)."
  note "For the app's own view of root/Shizuku/Wireless ADB routing, also call env_status."
}
topic_apk_install() {
  run "package manager install log" 30 "logcat -d -t 400 2>/dev/null | grep -iE 'PackageManager|INSTALL_FAILED|PackageInstaller' | tail -n 40"
  f=$(grep -o 'INSTALL_FAILED_[A-Z_]*' "$REPORT" | sort | uniq -c | sort -rn | head -n 3 | tr -s ' ' | tr '\n' ';')
  [ -n "$f" ] && note "Install failures seen: $f (UPDATE_INCOMPATIBLE = signature mismatch; VERSION_DOWNGRADE = lower versionCode; INSUFFICIENT_STORAGE = free space)."
  [ -n "$PKG" ] && run "installed signature of $PKG" 30 "dumpsys package $PKG 2>/dev/null | grep -A2 -i 'signatures'"
}
topic_logcat() {
  if [ -n "$PKG" ]; then pid=$(pidof "$PKG" 2>/dev/null); fi
  if [ -n "$pid" ]; then run "logcat errors ($PKG pid $pid)" 20 "logcat -d -t 500 --pid=$pid '*:W' 2>/dev/null"
  else run "logcat errors" 20 "logcat -d -t 500 '*:E' 2>/dev/null"; fi
  n=$(grep -cE ' E |/E ' "$REPORT"); note "$n error lines in the last 500 log entries."
  tags=$(grep -oE ' E [A-Za-z0-9_.]+|E/[A-Za-z0-9_.]+' "$REPORT" | sed 's/^ E //; s/^E\///' | sort | uniq -c | sort -rn | head -n 5 | tr -s ' ' | tr '\n' ';')
  [ -n "$tags" ] && note "Most frequent error tags: $tags"
}

case "$TOPIC" in
  storage) topic_storage ;;
  large-files) topic_large_files ;;
  app-cache) topic_app_cache ;;
  crashes) topic_crashes ;;
  cpu) topic_cpu ;;
  memory) topic_memory ;;
  battery) topic_battery ;;
  background) topic_background ;;
  network) topic_network ;;
  apps) topic_apps ;;
  app-version) topic_app_version ;;
  root) topic_root ;;
  access) topic_access ;;
  apk-install) topic_apk_install ;;
  logcat) topic_logcat ;;
  all) topic_storage; topic_memory; topic_cpu; topic_battery; topic_network; topic_crashes; topic_access; topic_root ;;
  *) echo "Unknown topic: $TOPIC"; echo "Topics: $TOPICS"; exit 2 ;;
esac

# JSON string: escape backslash and quote, turn tabs into spaces, drop other control characters.
jstr() { printf '"%s"' "$(printf '%s' "$1" | tr '\t' ' ' | tr -d '\000-\010\013-\037' | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ' | sed 's/ *$//')"; }
jlist() { # newline-separated items (each optionally starting with "- ") to a JSON array of strings
  first=1; printf '['
  printf '%s\n' "$1" | while IFS= read -r line; do
    line=${line#- }; [ -z "$line" ] && continue
    [ $first -eq 1 ] || printf ','; first=0; jstr "$line"
  done
  printf ']'
}
write_json() {
  case "$uid" in 0) priv=root;; 2000) priv=shell;; *) priv=app;; esac
  {
    printf '{"schema":1,"topic":%s,"package":%s,' "$(jstr "$TOPIC")" "$(jstr "$PKG")"
    printf '"generated":%s,"uid":%s,"privilege":"%s",' "$(jstr "$(date 2>/dev/null)")" "$(jstr "$uid")" "$priv"
    printf '"device":{"manufacturer":%s,"model":%s,"android":%s,"sdk":%s},' \
      "$(jstr "$(getprop ro.product.manufacturer 2>/dev/null)")" "$(jstr "$(getprop ro.product.model 2>/dev/null)")" \
      "$(jstr "$(getprop ro.build.version.release 2>/dev/null)")" "$(jstr "$(getprop ro.build.version.sdk 2>/dev/null)")"
    printf '"findings":%s,' "$(jlist "$SUMMARY")"
    printf '"unavailable":%s,' "$(jlist "$(printf '%s' "$UNAVAILABLE" | tr ' ' '\n')")"
    printf '"sections":['
    first=1
    printf '%s\n' "$SECTIONS" | while IFS='	' read -r rc name; do
      [ -z "$name" ] && continue
      [ $first -eq 1 ] || printf ','; first=0
      printf '{"name":%s,"exit":%s}' "$(jstr "$name")" "$rc"
    done
    printf '],"report":%s}\n' "$(jstr "$REPORT")"
  } >"$JSON" 2>/dev/null || JSON=""
}
write_json

echo "Diagnostics: $TOPIC"
echo "Report: $REPORT ($(wc -c <"$REPORT" 2>/dev/null) bytes; read sections with grep -n '=====' and read_file offset/limit)"
[ -n "$JSON" ] && echo "Structured: $JSON (schema 1: findings, unavailable, section exit codes)"
echo "Findings:$SUMMARY"
[ -n "$UNAVAILABLE" ] && echo "Unavailable at this privilege level:$UNAVAILABLE (retry with shell access=\"shizuku\" or root if the user allows)"
exit 0
