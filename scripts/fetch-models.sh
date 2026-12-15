#!/bin/sh
# Downloads the speech library and models (about 215 MB), checks them, and puts them where the build expects.
# Files already in $NOOK_DOWNLOADS (default: a temporary folder) are reused.
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ASSETS="$ROOT/app/src/main/assets"
SHERPA=https://github.com/k2-fsa/sherpa-onnx/releases/download
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
DL="${NOOK_DOWNLOADS:-$TMP}"

get() { # url sha256
  f="$DL/$(basename "$1")"
  [ -f "$f" ] || curl -fL -o "$f" "$1"
  echo "$2  $f" | shasum -a 256 -c - >/dev/null || { echo "Checksum mismatch: $f" >&2; exit 1; }
}

# The last version that can still turn English text into phonemes by itself; 2.x dropped it.
get $SHERPA/v1.13.8/sherpa-onnx-1.13.8.aar 633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96
mkdir -p "$ROOT/app/libs"; cp "$f" "$ROOT/app/libs/"

# Wake word
get https://alphacephei.com/vosk/models/vosk-model-small-en-gb-0.15.zip eab539cf040c1dc907c9f10102cadd3011f17eb24c1c5f74b0460cc3e7e2804a
unzip -q "$f" -d "$TMP"; rm -rf "$ASSETS/model-en-gb"; mkdir -p "$ASSETS"
mv "$TMP/vosk-model-small-en-gb-0.15" "$ASSETS/model-en-gb"
# Vosk re-unpacks the model on the device whenever this id changes.
printf vosk-model-small-en-gb-0.15-nook1 > "$ASSETS/model-en-gb/uuid"

python3 "$ROOT/scripts/trim-wake-model.py" "$ASSETS/model-en-gb/graph/Gr.fst" "$ROOT/app/src/main/java/app/nook/voice/SpeechPipeline.kt"

# Dictation
get $SHERPA/asr-models/sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2 c8676e5ff9ac2a85296e53ee0fd4d5fb1db6770e7a7647166eeafe349ade6834
tar xjf "$f" -C "$TMP"; rm -rf "$ASSETS/dictation"; mkdir -p "$ASSETS/dictation"
for x in encoder.onnx decoder.onnx joiner.onnx tokens.txt; do mv "$TMP"/*kroko*/$x "$ASSETS/dictation/"; done
python3 -m venv "$TMP/python"; "$TMP/python/bin/pip" -q install onnxruntime==1.28.0
"$TMP/python/bin/python" "$ROOT/scripts/prepare-dictation.py" "$ASSETS/dictation"

# Voices
rm -rf "$ASSETS/voices"; mkdir -p "$ASSETS/voices/espeak-ng-data"
voice() { # id, name in the release, sha256
  get $SHERPA/tts-models/vits-piper-en_GB-$2-medium-int8.tar.bz2 $3
  tar xjf "$f" -C "$TMP"; v="$TMP/vits-piper-en_GB-$2-medium-int8"
  mv "$v"/*.onnx "$ASSETS/voices/$1.onnx"; mv "$v/tokens.txt" "$ASSETS/voices/$1.tokens.txt"
}
voice jenny jenny_dioco db7ed4edd3c1e28b1afdecd9a77f5cb44db326f687632ffd364be513ec6a11e6
voice alba alba f7581d123ae977f64f3032bb247d4deeac8440e881d918d36fdd36d8f1030fb7
voice northern northern_english_male 9b2afdc8f35426f6b2739f255e67841679a52b56d19ece874a1eae208cb88ad1
# Pronunciation data, English only.
for x in phondata phonindex phontab intonations en_dict lang; do cp -R "$v/espeak-ng-data/$x" "$ASSETS/voices/espeak-ng-data/"; done
echo "Speech library and models are ready"
