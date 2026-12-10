#!/usr/bin/env bash
# Adds a test gallery to a booted iOS simulator (issue #77). Runs on macOS, with Xcode.
#
#   scripts/seed-ios-simulator.sh [gallery-dir] [device]
#
# gallery-dir holds the images and an expected.json manifest: testdata/photos/ by default.
# device is a simulator UDID or "booted" (the default).
#
# Limits of `simctl addmedia`: the Photos library takes the date from the EXIF tags (photos
# without EXIF get the date of the import) and it cannot create albums, so the albums of the
# manifest are not rebuilt. Screenshots are recognised by iOS only when they come from the
# device itself: the PNG screenshots of the corpus appear as ordinary photos.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
gallery=${1:-"$root/testdata/photos"}
device=${2:-booted}
manifest="$gallery/expected.json"
[ -f "$manifest" ] || { echo "No manifest at $manifest" >&2; exit 1; }
command -v xcrun > /dev/null || { echo "xcrun is missing: this script runs on macOS with Xcode" >&2; exit 1; }

files=()
while IFS= read -r file; do
  files+=("$gallery/$file")
done < <(python3 -I -c 'import json, sys; [print(p["file"]) for p in json.load(open(sys.argv[1], encoding="utf-8"))["photos"]]' "$manifest")

# addmedia takes many files at once; send them in batches to keep the command line short.
batch=200
for ((i = 0; i < ${#files[@]}; i += batch)); do
  xcrun simctl addmedia "$device" "${files[@]:i:batch}"
done
echo "${#files[@]} photos added to the simulator ($device)."
