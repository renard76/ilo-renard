#!/bin/sh
# Désinstalle iLO Renard (les profils dans ~/.config/ilo-renard sont conservés).
set -e
DEST="${XDG_DATA_HOME:-$HOME/.local/share}"
rm -rf "$DEST/ilo-renard"
rm -f "$DEST/applications/ilo-renard.desktop"
if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$DEST/applications" >/dev/null 2>&1 || true
fi
echo "iLO Renard désinstallé. Vos profils restent dans ~/.config/ilo-renard (supprimez-le à la main si voulu)."
