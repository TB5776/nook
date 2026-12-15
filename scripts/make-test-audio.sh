#!/bin/sh
# Generates spoken test clips with the macOS "say" voices, for the on-device speech tests.
set -eu
OUT="$(cd "$(dirname "$0")/.." && pwd)/app/src/androidTest/assets"
mkdir -p "$OUT"
clip() { say -v "$2" -o "$OUT/$1.wav" --file-format=WAVE --data-format=LEI16@16000 "$3"; }
for v in Daniel Samantha Moira; do
  clip "wake_timer_$v" "$v" "Hey Nook, set a timer for five minutes"
  clip "wake_pause_$v" "$v" "Hey Nook. [[slnc 900]] What time is it?"
  clip "nowake_$v" "$v" "Hey, look at this book. I took the hook off the nook shelf. They knew he took it."
done
