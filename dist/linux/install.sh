#!/bin/sh
# Installation utilisateur d'iLO Renard (sans sudo).
set -e
SRC=$(dirname "$(readlink -f "$0")")
DEST="${XDG_DATA_HOME:-$HOME/.local/share}"
INSTALL_DIR="$DEST/ilo-renard"
APPS="$DEST/applications"
mkdir -p "$INSTALL_DIR" "$APPS"
cp "$SRC"/iLO-Renard-Desktop-*.jar "$SRC/ilo-renard" "$SRC/ilo-renard.png" "$INSTALL_DIR/"
chmod 755 "$INSTALL_DIR/ilo-renard"
sed "s|@INSTALL_DIR@|$INSTALL_DIR|g" "$SRC/ilo-renard.desktop" > "$APPS/ilo-renard.desktop"
chmod 644 "$APPS/ilo-renard.desktop"
if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$APPS" >/dev/null 2>&1 || true
fi
echo "iLO Renard installé dans $INSTALL_DIR"
echo "Entrée de menu : $APPS/ilo-renard.desktop (Java 17 ou plus récent requis)."
