#!/usr/bin/env bash
# Starts the ADB-hosted renderer on the connected device.
#
# Runs the classes out of the installed APK, so there is nothing to push. Must be re-run after every
# reboot: the shell UID is only reachable while adb has a session.
set -euo pipefail

PKG="com.hilight.studio"
ADB="${ADB:-adb}"

APK="$($ADB shell pm path $PKG | head -1 | tr -d '\r' | cut -d: -f2)"
[ -n "$APK" ] || { echo "$PKG is not installed — run ./gradlew :app:installGithubDebug first"; exit 1; }

INSTANCE="adb-$("$ADB" shell cat /proc/sys/kernel/random/uuid | tr -d '\r\n')"
[ "$INSTANCE" != "adb-" ] || { echo "could not create a renderer instance ID"; exit 1; }

# Stop only the exact HiLight helper entry point or Shizuku service process, then wait for every
# matched PID to exit. Each is asked to stop with /data/local/tmp/hilight-stop.<pid>.<start ticks>
# (plus the older hilight-stop.<pid>) so it can clean up the LEDs first (ART runs no cleanup on
# SIGTERM); TERM is the fallback when its start time can't be read, and after 4.5 seconds. An empty/unreadable cmdline belonging to app_process is unresolved and fails
# closed. Reset and launch share one phone-shell invocation, so nothing can enter between the final
# survivor check and the new helper. The new helper's explicit instance ID is mandatory.
# Argv is read with the shell's NUL-delimited read, and readlink runs only for an empty cmdline with
# an executable, so kernel threads cost no fork. Must stay identical to adbPhoneReset in
# app/src/main/java/com/hilight/studio/SetupScreen.kt (a unit test checks).
PHONE_RESET='live=1; i=0; while [ $i -lt 65 ] && [ $live = 1 ]; do live=0; for d in /proc/[0-9]*; do p=${d#/proc/}; a=; b=; c=; { IFS= read -r -d "" a; case ${a##*/} in app_process|app_process32|app_process64) IFS= read -r -d "" b; IFS= read -r -d "" c;; esac; } 2>/dev/null < $d/cmdline; case x$a in x) [ -e $d/exe ] || continue; e=$(readlink $d/exe 2>/dev/null); case ${e##*/} in app_process|app_process32|app_process64) exit 1;; esac; continue;; esac; case ${a##*/}:$b:$c in app_process:/:com.hilight.core.AdbHelper|app_process32:/:com.hilight.core.AdbHelper|app_process64:/:com.hilight.core.AdbHelper) ;; *) case $a in com.hilight.studio:hilight) ;; *) continue;; esac;; esac; f=/data/local/tmp/hilight-stop.$p; if [ $i -lt 45 ] && { t=; read -r t < $d/stat && t=${t##*) } && set -- $t && case x${20} in x|x*[!0-9]*) false;; esac && { echo ${20} > $f.t$$ && mv -f $f.t$$ $f.${20} || { rm -f $f.t$$; false; }; } && { echo ${20} > $f.t$$ && mv -f $f.t$$ $f || rm -f $f.t$$; :; }; } 2>/dev/null; then :; else x=; y=; z=; { IFS= read -r -d "" x; case ${x##*/} in app_process|app_process32|app_process64) IFS= read -r -d "" y; IFS= read -r -d "" z;; esac; } 2>/dev/null < $d/cmdline; case $x:$y:$z in $a:$b:$c) kill -TERM $p 2>/dev/null || [ ! -d $d ] || exit 1;; esac; fi; live=1; done; [ $live = 1 ] && sleep 0.1; i=$((i + 1)); done; rm -f /data/local/tmp/hilight-stop.* 2>/dev/null; [ $live = 0 ] || exit 1'
"$ADB" shell "$PHONE_RESET; CLASSPATH='$APK' nohup app_process / com.hilight.core.AdbHelper --owner adb --instance '$INSTANCE' --exclusive >/data/local/tmp/hilight.log 2>&1 &"

echo "renderer launched; synchronous startup cleanup can take about 2-3 seconds"
sleep 4
$ADB shell "tail -3 /data/local/tmp/hilight.log" || true
"$ADB" shell "pgrep -f 'com.hilight.core.AdbHelper.*--instance $INSTANCE'" >/dev/null \
  && echo "renderer running" \
  || { echo "failed to start; see /data/local/tmp/hilight.log"; exit 1; }
