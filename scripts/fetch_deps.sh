#!/usr/bin/env bash
# Downloads everything that is NOT stored in git: llama.cpp sources, sherpa-onnx native libs
# and the voice models (Whisper base + Silero VAD + Kokoro EN + Piper RU) that are packed into the APK.
# Usage: bash scripts/fetch_deps.sh [--no-models]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

LLAMA_SHA="f6d944f6d5d3fd08e21414811d592a68d1f2c558"   # the llama.cpp commit the JNI code in lib/ was taken from
SHERPA_VER="2.0.3"
GH="https://github.com/k2-fsa/sherpa-onnx/releases/download"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT

echo "== llama.cpp @ $LLAMA_SHA"
if [ ! -f third_party/llama.cpp/CMakeLists.txt ]; then
  mkdir -p third_party/llama.cpp
  ( cd third_party/llama.cpp
    git init -q
    git remote add origin https://github.com/ggml-org/llama.cpp.git
    git fetch -q --depth 1 origin "$LLAMA_SHA"
    git checkout -q FETCH_HEAD )
fi

echo "== sherpa-onnx $SHERPA_VER native libs (arm64-v8a)"
JNI="app/src/main/jniLibs/arm64-v8a"
JNIX="app/src/main/jniLibs/x86_64"            # only for the emulator smoke test (WITH_X86=1)
if [ ! -f "$JNI/libsherpa-onnx-jni.so" ] || { [ -n "${WITH_X86:-}" ] && [ ! -f "$JNIX/libsherpa-onnx-jni.so" ]; }; then
  curl -fL --retry 3 -o "$TMP/sherpa.tar.bz2" "$GH/v$SHERPA_VER/sherpa-onnx-v$SHERPA_VER-android.tar.bz2"
  tar xjf "$TMP/sherpa.tar.bz2" -C "$TMP"
  mkdir -p "$JNI"; cp "$TMP"/jniLibs/arm64-v8a/*.so "$JNI/"
  if [ -n "${WITH_X86:-}" ]; then mkdir -p "$JNIX"; cp "$TMP"/jniLibs/x86_64/*.so "$JNIX/"; fi
fi

[ "${1:-}" = "--no-models" ] && { echo "skip models"; exit 0; }

bash "$ROOT/scripts/assemble_models.sh"
A="app/src/main/assets/models"
mkdir -p "$A/whisper" "$A/kokoro" "$A/piper-ru"

echo "== Silero VAD"
[ -f "$A/silero_vad.onnx" ] || curl -fL --retry 3 -o "$A/silero_vad.onnx" "$GH/asr-models/silero_vad.onnx"

echo "== Whisper base (multilingual, int8)"
if [ ! -s "$A/whisper/base-encoder.int8.onnx" ] || [ ! -s "$A/whisper/base-decoder.int8.onnx" ]; then
  curl -fL --retry 3 -o "$TMP/w.tar.bz2" "$GH/asr-models/sherpa-onnx-whisper-base.tar.bz2"
  tar xjf "$TMP/w.tar.bz2" -C "$TMP"
  cp "$TMP"/sherpa-onnx-whisper-base/base-encoder.int8.onnx "$TMP"/sherpa-onnx-whisper-base/base-decoder.int8.onnx "$TMP"/sherpa-onnx-whisper-base/base-tokens.txt "$A/whisper/"
fi

echo "== Kokoro multi-lang v1.0 int8 (English voice)"
if [ ! -s "$A/kokoro/model.int8.onnx" ] || [ ! -s "$A/kokoro/voices.bin" ]; then
  curl -fL --retry 3 -o "$TMP/k.tar.bz2" "$GH/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2"
  tar xjf "$TMP/k.tar.bz2" -C "$TMP"
  D="$TMP/kokoro-int8-multi-lang-v1_0"
  cp "$D/model.int8.onnx" "$D/voices.bin" "$D/tokens.txt" "$D/lexicon-us-en.txt" "$A/kokoro/"
fi

echo "== Piper ru_RU irina medium (Russian voice)"
if [ ! -f "$A/piper-ru/tokens.txt" ]; then
  curl -fL --retry 3 -o "$TMP/p.tar.bz2" "$GH/tts-models/vits-piper-ru_RU-irina-medium.tar.bz2"
  tar xjf "$TMP/p.tar.bz2" -C "$TMP"
  D="$TMP/vits-piper-ru_RU-irina-medium"
  cp "$(ls "$D"/*.onnx | head -1)" "$A/piper-ru/model.onnx"; cp "$D/tokens.txt" "$A/piper-ru/"
  ls "$A/piper-ru"
fi
du -sh "$A"
echo "done"
