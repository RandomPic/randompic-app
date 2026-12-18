#!/usr/bin/env bash
# iOS checks of RandomPic, the same on the macOS CI (.github/workflows/ci-ios.yml) and on a Mac:
#   - the tests of shared/ on the iOS simulator (Apple Silicon), protocol vectors included;
#   - the Shared framework for iPhones, which the app links;
#   - the build of iosApp/ and its XCTests on an iPhone simulator (issue #42);
#   - the data of the licenses screen in the built app (issue #142);
#   - its UI tests (issue #86), on the same simulator with the test photos in its library;
#   - every text of the app in its string catalog, translated into French (issue #52);
#   - the app's icon (issue #54): its PNG, and its place in the built app;
#   - the App Store screenshots (issue #54), on an iPhone Pro Max simulator.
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
# The icon drawn from the Android launcher icon: its size, and no alpha channel (App Store).
node scripts/render-app-icon.mjs --check
./gradlew :shared:iosSimulatorArm64Test :shared:linkDebugFrameworkIosArm64 :shared:writeLanPeerClasspath --stacktrace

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
xcode_project=(
  -project iosApp/iosApp.xcodeproj
  -onlyUsePackageVersionsFromResolvedFile
  -scheme iosApp
  -derivedDataPath iosApp/build
  CODE_SIGNING_ALLOWED=NO
)
xcode=("${xcode_project[@]}" -destination "id=$simulator")
# Built first: the build takes minutes (the Nearby SDK is C++), longer than the peer waits.
xcodebuild build-for-testing "${xcode[@]}"

# The data of the licenses screen (issue #142), as the app's build phase copied it.
python3 scripts/check-ios-licenses.py iosApp/build/Build/Products/Debug-iphonesimulator/iosApp.app/licenses

# Every text of the app's code is in its string catalog, translated into French (issue #52). The
# build lists the code's texts (SWIFT_EMIT_LOC_STRINGS). Checked now, failed at the end.
strings_status=0
python3 scripts/check-ios-strings.py iosApp/iosApp/Localizable.xcstrings iosApp/iosApp/InfoPlist.xcstrings \
  --built iosApp/build || strings_status=$?

# The asset catalog compiled into the app, with AppIcon as the app's icon (issue #54).
icon_status=0
icon=$(plutil -extract CFBundleIcons.CFBundlePrimaryIcon.CFBundleIconName raw \
  iosApp/build/Build/Products/Debug-iphonesimulator/iosApp.app/Info.plist 2>/dev/null) || true
if [ "$icon" = "AppIcon" ]; then
  echo "App icon: AppIcon is the icon of the built app."
else
  echo "The built app has no AppIcon icon (found: '${icon:-none}'): see ASSETCATALOG_COMPILER_APPICON_NAME." >&2
  icon_status=1
fi

# The JVM peer of the cross-platform test (issue #44): an XCTest of this simulator joins it over
# TCP, with the same handshake and encryption as an Android phone. It runs with `java`, outside
# Gradle, and starts only now that the app is built.
peer_dir=$(mktemp -d)
peer_port=47123
java -cp "$(cat shared/build/lan-peer.classpath)" com.randompic.transport.tcp.LanPeerKt "$peer_port" "$peer_dir" \
  > "$peer_dir/peer.log" 2>&1 &
peer_pid=$!
for _ in $(seq 1 30); do
  grep -q "listening on port" "$peer_dir/peer.log" 2>/dev/null && break
  sleep 1
done

# TEST_RUNNER_ variables reach the tests without their prefix.
status=0
TEST_RUNNER_RANDOMPIC_LAN_PEER="127.0.0.1:$peer_port" TEST_RUNNER_RANDOMPIC_LAN_PEER_DIR="$peer_dir" \
  xcodebuild test-without-building "${xcode[@]}" -only-testing:iosAppTests || status=$?

# The peer checks its side too, and ends once the iPhone has left.
peer_status=0
for _ in $(seq 1 30); do
  kill -0 "$peer_pid" 2>/dev/null || break
  sleep 1
done
if kill -0 "$peer_pid" 2>/dev/null; then
  kill "$peer_pid"
  peer_status=1
  echo "The JVM peer did not finish." >&2
fi
wait "$peer_pid" || peer_status=$?
echo "--- JVM peer log ---"
cat "$peer_dir/peer.log"

# The UI tests launch the app on the simulator, whose library holds the test photos (issue #77).
# They ask for the photo access themselves, after resetting it.
xcrun simctl boot "$simulator" 2>/dev/null || true
xcrun simctl bootstatus "$simulator" -b > /dev/null
scripts/seed-ios-simulator.sh testdata/photos "$simulator"
ui_status=0
xcodebuild test-without-building "${xcode[@]}" -only-testing:iosAppUITests \
  -skip-testing:iosAppUITests/StoreScreenshotTests || ui_status=$?

# The App Store screenshots (issue #54), at the size the listing asks for: an iPhone with a 6.9-inch
# display (1320 x 2868 pixels), the newest Pro Max of the installed Xcode. Its status bar shows 9:41,
# Wi-Fi and a full battery, the same on every run.
store_status=0
store_simulator=$(xcrun simctl list devices available | grep -E 'iPhone [0-9]+ Pro Max' | tail -1 \
  | grep -oE '[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}' || true)
if [ -z "$store_simulator" ]; then
  echo "No iPhone Pro Max simulator is installed: the App Store screenshots need one." >&2
  store_status=1
else
  echo "App Store screenshots on: $store_simulator"
  xcrun simctl boot "$store_simulator" 2>/dev/null || true
  xcrun simctl bootstatus "$store_simulator" -b > /dev/null
  xcrun simctl status_bar "$store_simulator" override --time 9:41 --dataNetwork wifi --wifiMode active \
    --wifiBars 3 --cellularMode notSupported --batteryState charged --batteryLevel 100 \
    || echo "The status bar of the simulator could not be set: the screenshots will differ." >&2
  xcodebuild test-without-building "${xcode_project[@]}" -destination "id=$store_simulator" \
    -only-testing:iosAppUITests/StoreScreenshotTests || store_status=$?
fi

if [ "$status" -ne 0 ]; then exit "$status"; fi
if [ "$icon_status" -ne 0 ]; then exit "$icon_status"; fi
if [ "$peer_status" -ne 0 ]; then exit "$peer_status"; fi
if [ "$strings_status" -ne 0 ]; then exit "$strings_status"; fi
if [ "$ui_status" -ne 0 ]; then exit "$ui_status"; fi
exit "$store_status"
