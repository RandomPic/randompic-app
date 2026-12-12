#!/usr/bin/env bash
# iOS checks of RandomPic, the same on the macOS CI (.github/workflows/ci-ios.yml) and on a Mac:
#   - the tests of shared/ on the iOS simulator (Apple Silicon), protocol vectors included;
#   - the Shared framework for iPhones, which the app links;
#   - the build of iosApp/ and its XCTests on an iPhone simulator (issue #42).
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

# The first available iPhone simulator of the installed Xcode, by its id: names change with
# each Xcode release.
simulator=$(xcrun simctl list devices available | grep 'iPhone' \
  | grep -m1 -oE '[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}' || true)
if [ -z "$simulator" ]; then
  echo "No iPhone simulator is installed: add one in Xcode > Settings > Components." >&2
  exit 1
fi
echo "iPhone simulator: $simulator"

# Unsigned: a simulator build needs no signature. The app's build phase compiles the Shared
# framework with Gradle (embedAndSignAppleFrameworkForXcode). The Swift packages come at the
# commits pinned in Package.resolved, never at a newer one (issue #43: Google's Nearby SDK has no
# release, and one of its dependencies lives on a personal account).
xcodebuild test \
  -project iosApp/iosApp.xcodeproj \
  -onlyUsePackageVersionsFromResolvedFile \
  -scheme iosApp \
  -destination "id=$simulator" \
  -derivedDataPath iosApp/build \
  CODE_SIGNING_ALLOWED=NO
