#!/usr/bin/env bash
# Pushes a test gallery into a running Android emulator (issue #77).
#
#   scripts/seed-android-gallery.sh [gallery-dir]
#
# gallery-dir holds the images and an expected.json manifest: testdata/photos/ by default,
# or a big gallery drawn by scripts/generate-large-gallery.py. Each image goes to the folder
# of its album (Camera -> DCIM/Camera, Screenshots -> Pictures/Screenshots, any other album
# -> Pictures/<album>), gets its takenAt date as modification date, then MediaStore rescans
# the storage so the gallery app and RandomPic see the photos.
#
# Needs adb and python3. With several devices, set ANDROID_SERIAL. Pushing the same gallery
# again replaces the files. To empty the folders first: CLEAN=1 scripts/seed-android-gallery.sh
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
gallery=${1:-"$root/testdata/photos"}
manifest="$gallery/expected.json"
[ -f "$manifest" ] || { echo "No manifest at $manifest" >&2; exit 1; }
command -v adb > /dev/null || { echo "adb is not on the PATH" >&2; exit 1; }
adb get-state > /dev/null

# One line per photo: file, device folder, modification date (UTC, touch -t format).
entries=$(python3 -I - "$manifest" <<'PY'
import datetime, json, sys
for photo in json.load(open(sys.argv[1], encoding="utf-8"))["photos"]:
    album = photo["album"]
    folder = {"Camera": "DCIM/Camera", "Screenshots": "Pictures/Screenshots"}.get(album, "Pictures/" + album)
    when = datetime.datetime.strptime(photo["takenAt"], "%Y-%m-%dT%H:%M:%SZ")
    print("\t".join([photo["file"], "/sdcard/" + folder, when.strftime("%Y%m%d%H%M.%S")]))
PY
)

folders=$(printf '%s\n' "$entries" | cut -f2 | sort -u)
if [ "${CLEAN:-0}" = "1" ]; then
  while IFS= read -r folder; do
    adb shell "rm -rf '$folder'"
  done <<< "$folders"
fi
while IFS= read -r folder; do
  adb shell "mkdir -p '$folder'"
done <<< "$folders"

count=0
while IFS=$'\t' read -r file folder stamp; do
  adb push -q "$gallery/$file" "$folder/$file" > /dev/null
  adb shell "TZ=UTC touch -m -t $stamp '$folder/$file'"
  count=$((count + 1))
  if [ $((count % 100)) -eq 0 ]; then echo "$count photos pushed"; fi
done <<< "$entries"
echo "$count photos pushed"

# Rescan the shared storage (Android 11 and later). Older images: scan each folder.
if ! adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null 2>&1; then
  while IFS= read -r folder; do
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$folder" > /dev/null
  done <<< "$folders"
fi
echo "MediaStore rescan requested. Check with: adb shell content query --uri content://media/external/images/media --projection _display_name:bucket_display_name:datetaken"
