#!/usr/bin/env python3
"""Checks the data of the licenses screen that the iOS app ships (issue #142).

Usage: scripts/check-ios-licenses.py <licenses directory of the built app>

The Gradle task `:shared:writeIosLicenses` writes this data, and the app's build phase copies it
into the app. This script checks the copy: the same files as the task wrote, every Swift package
of Package.resolved and the Kotlin libraries listed, a text for each license, and a text for each
notice. It reads the repository from the current directory.
"""
import json
import pathlib
import sys

PACKAGE_RESOLVED = pathlib.Path("iosApp/iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved")
WRITTEN = pathlib.Path("shared/build/licenses/ios")


def problems_of(app_licenses: pathlib.Path) -> list[str]:
    if not app_licenses.is_dir():
        return [f"{app_licenses} is missing: the app has no licenses data"]
    problems = []
    written = {f.name: f.read_bytes() for f in WRITTEN.iterdir()} if WRITTEN.is_dir() else {}
    shipped = {f.name: f.read_bytes() for f in app_licenses.iterdir()}
    differing = sorted(set(written) ^ set(shipped) | {n for n in written.keys() & shipped.keys() if written[n] != shipped[n]})
    if differing:
        problems.append(f"the app's files differ from those that Gradle wrote in {WRITTEN}: {differing}")

    libraries = json.loads(shipped.get("libraries.json", b"{}"))
    ids = {library["uniqueId"] for library in libraries.get("libraries", [])}
    pins = {pin["identity"] for pin in json.loads(PACKAGE_RESOLVED.read_text())["pins"]}
    problems += [f"the Swift package {pin} is not listed" for pin in sorted(pins - ids)]
    if "org.jetbrains.kotlin:kotlin-stdlib" not in ids:
        problems.append("the Kotlin standard library is not listed")
    for library in libraries.get("libraries", []):
        if not library.get("licenses"):
            problems.append(f"{library['uniqueId']} has no license")
        for license_id in library.get("licenses", []):
            if not shipped.get(f"{license_id}.txt", b"").strip():
                problems.append(f"{library['uniqueId']}: the license {license_id} has no text")

    notices = json.loads(shipped.get("notices.json", b"{}"))
    texts = notices.get("texts", [])
    for notice in notices.get("notices", []):
        index = notice.get("text")
        if not isinstance(index, int) or not 0 <= index < len(texts) or not texts[index].strip():
            problems.append(f"the notice {notice.get('name')} has no text")
        problems += [
            f"the notice {notice.get('name')} names {library}, which is not listed"
            for library in notice.get("libraries", []) if library not in ids
        ]
    return problems


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    problems = problems_of(pathlib.Path(sys.argv[1]))
    for problem in problems:
        print(f"iOS licenses: {problem}", file=sys.stderr)
    if not problems:
        print("iOS licenses: every library and notice has its text.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
