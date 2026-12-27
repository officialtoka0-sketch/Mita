#!/usr/bin/env bash
# GitHub refuses files > 100 MB, so the two biggest voice models are stored in the repo as 45 MB parts
# (model_parts/). This joins them back into app/src/main/assets/models/.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
join() {  # join <parts-dir> <file-name> <target-dir>
  local dir="$1" name="$2" dest="$3"
  if [ -s "$dest/$name" ]; then echo "ok: $dest/$name"; return; fi
  if ls "$dir/$name.part"* >/dev/null 2>&1; then
    mkdir -p "$dest"; cat "$dir/$name.part"* > "$dest/$name"; echo "joined: $dest/$name ($(du -h "$dest/$name" | cut -f1))"
  else
    echo "parts for $name not found in $dir (fetch_deps.sh will download it)"
  fi
}
join model_parts/kokoro  model.int8.onnx          app/src/main/assets/models/kokoro
join model_parts/whisper base-decoder.int8.onnx   app/src/main/assets/models/whisper
