"""Build single-syllable alternatives from keyboard18 (see its SOURCE-pinyin.txt)."""
import gzip
from pathlib import Path

main = Path(__file__).resolve().parents[1] / "app/src/main"
groups = {}
with gzip.open(main / "assets/keyboard18/pinyin.table", "rt", encoding="utf8") as source:
    for line in source:
        char, syllable, weight = line.rstrip().split("\t")
        if len(char) != 1 or not syllable.isascii() or not syllable.isalpha():
            continue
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
        for key in keys - {syllable}:
            words = groups.setdefault(key, {})
            words[char] = max(words.get(char, 0), int(weight))

with (main / "resources/xatype/fuzzy-pinyin.tsv").open("w", encoding="utf8", newline="\n") as output:
    for key, words in sorted(groups.items()):
        best = sorted(words, key=words.get, reverse=True)[:8]
        print(key, *best, sep="\t", file=output)
