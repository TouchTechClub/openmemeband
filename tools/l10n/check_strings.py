#!/usr/bin/env python3
"""Validate Android string resources across all translated locales without Gradle.

Checks:
  1. Valid XML in base (values/) and every values-<locale>/ strings*.xml file.
  2. No missing translatable keys or extra/stale keys in any locale.
  3. Non-translatable strings (translatable="false") are not duplicated in locales.
  4. Format specifiers (%1$s, %2$d, etc.) match the base English strings. A literal %% isn't compared: some
     languages write the word instead.
  5. Escaped HTML tags (e.g. <b>, </b>) match English and are properly nested.
  6. Unescaped straight apostrophes (') are flagged (Android AAPT2 rejects them).
  7. Required CLDR plural quantities exist per locale (e.g. one/few/many/other for pl).
  8. Locale directories match localeFilters in app/build.gradle.kts and AppLocales.SUPPORTED.
  9. Warns about text much longer than the small place it goes in (tabs, pills).

Works from any directory; it fails rather than passes when it can't find the files.
"""

from __future__ import annotations

import collections
import glob
import os
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
RES_DIR = os.path.join("app", "src", "main", "res")
BASE_DIR = os.path.join(RES_DIR, "values")
GRADLE_FILE = os.path.join("app", "build.gradle.kts")
APP_LOCALES_FILE = os.path.join(
    "app", "src", "main", "kotlin", "club", "touchtech", "openmemeband", "features", "AppLocales.kt"
)

# Matches printf format specifiers including literal %%. The space flag ("% d") isn't used here, and
# without it "50 % rabatt" reads as a stray percent sign, not as a specifier.
FMT_RE = re.compile(r"%%|%(?:\d+\$)?[-#+0,(]*\d*(?:\.\d+)?[a-zA-Z]")
# Matches HTML-like tags inside Android string text (after XML entity decoding).
HTML_TAG_RE = re.compile(r"</?[a-zA-Z][a-zA-Z0-9]*\b[^>]*>")

# Text in these places is cut off when it's long: (name pattern, most columns), a wide letter being two.
COMPACT_SLOTS = [
    (re.compile(r"tab_(today|trends|workouts|band)"), 14),
    (re.compile(r"settings_theme_(system|light|dark)"), 14),
    (re.compile(r"settings_units_(metric|imperial)"), 14),
    (re.compile(r"band_off"), 12),
]

# CLDR plural quantities each language needs. A new language has to be added here.
REQUIRED_PLURALS: dict[str, set[str]] = {
    "en": {"one", "other"},
    "de": {"one", "other"},
    "nl": {"one", "other"},
    "tr": {"one", "other"},
    "el": {"one", "other"},
    "hi": {"one", "other"},
    # "many" is only for numbers like 1,000,000, so these can leave it out.
    "es": {"one", "other"},
    "fr": {"one", "other"},
    "it": {"one", "other"},
    "pt": {"one", "other"},
    "pl": {"one", "few", "many", "other"},
    "ru": {"one", "few", "many", "other"},
    "uk": {"one", "few", "many", "other"},
    "cs": {"one", "few", "many", "other"},
    "ro": {"one", "few", "other"},
    "zh": {"other"},
    "ja": {"other"},
    "ko": {"other"},
    "vi": {"other"},
    "th": {"other"},
    "in": {"other"},
}
# Languages where CLDR "one" matches numbers other than 1 (e.g. 0 & 1, or 1/21/31...),
# so Android Lint [ImpliedQuantity] requires the format specifier in quantity="one".
IMPLIED_QUANTITY_ONE: set[str] = {"fr", "pt", "hi", "ru", "uk"}
# Android's folder names keep the old codes.
LEGACY_RES_TO_BCP47: dict[str, str] = {"in": "id", "iw": "he", "ji": "yi"}


def extract_specifiers(text: str) -> collections.Counter[str]:
    return collections.Counter(m.group(0) for m in FMT_RE.finditer(text) if m.group(0) != "%%")


def tags_nested(text: str) -> bool:
    open_tags: list[str] = []
    for tag in HTML_TAG_RE.findall(text):
        name = re.sub(r"[</>]", "", tag).split()[0]
        if not tag.startswith("</"):
            open_tags.append(name)
        elif not open_tags or open_tags.pop() != name:
            return False
    return not open_tags


def columns(text: str) -> int:
    marks = ("Mn", "Me", "Cf")
    return sum(2 if unicodedata.east_asian_width(c) in "WF" else 1 for c in text if unicodedata.category(c) not in marks)


def has_unescaped_percent(text: str) -> bool:
    # Only flag when string actually contains format specifiers (Android treats plain "%" as literal
    # unless formatted, or when mixed with format args).
    stripped = FMT_RE.sub("", text)
    if "%" not in stripped:
        return False
    # If there is at least one format specifier alongside a stray %, AAPT2/String.format fails.
    return bool(extract_specifiers(text))


def has_unescaped_apostrophe(raw_text: str) -> bool:
    s = raw_text.strip()
    if len(s) >= 2 and s[0] == '"' and s[-1] == '"':
        return False
    i = 0
    while i < len(raw_text):
        ch = raw_text[i]
        if ch == "\\":
            i += 2
            continue
        if ch == "'":
            return True
        i += 1
    return False


def parse_dir(directory: str) -> tuple[dict[str, tuple[str, bool, bool, str]], dict[str, tuple[dict[str, str], str]], list[str]]:
    strings: dict[str, tuple[str, bool, bool, str]] = {}
    plurals: dict[str, tuple[dict[str, str], str]] = {}
    errors: list[str] = []

    for path in sorted(glob.glob(os.path.join(directory, "strings*.xml"))):
        fname = os.path.basename(path)
        try:
            tree = ET.parse(path)
        except ET.ParseError as exc:
            errors.append(f"{path}: XML parse error: {exc}")
            continue
        root = tree.getroot()
        for child in root:
            if child.tag == "string":
                name = child.attrib.get("name", "")
                if not name:
                    errors.append(f"{path}: <string> missing name attribute")
                    continue
                if name in strings:
                    errors.append(f"{path}: duplicate string '{name}' (already in {strings[name][3]})")
                    continue
                translatable = child.attrib.get("translatable", "true").lower() != "false"
                formatted = child.attrib.get("formatted", "true").lower() != "false"
                text = "".join(child.itertext())
                if has_unescaped_apostrophe(text):
                    errors.append(f"{path}: '{name}' has an unescaped straight apostrophe (use \\' or ’)")
                if formatted and has_unescaped_percent(text):
                    errors.append(f"{path}: '{name}' mixes format specifiers with an unescaped '%' (use '%%')")
                strings[name] = (text, translatable, formatted, fname)
            elif child.tag == "plurals":
                name = child.attrib.get("name", "")
                if not name:
                    errors.append(f"{path}: <plurals> missing name attribute")
                    continue
                if name in plurals:
                    errors.append(f"{path}: duplicate plurals '{name}' (already in {plurals[name][1]})")
                    continue
                items: dict[str, str] = {}
                for item in child.findall("item"):
                    q = item.attrib.get("quantity", "")
                    text = "".join(item.itertext())
                    if has_unescaped_apostrophe(text):
                        errors.append(f"{path}: plural '{name}[{q}]' has an unescaped straight apostrophe")
                    if has_unescaped_percent(text):
                        errors.append(f"{path}: plural '{name}[{q}]' mixes format specifiers with unescaped '%'")
                    items[q] = text
                plurals[name] = (items, fname)
    return strings, plurals, errors


def res_qualifier_to_bcp47(qual: str) -> str:
    # values-pt-rBR -> pt-BR, values-es -> es, values-in -> id, values-b+sr+Latn -> sr-Latn
    if qual.startswith("b+"):
        return qual[2:].replace("+", "-")
    m = re.fullmatch(r"([a-z]{2,3})-r([A-Z]{2})", qual)
    if m:
        lang = LEGACY_RES_TO_BCP47.get(m.group(1), m.group(1))
        return f"{lang}-{m.group(2)}"
    return LEGACY_RES_TO_BCP47.get(qual, qual)


def main() -> int:
    os.chdir(ROOT)
    for needed in (BASE_DIR, GRADLE_FILE, APP_LOCALES_FILE):
        if not os.path.exists(needed):
            print(f"ERROR: {os.path.join(ROOT, needed)} not found", file=sys.stderr)
            return 1

    errors: list[str] = []
    warnings: list[str] = []

    base_strings, base_plurals, base_errs = parse_dir(BASE_DIR)
    errors.extend(base_errs)
    if not base_strings:
        errors.append(f"{BASE_DIR}: no strings found")
    for pattern, _ in COMPACT_SLOTS:
        if not any(pattern.fullmatch(name) for name in base_strings):
            errors.append(f"tools/l10n/check_strings.py: COMPACT_SLOTS names no string: {pattern.pattern}")

    translatable_strings = {k: v for k, v in base_strings.items() if v[1]}
    non_translatable = {k for k, v in base_strings.items() if not v[1]}

    locale_dirs = sorted(
        d for d in glob.glob(os.path.join(RES_DIR, "values-*"))
        if os.path.isdir(d) and glob.glob(os.path.join(d, "strings*.xml"))
    )

    print(
        f"Base ({BASE_DIR}): {len(base_strings)} strings "
        f"({len(translatable_strings)} translatable, {len(non_translatable)} non-translatable), "
        f"{len(base_plurals)} plurals"
    )

    found_qualifiers = ["en"]
    for loc_dir in locale_dirs:
        qual = os.path.basename(loc_dir).removeprefix("values-")
        found_qualifiers.append(qual)
        lang_code = qual.split("-")[0]
        if lang_code not in REQUIRED_PLURALS:
            errors.append(f"{loc_dir}: add {lang_code}'s plural quantities to REQUIRED_PLURALS in tools/l10n/check_strings.py")
        req_plurals = REQUIRED_PLURALS.get(lang_code, {"other"})

        loc_strings, loc_plurals, loc_errs = parse_dir(loc_dir)
        errors.extend(loc_errs)

        missing_s = sorted(set(translatable_strings) - set(loc_strings))
        extra_s = sorted(set(loc_strings) - set(base_strings))
        dup_non_trans = sorted(set(loc_strings) & non_translatable)

        if missing_s:
            errors.append(f"{loc_dir}: missing {len(missing_s)} string(s): {', '.join(missing_s[:10])}" + (" ..." if len(missing_s) > 10 else ""))
        if extra_s:
            errors.append(f"{loc_dir}: {len(extra_s)} extra/unknown string(s): {', '.join(extra_s[:10])}")
        if dup_non_trans:
            errors.append(f"{loc_dir}: translates non-translatable string(s): {', '.join(dup_non_trans[:10])}")

        for name, (loc_text, _, loc_formatted, fname) in loc_strings.items():
            if name not in translatable_strings:
                continue
            base_text, _, base_formatted, base_fname = translatable_strings[name]
            if fname != base_fname:
                warnings.append(f"{loc_dir}/{fname}: '{name}' lives in {base_fname} in base values/")
            if base_formatted:
                base_specs = extract_specifiers(base_text)
                loc_specs = extract_specifiers(loc_text)
                if base_specs != loc_specs:
                    errors.append(f"{loc_dir}/{fname}: '{name}' format specifiers {dict(loc_specs)} != base {dict(base_specs)}")
            elif loc_formatted:
                warnings.append(f"{loc_dir}/{fname}: '{name}' should keep formatted=\"false\" like base values/")
            base_tags = collections.Counter(HTML_TAG_RE.findall(base_text))
            loc_tags = collections.Counter(HTML_TAG_RE.findall(loc_text))
            if base_tags != loc_tags:
                errors.append(f"{loc_dir}/{fname}: '{name}' HTML tags {dict(loc_tags)} != base {dict(base_tags)}")
            elif loc_tags and not tags_nested(loc_text):
                errors.append(f"{loc_dir}/{fname}: '{name}' closes its HTML tags in the wrong order")
            for pattern, most in COMPACT_SLOTS:
                if pattern.fullmatch(name) and columns(loc_text) > most:
                    warnings.append(f"{loc_dir}/{fname}: '{name}' is {columns(loc_text)} columns, over {most}: {loc_text}")

        missing_p = sorted(set(base_plurals) - set(loc_plurals))
        extra_p = sorted(set(loc_plurals) - set(base_plurals))
        if missing_p:
            errors.append(f"{loc_dir}: missing {len(missing_p)} plural(s): {', '.join(missing_p[:10])}")
        if extra_p:
            errors.append(f"{loc_dir}: {len(extra_p)} extra/unknown plural(s): {', '.join(extra_p[:10])}")

        for name, (loc_items, fname) in loc_plurals.items():
            if name not in base_plurals:
                continue
            base_items, _ = base_plurals[name]
            missing_q = sorted(req_plurals - set(loc_items))
            if missing_q:
                errors.append(f"{loc_dir}/{fname}: plural '{name}' missing required quantities for {lang_code}: {', '.join(missing_q)}")
            if req_plurals == {"other"}:
                extra_q = sorted(set(loc_items) - req_plurals)
                if extra_q:
                    errors.append(f"{loc_dir}/{fname}: plural '{name}' has unused quantities for {lang_code}: {', '.join(extra_q)}")
            # Base 'other' always carries the full placeholder set (some 'one' forms omit %d like "Every minute").
            ref_other = base_items.get("other", "")
            ref_other_specs = extract_specifiers(ref_other)
            ref_one_specs = extract_specifiers(base_items.get("one", ref_other))
            for q, loc_text in loc_items.items():
                loc_specs = extract_specifiers(loc_text)
                if q == "one" and lang_code not in IMPLIED_QUANTITY_ONE:
                    if loc_specs != ref_one_specs and loc_specs != ref_other_specs:
                        errors.append(
                            f"{loc_dir}/{fname}: plural '{name}[one]' specifiers {dict(loc_specs)} "
                            f"!= base one {dict(ref_one_specs)} / other {dict(ref_other_specs)}"
                        )
                elif loc_specs != ref_other_specs:
                    errors.append(
                        f"{loc_dir}/{fname}: plural '{name}[{q}]' specifiers {dict(loc_specs)} != base other {dict(ref_other_specs)}"
                    )

        print(f"Locale {qual:8s}: {len(loc_strings)}/{len(translatable_strings)} strings, {len(loc_plurals)}/{len(base_plurals)} plurals")

    # Verify app/build.gradle.kts localeFilters matches found qualifiers.
    with open(GRADLE_FILE, encoding="utf-8") as f:
        m = re.search(r"localeFilters\s*\+=\s*listOf\(([^)]*)\)", f.read())
    if not m:
        errors.append(f"{GRADLE_FILE}: missing androidResources.localeFilters list")
    else:
        configured = re.findall(r'"([^"]+)"', m.group(1))
        if set(configured) != set(found_qualifiers):
            errors.append(f"{GRADLE_FILE}: localeFilters {sorted(configured)} != res locales {sorted(found_qualifiers)}")

    # Verify AppLocales.SUPPORTED matches BCP-47 tags for found qualifiers.
    with open(APP_LOCALES_FILE, encoding="utf-8") as f:
        supported_tags = re.findall(r'AppLanguage\(\s*"([^"]+)"', f.read())
    expected_tags = [res_qualifier_to_bcp47(q) for q in found_qualifiers]
    if set(supported_tags) != set(expected_tags):
        errors.append(f"{APP_LOCALES_FILE}: SUPPORTED tags {sorted(supported_tags)} != res locales {sorted(expected_tags)}")

    for w in warnings:
        print(f"WARN: {w}", file=sys.stderr)
    for e in errors:
        print(f"ERROR: {e}", file=sys.stderr)

    if errors:
        print(f"\nFAILED with {len(errors)} error(s) and {len(warnings)} warning(s).", file=sys.stderr)
        return 1
    print(f"\nOK ({len(found_qualifiers)} locale(s), 0 errors, {len(warnings)} warning(s)).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
