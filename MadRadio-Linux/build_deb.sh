#!/usr/bin/env bash
#
# Build the MadRadio .deb. Stages a Debian tree under build/ and runs dpkg-deb.
# Re-runnable: wipes the previous stage each time. Output: build/madradio_<ver>_all.deb
#
set -euo pipefail

PKG="madradio"
ARCH="all"
HERE="$(cd "$(dirname "$0")" && pwd)"

# Auto-increment the patch version on every build (override with: VERSION=1.2.0 ./build_deb.sh).
VERSION_FILE="$HERE/VERSION"
if [ -n "${VERSION:-}" ]; then
    echo "$VERSION" > "$VERSION_FILE"
else
    cur="$(cat "$VERSION_FILE" 2>/dev/null || echo '1.1.0')"
    IFS='.' read -r MAJ MIN PAT <<< "$cur"
    VERSION="${MAJ:-1}.${MIN:-1}.$(( ${PAT:-0} + 1 ))"
    echo "$VERSION" > "$VERSION_FILE"
fi
# Keep the package's __version__ in sync.
sed -i "s/^__version__ = .*/__version__ = \"$VERSION\"/" "$HERE/madradio/__init__.py"
echo ">> Version: $VERSION"

STAGE="$HERE/build/${PKG}_${VERSION}_${ARCH}"
DEB="$HERE/build/${PKG}_${VERSION}_${ARCH}.deb"

echo ">> Staging in $STAGE"
rm -rf "$STAGE"
mkdir -p "$STAGE/DEBIAN"
mkdir -p "$STAGE/usr/bin"
mkdir -p "$STAGE/usr/lib/python3/dist-packages/madradio"
mkdir -p "$STAGE/usr/share/applications"
mkdir -p "$STAGE/usr/share/icons/hicolor/scalable/apps"
mkdir -p "$STAGE/usr/share/doc/$PKG"
for s in 16 24 32 48 64 128 256 512; do
    mkdir -p "$STAGE/usr/share/icons/hicolor/${s}x${s}/apps"
done

# --- Python package (arch-independent, on the default sys.path) ---
cp "$HERE/madradio/"*.py "$STAGE/usr/lib/python3/dist-packages/madradio/"
cp "$HERE/madradio/"*.png "$STAGE/usr/lib/python3/dist-packages/madradio/" 2>/dev/null || true

# --- Launcher ---
cat > "$STAGE/usr/bin/madradio" <<'EOF'
#!/bin/sh
exec python3 -m madradio "$@"
EOF
chmod 0755 "$STAGE/usr/bin/madradio"

# --- Desktop entry + icons ---
cp "$HERE/data/madradio.desktop" "$STAGE/usr/share/applications/madradio.desktop"
cp "$HERE/data/madradio.svg" "$STAGE/usr/share/icons/hicolor/scalable/apps/madradio.svg"
for s in 16 24 32 48 64 128 256 512; do
    cp "$HERE/data/icons/${s}x${s}/apps/madradio.png" \
       "$STAGE/usr/share/icons/hicolor/${s}x${s}/apps/madradio.png"
done

# --- Docs ---
cp "$HERE/README.md" "$STAGE/usr/share/doc/$PKG/README.md" 2>/dev/null || true

# --- Control metadata ---
INSTALLED_KB="$(du -ks "$STAGE/usr" | cut -f1)"
cat > "$STAGE/DEBIAN/control" <<EOF
Package: $PKG
Version: $VERSION
Section: sound
Priority: optional
Architecture: $ARCH
Maintainer: iopusl <iopusl@users.noreply.github.com>
Installed-Size: $INSTALLED_KB
Depends: python3 (>= 3.8), python3-gi, python3-dbus, python3-pil, gir1.2-gtk-3.0, gir1.2-gstreamer-1.0, gir1.2-gst-plugins-base-1.0, gir1.2-gdkpixbuf-2.0, gir1.2-notify-0.7, gir1.2-ayatanaappindicator3-0.1, gstreamer1.0-plugins-base, gstreamer1.0-plugins-good, gstreamer1.0-plugins-bad, gstreamer1.0-libav, gstreamer1.0-pulseaudio
Description: MadRadio — desktop AAA/alternative radio player
 Streams WEQX 102.7 and a curated set of AAA/alternative stations with ICY
 now-playing metadata, album art (iTunes), lyrics (LRCLIB), and stream
 recording. A Linux/GTK port of the Android MadRadio app.
EOF

# Refresh the icon cache and desktop database after install/remove.
cat > "$STAGE/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
if [ -x "$(command -v gtk-update-icon-cache 2>/dev/null)" ]; then
    gtk-update-icon-cache -q -t -f /usr/share/icons/hicolor 2>/dev/null || true
fi
if [ -x "$(command -v update-desktop-database 2>/dev/null)" ]; then
    update-desktop-database -q /usr/share/applications 2>/dev/null || true
fi
exit 0
EOF
chmod 0755 "$STAGE/DEBIAN/postinst"
cp "$STAGE/DEBIAN/postinst" "$STAGE/DEBIAN/postrm"

# --- Permissions + build ---
find "$STAGE/usr" -type d -exec chmod 0755 {} +
find "$STAGE/usr/lib/python3/dist-packages/madradio" -type f -exec chmod 0644 {} +
chmod 0644 "$STAGE/usr/share/applications/madradio.desktop"
find "$STAGE/usr/share/icons" -type f -exec chmod 0644 {} +

echo ">> Building $DEB"
dpkg-deb --root-owner-group --build "$STAGE" "$DEB"
echo ">> Done:"
dpkg-deb --info "$DEB" | sed 's/^/   /'
echo
echo "Install with:  sudo apt install $DEB"
echo "       (or:    sudo dpkg -i $DEB && sudo apt -f install)"
