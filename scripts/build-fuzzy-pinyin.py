"""Build fuzzy character and phrase candidates from keyboard18 (see SOURCE-pinyin.txt)."""
import gzip
import struct
from itertools import product
from pathlib import Path

main = Path(__file__).resolve().parents[1] / "app/src/main"
resources = main / "resources/xatype"


def variants(syllable):
    initials = {syllable}
    if syllable.startswith(("z", "c", "s")):
        rest = syllable[1:].removeprefix("h")
        initials.update((syllable[0] + rest, syllable[0] + "h" + rest))
    keys = initials.copy()
    for key in initials:
        if key.endswith(("ang", "eng", "ing", "ong")):
            keys.add(key[:-1])
        elif key.endswith(("an", "en", "in", "on")):
            keys.add(key + "g")
    return keys


def rows(groups):
    for key, words in sorted(groups.items()):
        best = sorted(words, key=words.get, reverse=True)[:8]
        yield "\t".join([key, *best]) + "\n"


characters = {}
phrases = {}
for table in ("pinyin.table", "extra.table"):
    with gzip.open(main / "assets/keyboard18" / table, "rt", encoding="utf8") as source:
        for line in source:
            word, spelling, weight = line.rstrip().split("\t")
            syllables = spelling.split()
            if not syllables or not all(s.isascii() and s.isalpha() for s in syllables):
                continue
            if len(syllables) == 1:
                if len(word) != 1 or table != "pinyin.table":
                    continue
                groups = characters
            else:
                groups = phrases
            exact = "".join(syllables)
            for parts in product(*map(variants, syllables)):
                key = "".join(parts)
                if key == exact:
                    continue
                words = groups.setdefault(key, {})
                words[word] = max(words.get(word, 0), int(weight))

(resources / "fuzzy-pinyin.tsv").write_text("".join(rows(characters)), encoding="utf8", newline="\n")
# DataInputStream format: block count, then first ASCII key (writeUTF), size and gzip TSV.
# Bounded blocks avoid inflating all words starting with e.g. "z" during a keystroke.
block_size = 512
lines = list(rows(phrases))
with (resources / "fuzzy-phrases.bin").open("wb") as output:
    output.write(struct.pack(">I", (len(lines) + block_size - 1) // block_size))
    for offset in range(0, len(lines), block_size):
        first = lines[offset].split("\t", 1)[0].encode("ascii")
        block = gzip.compress("".join(lines[offset:offset + block_size]).encode(), mtime=0)
        output.write(struct.pack(">H", len(first)) + first)
        output.write(struct.pack(">I", len(block)) + block)
