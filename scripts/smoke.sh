#!/usr/bin/env bash
# Runs inside the Android emulator (CI). Installs the debug APK, starts it, drives the debug hook and collects evidence.
set -u
APK=app/build/outputs/apk/debug/app-debug.apk
PKG=com.mita.ai
OUT=smoke_out; mkdir -p $OUT
adb wait-for-device; adb shell input keyevent 82 || true
adb install -r -g "$APK" 2>&1 | tail -2 | tee $OUT/install.txt
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell pm grant $PKG android.permission.RECORD_AUDIO 2>/dev/null || true
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
adb push stories260K.gguf /data/local/tmp/test.gguf >/dev/null 2>&1 && adb shell chmod 644 /data/local/tmp/test.gguf
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity -a com.mita.ai.DEBUG --es model /data/local/tmp/test.gguf --ez wake true --es say "Hello Mita, how are you?" | tee $OUT/start.txt
dump_ui() { adb shell uiautomator dump /sdcard/ui_$1.xml >/dev/null 2>&1; adb pull /sdcard/ui_$1.xml $OUT/ >/dev/null 2>&1; adb exec-out screencap -p > $OUT/screen_$1.png 2>/dev/null; }
sleep 25; dump_ui 1
sleep 60; dump_ui 2
sleep 90; dump_ui 3
adb logcat -d -t 6000 > $OUT/logcat_full.txt
grep -E "FATAL EXCEPTION|AndroidRuntime|UnsatisfiedLinkError|SIGSEGV|signal 11|Fatal signal|ANR in" $OUT/logcat_full.txt | head -40 > $OUT/crash_lines.txt
grep -E "MitaBrain|MitaEars|AvatarEngine|MorphRig|AvatarRig|SpeechOut|MitaService|ai_chat|AiChat|InferenceEngine|llama|sherpa|Filament|gltfio" $OUT/logcat_full.txt | tail -120 > $OUT/app_log.txt
adb shell run-as $PKG cat files/debug_state.txt > $OUT/debug_state.txt 2>&1
adb shell run-as $PKG cat files/last_crash.txt > $OUT/last_crash.txt 2>&1
adb shell dumpsys meminfo $PKG | head -30 > $OUT/meminfo.txt 2>&1
adb shell "pidof $PKG" > $OUT/pid.txt 2>&1
echo "done"
