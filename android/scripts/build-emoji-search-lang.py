#!/usr/bin/env python3
"""Builds the Android keyboard's emoji search index for a language other than English and French.

As build-emoji-search-fr.py does for French: the names and keywords of Unicode CLDR 49 (Unicode License v3, the
same licence as assets/licenses/unicode.txt), in the English index's catalog order and the same
"emoji<TAB>name words|keywords" format. Nothing is added to CLDR's words.

    python3 android/scripts/build-emoji-search-lang.py LANG CLDR_DIR

LANG is de, es, it, nb or tr. CLDR_DIR holds <lang>-annotations.json and <lang>-annotationsDerived.json from CLDR
49 (unicode-org/cldr-json, tag 49.0.0), Bokmål's under CLDR's "no". Writes
android/app/src/main/assets/emoji/search-<lang>.txt.

The words keep their accents: the keyboard folds them when it reads the asset (EmojiText), and TalkBack reads the
real names. The name column keeps every word of the CLDR name; the keyword column drops the language's function
words, which fill CLDR's phrases and would otherwise match every common-word query.

There is no Chinese index: Hox has no keys that type Chinese into the search field.
"""

import json
import pathlib
import re
import sys
import unicodedata

HERE = pathlib.Path(__file__).resolve().parent
ANDROID = HERE.parent
REPO = ANDROID.parent
EMOJI = ANDROID / "app" / "src" / "main" / "assets" / "emoji"

# Per language: its English name, CLDR's code, and the function words dropped from the keyword column (folded).
LANGUAGES = {
    "de": ("German", "de", """
        am an auf aus bei beim das dem den der des die ein eine einem einen einer eines fur im in ins mit oder
        uber um und unter vom von vor zu zum zur
        """),
    "es": ("Spanish", "es", """
        a al con de del e el en la las lo los o para por sin su sus un una unas unos y
        """),
    "it": ("Italian", "it", """
        a ad agli ai al all alla alle allo con d da dagli dai dal dall dalla dalle dallo de degli dei del dell
        della delle dello di e ed gli i il in l la le lo nei nel nell nella nelle nello o per su sugli sui sul
        sull sulla sulle sullo un una uno
        """),
    "nb": ("Norwegian Bokmål", "no", """
        av de den det en et ei for fra i med og om pa som til ved
        """),
    "tr": ("Turkish", "tr", """
        bir icin ile ve veya
        """),
}

# What the search promises, checked so a source update cannot quietly drop one.
REQUIRED = {
    "de": {"❤️": ["herz"], "🐶": ["hund"], "🚗": ["auto"], "☀️": ["sonne"]},
    "es": {"❤️": ["corazon"], "🐶": ["perro"], "🚗": ["coche"], "☀️": ["sol"]},
    "it": {"❤️": ["cuore"], "🐶": ["cane"], "🚗": ["auto"], "☀️": ["sole"]},
    "nb": {"❤️": ["hjerte"], "🐶": ["hund"], "🚗": ["bil"], "☀️": ["sol"]},
    "tr": {"❤️": ["kalp"], "🐶": ["kopek"], "🚗": ["araba"], "☀️": ["gunes"]},
}


def lower(text, language):
    """Lowercase as the language writes it: Turkish I is ı and İ is i."""
    if language == "tr":
        text = text.replace("İ", "i").replace("I", "ı")
    return text.lower()


def fold(text):
    """Must match EmojiText.fold in the keyboard: NFD, marks dropped, lowercased, the letters NFD leaves whole
    spelled out, curly apostrophes straightened."""
    text = unicodedata.normalize("NFD", text.replace("’", "'"))
    text = "".join(c for c in text if not unicodedata.combining(c)).lower()
    for letter, spelled in (("œ", "oe"), ("æ", "ae"), ("ß", "ss"), ("ø", "o"), ("ı", "i")):
        text = text.replace(letter, spelled)
    return text


def words(text, language, split_apostrophes):
    """Lowercased words of a CLDR phrase, accents kept. With split_apostrophes, an elision separates."""
    out = []
    for part in re.split(r"[^\w’']+", lower(text, language)):
        if not part:
            continue
        part = part.replace("’", "'")
        out.extend(piece for piece in (part.split("'") if split_apostrophes else [part]) if piece)
    return out


def rows(language, cldr):
    _, code, stop_words = LANGUAGES[language]
    stop = set(stop_words.split())
    ann = json.loads((cldr / f"{code}-annotations.json").read_text(encoding="utf-8"))["annotations"]["annotations"]
    der = json.loads((cldr / f"{code}-annotationsDerived.json").read_text(encoding="utf-8"))
    der = der["annotationsDerived"]["annotations"]
    catalog = [raw.split("\t")[0] for raw in (EMOJI / "search-en.txt").read_text(encoding="utf-8").splitlines()
               if raw and raw[0] != "#"]
    out = []
    for emoji in catalog:
        key = emoji.replace("️", "")
        source = ann.get(key) or der.get(key)
        if not source:
            raise SystemExit(f"{emoji}: no CLDR {language} entry")
        tts = source.get("tts") or []
        if len(tts) != 1:
            raise SystemExit(f"{emoji}: expected one {language} name, got {tts}")
        name = words(tts[0], language, split_apostrophes=False)
        if not name:
            raise SystemExit(f"{emoji}: empty {language} name")
        seen = {fold(w) for w in name}
        keywords = []
        for phrase in source.get("default", []):
            for word in words(phrase, language, split_apostrophes=True):
                folded = fold(word)
                if folded in stop or len(folded) < 2 or folded in seen:
                    continue
                seen.add(folded)
                keywords.append(word)
        out.append((emoji, name, keywords))
    return out


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in LANGUAGES:
        raise SystemExit(f"usage: {sys.argv[0]} {'|'.join(LANGUAGES)} CLDR_DIR")
    language = sys.argv[1]
    built = rows(language, pathlib.Path(sys.argv[2]))
    found = {emoji: {fold(w) for w in name + keywords} for emoji, name, keywords in built}
    for emoji, needed in REQUIRED[language].items():
        for word in needed:
            if word not in found[emoji]:
                raise SystemExit(f"{emoji}: {word!r} missing from the {language} words")
    header = (
        f"# Generated by android/scripts/build-emoji-search-lang.py {language}; do not edit.\n"
        f"# From Unicode CLDR 49 {LANGUAGES[language][0]} annotations and annotationsDerived (Unicode License v3,\n"
        "# assets/licenses/unicode.txt), in the iPhone catalog's order. Words keep their accents;\n"
        "# the keyboard folds them when reading.\n"
        "# emoji<TAB>name words|keywords\n"
    )
    out = EMOJI / f"search-{language}.txt"
    out.write_text(header + "".join(
        f"{emoji}\t{' '.join(name)}|{' '.join(keywords)}\n" for emoji, name, keywords in built), encoding="utf-8")
    print(f"{out.relative_to(REPO)}: {len(built)} emoji, {out.stat().st_size // 1024} KB")


if __name__ == "__main__":
    main()
