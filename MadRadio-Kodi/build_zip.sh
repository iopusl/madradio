#!/usr/bin/env bash
# Build the Kodi add-on zip: build/plugin.audio.madradio-<version>.zip
# The version comes from addon.xml. Shared code is copied from ../MadRadio-Linux, so
# stations and title rules are only ever edited there.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
LINUX="$HERE/../MadRadio-Linux"
ID=plugin.audio.madradio
VERSION="$(python3 -c 'import sys, xml.etree.ElementTree as e; print(e.parse(sys.argv[1]).getroot().get("version"))' "$HERE/$ID/addon.xml")"
STAGE="$HERE/build/stage"
ZIP="$HERE/build/$ID-$VERSION.zip"

rm -rf "$STAGE" "$ZIP"
mkdir -p "$STAGE"
cp -r "$HERE/$ID" "$STAGE/"
SHARED="$STAGE/$ID/resources/lib/madradio"
mkdir -p "$SHARED"
for m in __init__ stations titles resolver art lyrics support; do
    cp "$LINUX/madradio/$m.py" "$SHARED/"
done
cp "$LINUX/data/icons/512x512/apps/madradio.png" "$STAGE/$ID/resources/icon.png"
cp "$HERE/../LICENSE" "$STAGE/$ID/LICENSE.txt"
find "$STAGE" -name __pycache__ -prune -exec rm -rf {} +
(cd "$STAGE" && python3 -m zipfile -c "$ZIP" "$ID")
echo "$ZIP"
