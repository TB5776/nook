#!/usr/bin/env python3
"""Swaps the wake word model's 30 MB table of which words follow which for an empty one.

Nook gives Vosk its own short list of words to listen for, so the only thing it needs from that table is the
number each word goes by. Usage: trim-wake-model.py graph/Gr.fst SpeechPipeline.kt
"""
import json, re, struct, sys

FST, SYMBOLS = 2125659606, 2125658996
graph, source = sys.argv[1:]
data = open(graph, "rb").read()
at = 0


def take(kind):
    global at
    value = struct.unpack_from("<" + kind, data, at)[0]
    at += struct.calcsize(kind)
    return value


def text():
    global at
    size = take("i")
    at += size
    return data[at - size:at]


def put(value):
    return struct.pack("<i", len(value)) + value


assert take("i") == FST
if text() != b"ngram":
    sys.exit("Already trimmed")
text()
for kind in "iiQqqq":
    take(kind)
assert take("i") == SYMBOLS
name, spare, count = text(), take("q"), take("q")
words = {}
for _ in range(count):
    word = text()
    words[word] = take("q")

phrases = json.loads(re.search(r'WAKE_GRAMMAR =\s*"""(.*?)"""', open(source).read(), re.S)[1])
wanted = {w.encode() for p in phrases for w in p.split()} | {b"<eps>", b"<s>", b"</s>", b"#0", b"[unk]", b"<UNK>"}
missing = {w.encode() for p in phrases for w in p.split()} - words.keys()
assert not missing, f"The model doesn't know {missing}"
kept = {w: n for w, n in words.items() if w in wanted}
table = struct.pack("<i", SYMBOLS) + put(name) + struct.pack("<qq", spare, len(kept))
table += b"".join(put(w) + struct.pack("<q", n) for w, n in kept.items())

# One state, which is both the start and the end, and no arcs.
out = struct.pack("<i", FST) + put(b"vector") + put(b"standard") + struct.pack("<iiQqqq", 2, 3, 0x3, 0, 1, 0)
out += table + table + struct.pack("<fq", 0.0, 0)
open(graph, "wb").write(out)
print(f"Kept {len(kept)} of {count} words, {len(data)} to {len(out)} bytes")
