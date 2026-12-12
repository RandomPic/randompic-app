#!/usr/bin/env python3
"""Checks, without a device, that the minified build's test APK can call what it needs (issue #82).

    ./gradlew :androidApp:assembleMinified
    ./gradlew -PandroidTestBuildType=minified :androidApp:assembleMinifiedAndroidTest
    scripts/check-minified-test-references.py

The test APK does not carry the libraries the app already ships (androidx.tracing, Kotlin's
standard library): it calls the app's copy, where R8 removed whatever the app does not use. A
call to a removed method crashes the instrumentation ("Process crashed") with no stack trace in
the CI log. This script lists, from the two APKs' bytecode (dexdump), the calls made by the test
runner and by the given test classes that resolve neither in the test APK nor in the app. Keep
them in androidApp/proguard-minified-tests.pro.

Exits 1 when a call is missing. Framework classes (android.*, java.*) are assumed present.
"""
import argparse
import glob
import os
import re
import subprocess
import sys
import tempfile
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP_APK = "androidApp/build/outputs/apk/minified/androidApp-minified.apk"
TEST_APK = "androidApp/build/outputs/apk/androidTest/minified/androidApp-minified-androidTest.apk"
DEFAULT_TESTS = ["com.randompic.android.transport.ProtocolVectorsOnDeviceTest"]

# What AndroidJUnitRunner loads to run a test class.
RUNNER = r"Landroidx/test/(runner|internal/runner|platform|monitor|ext/junit|annotation)/|Lorg/junit/|Ljunit/framework/"
# JUnit 3 support calls android.test.*, a platform library; ExposedInstrumentationApi is a stub of
# hidden framework methods. Neither is in the APKs, both exist on the device.
IGNORED_CONTEXTS = re.compile(r"Landroidx/test/internal/runner/junit3/")
IGNORED_TARGETS = re.compile(r"Landroid/test/|Landroidx/test/internal/runner/hidden/ExposedInstrumentationApi;")
# Library classes the APKs must provide themselves; anything else outside them is the platform's.
PACKAGED = re.compile(r"L(androidx|kotlin|kotlinx|com|org/junit|junit)/")

CLASS = re.compile(r"\s*Class descriptor\s*:\s*'(L[^']+;)'")
SUPER = re.compile(r"\s*Superclass\s*:\s*'(L[^']+;)'")
INTERFACE = re.compile(r"\s*#\d+\s*:\s*'(L[^']+;)'")
NAME = re.compile(r"\s*name\s*:\s*'([^']*)'")
TYPE = re.compile(r"\s*type\s*:\s*'([^']*)'")
INVOKE = re.compile(r"invoke-([\w-]+?)(?:/range)? \{[^}]*\}, (L[^;]+;)\.([^:]+):(\S+) ")
FIELD = re.compile(r"[si](?:get|put)[\w-]* [^,]+(?:, [^,]+)?, (L[^;]+;)\.([^:]+):(\S+) ")


def parse(dump_lines):
    """Classes defined in a dexdump -d output, and the calls and field accesses each makes."""
    classes = {}  # descriptor -> {"supers": [...], "members": {(name, type)}}
    references = []  # (from class, to class, name, type, kind): kind is "field" or the invoke kind
    current = None
    pending_name = None
    in_interfaces = False
    for line in dump_lines:
        match = CLASS.match(line)
        if match:
            current = match.group(1)
            classes[current] = {"supers": [], "members": set()}
            in_interfaces = False
            continue
        if current is None:
            continue
        match = SUPER.match(line)
        if match:
            classes[current]["supers"].append(match.group(1))
            continue
        if line.strip().startswith("Interfaces"):
            in_interfaces = True
            continue
        if in_interfaces:
            match = INTERFACE.match(line)
            if match:
                classes[current]["supers"].append(match.group(1))
                continue
            in_interfaces = False
        match = NAME.match(line)
        if match:
            pending_name = match.group(1)
            continue
        match = TYPE.match(line)
        if match and pending_name is not None:
            classes[current]["members"].add((pending_name, match.group(1)))
            pending_name = None
            continue
        match = INVOKE.search(line)
        if match:
            references.append((current, match.group(2), match.group(3), match.group(4), match.group(1)))
            continue
        match = FIELD.search(line)
        if match:
            references.append((current, match.group(1), match.group(2), match.group(3), "field"))
    return classes, references


def resolves(tables, owner, name, signature, kind, depth=0):
    """Whether a member resolves in the APKs, or may come from a framework class.

    A static method resolves through superclasses too (a Kotlin facade such as StringsKt inherits
    from its file parts), but never from a framework superclass such as java.lang.Object: if R8
    removed it, the framework does not provide it (CI run 48876718439: StringsKt.endsWith$default).
    Constructors and private methods are not inherited at all.
    """
    is_field = kind == "field"
    for table in tables:
        if owner in table:
            entry = table[owner]
            if any(n == name and (is_field or t == signature) for n, t in entry["members"]):
                return True
            if depth >= 40 or kind == "direct":
                return False
            return any(resolves(tables, s, name, signature, kind, depth + 1) for s in entry["supers"])
    if depth > 0 and kind == "static":
        return False
    return not PACKAGED.match(owner)


def missing_references(app_dump, test_dump, test_classes):
    app, _ = parse(app_dump)
    test, references = parse(test_dump)
    contexts = re.compile(RUNNER + "".join("|L" + re.escape(c.replace(".", "/")) + r"[;$]" for c in test_classes))
    missing = set()
    for source, owner, name, signature, kind in references:
        if not contexts.match(source) or IGNORED_CONTEXTS.match(source) or IGNORED_TARGETS.match(owner):
            continue
        if not resolves([test, app], owner, name, signature, kind):
            missing.add(f"{owner}.{name}{'' if kind == 'field' else signature}  (from {source})")
    return sorted(missing)


def dexdump_binary():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        sys.exit("Set ANDROID_HOME to the Android SDK")
    candidates = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "dexdump")))
    if not candidates:
        sys.exit(f"No dexdump under {sdk}/build-tools")
    return candidates[-1]


def dump(apk, dexdump, workdir):
    lines = []
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.namelist():
            if re.fullmatch(r"classes\d*\.dex", entry):
                path = archive.extract(entry, os.path.join(workdir, os.path.basename(apk)))
                output = subprocess.run([dexdump, "-d", path], capture_output=True, text=True, errors="replace", check=True)
                lines.extend(output.stdout.splitlines())
    return lines


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--app", default=os.path.join(ROOT, APP_APK))
    parser.add_argument("--test", default=os.path.join(ROOT, TEST_APK))
    parser.add_argument("test_classes", nargs="*", default=DEFAULT_TESTS)
    args = parser.parse_args()
    dexdump = dexdump_binary()
    with tempfile.TemporaryDirectory() as workdir:
        missing = missing_references(dump(args.app, dexdump, workdir), dump(args.test, dexdump, workdir), args.test_classes)
    if missing:
        print("The test APK calls code that R8 removed from the minified app:")
        print("\n".join("  " + m for m in missing))
        print("Keep it in androidApp/proguard-minified-tests.pro.")
        return 1
    print(f"Every call of the test runner and of {', '.join(args.test_classes)} resolves in the minified build.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
