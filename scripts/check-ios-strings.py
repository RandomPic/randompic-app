#!/usr/bin/env python3
"""Checks the iOS app's texts against its string catalogs (issue #52).

    scripts/check-ios-strings.py iosApp/iosApp/Localizable.xcstrings iosApp/iosApp/InfoPlist.xcstrings \
        [--built iosApp/build]

Fails when:
  - an entry of a catalog has no French translation, or has one whose format specifiers (%@, %lld,
    ...) differ from those of the English text. Entries marked "shouldTranslate": false (the app's
    name, signs, the debug network test, English only as on Android) are left as they are.
  - with --built, a text of the app's code is missing from Localizable.xcstrings. The compiler lists
    the code's texts in .stringsdata files when the app is built with SWIFT_EMIT_LOC_STRINGS, which
    Xcode itself only reads to update the catalog in its editor: without a Mac, this check is what
    keeps the catalog complete.

The first part runs anywhere; the second needs an Xcode build (scripts/test-ios.sh runs both).
"""
import json
import pathlib
import re
import sys

LANGUAGE = "fr"
SPECIFIER = re.compile(r"%(?:\d+\$)?(@|lld|ld|llu|lu|d|u|f|lf)")


def specifiers(text):
    return sorted(SPECIFIER.findall(text))


def translations(entry):
    """The French texts of an entry, one per plural form, or None when it has none."""
    french = entry.get("localizations", {}).get(LANGUAGE)
    if french is None:
        return None
    if "stringUnit" in french:
        units = [french["stringUnit"]]
    else:
        units = [form["stringUnit"] for form in french.get("variations", {}).get("plural", {}).values()]
    if not units or any(unit.get("state") != "translated" for unit in units):
        return None
    return [unit["value"] for unit in units]


def check_catalog(path):
    catalog = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    problems = []
    for key, entry in sorted(catalog["strings"].items()):
        if entry.get("shouldTranslate") is False:
            continue
        texts = translations(entry)
        if texts is None:
            problems.append(f"{path}: no French translation for {key!r}")
            continue
        # The key is the English text, except in InfoPlist.xcstrings where it names a key.
        expected = specifiers(key)
        for text in texts:
            if specifiers(text) != expected:
                problems.append(f"{path}: {key!r} -> {text!r}: not the same format specifiers")
    return catalog, problems


def code_keys(built):
    """The texts of the app's code, by source file, from the app target's .stringsdata files."""
    files = [
        path for path in pathlib.Path(built).rglob("*.stringsdata")
        if "/iosApp.build/Objects-normal/" in path.as_posix()
    ]
    if not files:
        sys.exit(f"No .stringsdata in {built}: is the app built with SWIFT_EMIT_LOC_STRINGS = YES?")
    keys = {}
    for path in files:
        data = json.loads(path.read_text(encoding="utf-8"))
        tables = data.get("tables")
        if not isinstance(tables, dict):
            sys.exit(f"Unexpected .stringsdata layout in {path}:\n{json.dumps(data)[:1000]}")
        for entry in tables.get("Localizable", []):
            if entry.get("key"):
                keys.setdefault(entry["key"], set()).add(pathlib.Path(data.get("source", path.name)).name)
    return keys


def main(arguments):
    built = None
    if "--built" in arguments:
        index = arguments.index("--built")
        built = arguments[index + 1]
        arguments = arguments[:index] + arguments[index + 2:]
    if not arguments:
        sys.exit(__doc__)
    problems = []
    catalogs = {}
    for path in arguments:
        catalogs[pathlib.Path(path).name], found = check_catalog(path)
        problems += found
    if built is not None:
        listed = catalogs["Localizable.xcstrings"]["strings"]
        keys = code_keys(built)
        print(f"{len(keys)} texts in the app's code")
        for key, sources in sorted(keys.items()):
            if key not in listed:
                problems.append(f"Localizable.xcstrings: {key!r} ({', '.join(sorted(sources))}) is missing")
    for problem in problems:
        print(problem)
    if problems:
        sys.exit(f"{len(problems)} problem(s) with the iOS texts: see above.")
    print("The iOS texts are all in French too.")


if __name__ == "__main__":
    main(sys.argv[1:])
