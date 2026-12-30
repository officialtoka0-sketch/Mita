#!/usr/bin/env bash
# Runs inside the Android emulator (CI): installs the debug APK, starts it with the debug hook, takes screenshots when the app asks.
set -u
APK=app/build/outputs/apk/debug/app-debug.apk
PKG=com.mita.ai
OUT=smoke_out; mkdir -p $OUT
adb wait-for-device; adb shell input keyevent 82 || true
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put global window_animation_scale 0 || true
adb logcat -c; (adb logcat -v threadtime -b all > $OUT/logcat_stream.txt 2>&1 &) ; sleep 1
echo "emulator ready: $(adb shell getprop ro.build.version.release) sdk $(adb shell getprop ro.build.version.sdk) abi $(adb shell getprop ro.product.cpu.abi)" | tee $OUT/emulator.txt
adb install -r -g "$APK" 2>&1 | tail -2 | tee $OUT/install.txt
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell pm grant $PKG android.permission.RECORD_AUDIO 2>/dev/null || true
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
adb push stories260K.gguf /data/local/tmp/test.gguf >/dev/null 2>&1 && adb shell chmod 644 /data/local/tmp/test.gguf
adb shell am start -W -n $PKG/.MainActivity -a com.mita.ai.DEBUG --es model /data/local/tmp/test.gguf --ez wake true --ez overlay true --ez tts true --ez mic true \
   --es gestures "heart_eyes,tears_of_joy,dizzy,star_struck,wave,walk_right,tp" --es say "Hello Mita, how are you?" | tee $OUT/start.txt
done_shots=""
for i in $(seq 1 360); do   # up to 18 minutes
  st=$(adb shell run-as $PKG cat files/debug_state.txt 2>/dev/null)
  for name in $(echo "$st" | grep -o '^\[SHOT [^]]*\]' | sed 's/\[SHOT //; s/\]//'); do
    case " $done_shots " in *" $name "*) ;; *) sleep 1; adb exec-out screencap -p > $OUT/shot_$name.png 2>/dev/null; done_shots="$done_shots $name"; echo "shot $name";; esac
  done
  echo "$(date +%T) pid=$(adb shell pidof $PKG | tr -d "\r") state_bytes=${#st}" >> $OUT/watch.txt
  echo "$st" | grep -q "debug run finished" && break
  sleep 3
done
win() { adb shell dumpsys window windows 2>/dev/null | grep -E "Window\{.* com\.mita\.ai[}/ ]" -A8 | grep -E "Window\{|mFrame=|mAttrs=" | head -8; }
echo "--- before drag" > $OUT/drag.txt; win >> $OUT/drag.txt
adb shell input swipe 350 1250 650 900 500; sleep 2; echo "--- after drag" >> $OUT/drag.txt; win >> $OUT/drag.txt
adb exec-out screencap -p > $OUT/shot_after_drag.png 2>/dev/null
adb shell uiautomator dump /sdcard/ui_end.xml >/dev/null 2>&1; adb pull /sdcard/ui_end.xml $OUT/ >/dev/null 2>&1
adb shell input keyevent KEYCODE_HOME; sleep 3; adb exec-out screencap -p > $OUT/shot_launcher.png 2>/dev/null
adb shell dumpsys window windows 2>/dev/null | grep -iE "Window\{.*(mita|ai\.mita)" -A6 | grep -iE "Window\{|mFrame|type=|ty=|isVisible|mViewVisibility" | head -20 > $OUT/windows.txt
adb logcat -d -b all -v threadtime > $OUT/logcat_full.txt
pkill -f 'adb logcat' || true
grep -E "FATAL EXCEPTION|UnsatisfiedLinkError|SIGSEGV|Fatal signal|ANR in com.mita|am_crash.*mita|Process com.mita.ai .* has died|died: .*com.mita.ai" $OUT/logcat_full.txt | head -40 > $OUT/crash_lines.txt
grep -E "mita|Mita|MitaBrain|MitaEars|AvatarEngine|MorphRig|AvatarRig|SpeechOut|ai-chat|InferenceEngine|sherpa|Filament|filament|gltfio|PhoneActions|DEBUG|tombstone|backtrace|libc +: Fatal" $OUT/logcat_full.txt | grep -vE "Choreographer|EGL_emulation" | tail -200 > $OUT/app_log.txt
adb shell run-as $PKG cat files/debug_state.txt > $OUT/debug_state.txt 2>&1
adb shell run-as $PKG cat files/last_crash.txt > $OUT/last_crash.txt 2>&1
adb shell dumpsys meminfo $PKG | head -40 > $OUT/meminfo.txt 2>&1
echo "done"
