#!/usr/bin/env bash
# Construit le Flatpak local et le fichier iLO-Renard-<version>.flatpak.
# Usage : dist/flatpak/build.sh <chemin du JAR iLO-Renard-Desktop-<version>.jar> [dossier de sortie]
set -euo pipefail
JAR=${1:?chemin du JAR}
OUT=${2:-/tmp/ilo-flatpak-out}
VERSION=$(basename "$JAR" .jar); VERSION=${VERSION#iLO-Renard-Desktop-}
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
cp "$HERE"/eu.lerenard.ILORenard.* "$HERE"/ilo-renard.sh "$WORK/"
cp "$JAR" "$WORK/iLO-Renard-Desktop.jar"
mkdir -p "$OUT"
cd "$WORK"
flatpak-builder --user --force-clean --repo="$OUT/repo" "$OUT/build" eu.lerenard.ILORenard.yml
flatpak build-bundle "$OUT/repo" "$OUT/iLO-Renard-$VERSION.flatpak" eu.lerenard.ILORenard
echo "Terminé : $OUT/iLO-Renard-$VERSION.flatpak"
