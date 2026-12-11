#!/usr/bin/env bash
# iOS checks of RandomPic, the same on the macOS CI (.github/workflows/ci-ios.yml) and on a Mac:
#   - the tests of shared/ on the iOS simulator (Apple Silicon), protocol vectors included;
#   - the Shared framework for iPhones, which the app links;
#   - later, the build and XCTest of iosApp/ once it exists (issue #42).
#
# Needs macOS with Xcode and a JDK 21. Run from anywhere in the repository:
#   scripts/test-ios.sh
set -euo pipefail

if [ "$(uname -s)" != "Darwin" ]; then
  echo "The iOS checks need macOS and Xcode." >&2
  exit 1
fi
xcodebuild -version

cd "$(git rev-parse --show-toplevel)"
./gradlew :shared:iosSimulatorArm64Test :shared:linkDebugFrameworkIosArm64 --stacktrace

if [ -d iosApp ]; then
  echo "iosApp/ exists but its build is not wired yet (issue #42)." >&2
  exit 1
fi
