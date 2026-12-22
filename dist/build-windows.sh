#!/usr/bin/env bash
# Produit depuis Linux les livrables Windows de « iLO Renard » :
#   <sortie>/iLO-Renard-Setup-<version>.exe              installateur NSIS (par utilisateur, sans droits administrateur)
#   <sortie>/iLO-Renard-<version>-windows-portable.zip   dossier « iLO Renard/ » : exe natif + app/ + runtime/ Java
#   <sortie>/SHA256SUMS
#
# Usage : dist/build-windows.sh [chemin-du-JAR] [dossier-de-sortie]
#   JAR      par défaut : desktop/build/libs/iLO-Renard-Desktop-*.jar (le plus récent). Le nom doit être
#            iLO-Renard-Desktop-<version>.jar : la version en est déduite.
#   sortie   par défaut : /tmp/ilo-windows-out
#
# Variables d'environnement facultatives :
#   JAVA_HOME             JDK 17 Linux fournissant jlink/jdeps (défaut : /usr/lib/jvm/java-17-openjdk-amd64)
#   ILO_WIN_CACHE         cache des téléchargements (défaut : /tmp/ilo-win-cache)
#   ILO_WIN_SKIP_WINE=1   ne pas lancer le test d'exécution sous Wine
#   ILO_SIGN_PFX          certificat de signature de code (.pfx) : signe l'exe natif et l'installateur (osslsigncode)
#   ILO_SIGN_PASSWORD_FILE fichier contenant le mot de passe du .pfx (jamais en clair dans l'environnement)
#   ILO_SIGN_TIMESTAMP_URL serveur d'horodatage RFC 3161 (défaut : http://timestamp.digicert.com ; vide = aucun)
#
# Outils : makensis, x86_64-w64-mingw32-gcc/-windres, zip, unzip, curl, jq, sha256sum (apt : nsis,
# gcc-mingw-w64-x86-64, binutils-mingw-w64-x86-64, zip, unzip, curl, jq) ; wine facultatif pour le test.
# Le JDK Windows (Eclipse Temurin 17 x64) est téléchargé depuis l'API Adoptium et sa somme SHA-256 vérifiée.
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(dirname "$HERE")
SRC="$HERE/windows-build"
ICON="$HERE/icons/ilo-renard.ico"
JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}
CACHE=${ILO_WIN_CACHE:-/tmp/ilo-win-cache}
APP_NAME="iLO Renard"

log() { printf '\n== %s\n' "$*"; }
die() { printf 'ERREUR : %s\n' "$*" >&2; exit 1; }

# ---------- signature de code (facultative) ----------
SIGNED=0
if [ -n "${ILO_SIGN_PFX:-}" ]; then
    command -v osslsigncode >/dev/null || die "osslsigncode requis pour signer (apt : osslsigncode)"
    [ -f "$ILO_SIGN_PFX" ] || die "certificat introuvable : $ILO_SIGN_PFX"
    [ -n "${ILO_SIGN_PASSWORD_FILE:-}" ] && [ -f "$ILO_SIGN_PASSWORD_FILE" ] \
        || die "ILO_SIGN_PASSWORD_FILE doit désigner le fichier du mot de passe du certificat"
    SIGNED=1
fi
sign_file() {
    [ "$SIGNED" = 1 ] || return 0
    local f=$1 ts=${ILO_SIGN_TIMESTAMP_URL-http://timestamp.digicert.com} args=()
    [ -n "$ts" ] && args+=(-ts "$ts")
    osslsigncode sign -pkcs12 "$ILO_SIGN_PFX" -readpass "$ILO_SIGN_PASSWORD_FILE" -h sha256 \
        -n "iLO Renard" "${args[@]}" -in "$f" -out "$f.signed" >/dev/null \
        || die "échec de la signature de $f"
    mv "$f.signed" "$f"
    # Vérifie que le condensé signé correspond au fichier ; la confiance dans la chaîne de certificats dépend
    # du magasin de l'utilisateur (un certificat auto-signé n'est pas reconnu).
    local out cur calc
    out=$(osslsigncode verify -in "$f" 2>&1 || true)
    cur=$(printf '%s\n' "$out" | awk -F': ' '/Current message digest/ {gsub(/ /,"",$2); print $2; exit}')
    calc=$(printf '%s\n' "$out" | awk -F': ' '/Calculated message digest/ {gsub(/ /,"",$2); print $2; exit}')
    [ -n "$cur" ] && [ "$cur" = "$calc" ] || die "signature invalide ou absente : $f"
    echo "signé : $(basename "$f")"
}

# ---------- entrées ----------
JAR=${1:-}
OUT=${2:-/tmp/ilo-windows-out}
if [ -z "$JAR" ]; then
    JAR=$(ls -t "$ROOT"/desktop/build/libs/iLO-Renard-Desktop-*.jar 2>/dev/null | head -n1 || true)
    [ -n "$JAR" ] || die "aucun JAR dans desktop/build/libs : lancer './gradlew :desktop:desktopJar' ou passer le chemin en argument"
fi
[ -f "$JAR" ] || die "JAR introuvable : $JAR"
JAR=$(realpath "$JAR")
base=$(basename "$JAR")
[[ "$base" =~ ^iLO-Renard-Desktop-([0-9]+\.[0-9]+\.[0-9]+)\.jar$ ]] || die "nom de JAR inattendu : $base (attendu iLO-Renard-Desktop-X.Y.Z.jar)"
VERSION=${BASH_REMATCH[1]}
VERSION_COMMA=${VERSION//./,},0
mkdir -p "$OUT" "$CACHE"
OUT=$(realpath "$OUT")

for t in makensis x86_64-w64-mingw32-gcc x86_64-w64-mingw32-windres zip unzip curl jq sha256sum; do
    command -v "$t" >/dev/null || die "outil manquant : $t"
done
for t in jlink jdeps java; do
    [ -x "$JAVA_HOME/bin/$t" ] || die "$JAVA_HOME/bin/$t introuvable (JDK 17 requis)"
done
"$JAVA_HOME/bin/java" -version 2>&1 | head -n1 | grep -q '"17\.' || die "JAVA_HOME doit être un JDK 17"
[ -f "$ICON" ] || die "icône introuvable : $ICON"

log "Version $VERSION, JAR $JAR"
[ "$("$JAVA_HOME/bin/java" -jar "$JAR" --version)" = "iLO Renard $VERSION" ] \
    || die "le JAR n'annonce pas la version $VERSION (--version)"

WORK="$OUT/work"
rm -rf "$WORK"
STAGE="$WORK/stage/$APP_NAME"
mkdir -p "$STAGE/app"

# ---------- JDK Windows (jmods) ----------
log "JDK 17 Windows x64 (Temurin)"
META=$(curl -fsSL --retry 3 \
    "https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse")
ZIP_NAME=$(jq -r '.[0].binary.package.name' <<<"$META")
ZIP_URL=$(jq -r '.[0].binary.package.link' <<<"$META")
ZIP_SHA=$(jq -r '.[0].binary.package.checksum' <<<"$META")
RELEASE=$(jq -r '.[0].release_name' <<<"$META")
[[ "$ZIP_SHA" =~ ^[0-9a-f]{64}$ ]] || die "somme SHA-256 Adoptium illisible"
ZIP="$CACHE/$ZIP_NAME"
if [ ! -f "$ZIP" ] || [ "$(sha256sum "$ZIP" | cut -d' ' -f1)" != "$ZIP_SHA" ]; then
    curl -fsSL --retry 3 -o "$ZIP.part" "$ZIP_URL"
    mv "$ZIP.part" "$ZIP"
fi
[ "$(sha256sum "$ZIP" | cut -d' ' -f1)" = "$ZIP_SHA" ] || die "SHA-256 du JDK Windows incorrecte ($ZIP)"
echo "$RELEASE  $ZIP_NAME  sha256=$ZIP_SHA (vérifiée)"
WINJDK="$CACHE/jdk-windows-$RELEASE"
if [ ! -d "$WINJDK/jmods" ]; then
    rm -rf "$WINJDK.tmp"
    mkdir -p "$WINJDK.tmp"
    unzip -q "$ZIP" 'jdk-*/jmods/*' 'jdk-*/release' -d "$WINJDK.tmp"
    mv "$WINJDK.tmp"/jdk-* "$WINJDK"
    rmdir "$WINJDK.tmp"
fi
[ -f "$WINJDK/jmods/java.base.jmod" ] || die "jmods Windows introuvables dans $WINJDK"

# ---------- modules nécessaires ----------
log "Modules Java (jdeps)"
# jdeps ne sait pas lire un JAR fusionné contenant des module-info.class multi-release : on analyse une copie dépouillée.
mkdir -p "$WORK/classes"
unzip -q "$JAR" -d "$WORK/classes"
find "$WORK/classes" -name module-info.class -delete
DEPS=$("$JAVA_HOME/bin/jdeps" --multi-release 17 --print-module-deps --ignore-missing-deps "$WORK/classes")
EXTRA="java.desktop,java.logging,java.naming,java.xml,java.prefs,java.management,java.net.http,jdk.crypto.ec,jdk.unsupported,jdk.localedata,jdk.accessibility"
MODULES=$(printf '%s,%s' "$DEPS" "$EXTRA" | tr ',' '\n' | sort -u | paste -sd, -)
echo "$MODULES"

# ---------- runtime Windows minimal ----------
log "jlink -> runtime Windows"
"$JAVA_HOME/bin/jlink" \
    --module-path "$WINJDK/jmods" \
    --add-modules "$MODULES" \
    --include-locales=en,fr \
    --compress=2 --no-header-files --no-man-pages --strip-debug \
    --output "$STAGE/runtime"
[ -f "$STAGE/runtime/bin/javaw.exe" ] && [ -f "$STAGE/runtime/bin/java.exe" ] || die "runtime sans java.exe/javaw.exe"
[ "$(head -c2 "$STAGE/runtime/bin/javaw.exe")" = MZ ] && [ -f "$STAGE/runtime/bin/awt.dll" ] \
    || die "le runtime n'est pas un runtime Windows (javaw.exe n'est pas un exécutable PE ou awt.dll manque)"

# ---------- lanceur natif ----------
log "Lanceur natif (mingw-w64)"
L="$WORK/launcher"
mkdir -p "$L"
cp "$SRC/launcher.c" "$SRC/launcher.manifest" "$L/"
cp "$ICON" "$L/ilo-renard.ico"
sed -e "s|@ICON@|ilo-renard.ico|" -e "s|@VERSION_COMMA@|$VERSION_COMMA|" -e "s|@VERSION@|$VERSION|" \
    "$SRC/launcher.rc.in" > "$L/launcher.rc"
(cd "$L" && x86_64-w64-mingw32-windres --codepage=65001 launcher.rc -O coff -o launcher.res.o)
x86_64-w64-mingw32-gcc -Os -Wall -Wextra -municode -mwindows -static -static-libgcc -s \
    -o "$STAGE/$APP_NAME.exe" "$L/launcher.c" "$L/launcher.res.o" -lshell32 -luser32
sign_file "$STAGE/$APP_NAME.exe"

# ---------- application ----------
log "Assemblage du dossier portable"
cp "$JAR" "$STAGE/app/iLO-Renard-Desktop-$VERSION.jar"
# LISEZMOI : UTF-8 avec BOM et fins de ligne Windows (Bloc-notes)
{ printf '\xef\xbb\xbf'; sed 's/\r$//; s/$/\r/' "$HERE/windows/LISEZMOI.txt"; } > "$STAGE/LISEZMOI.txt"

PORTABLE_ZIP="$OUT/iLO-Renard-$VERSION-windows-portable.zip"
SETUP_EXE="$OUT/iLO-Renard-Setup-$VERSION.exe"
rm -f "$PORTABLE_ZIP" "$SETUP_EXE"
# horodatage uniforme pour un ZIP stable d'une exécution à l'autre
find "$WORK/stage" -exec touch -h -d "@${SOURCE_DATE_EPOCH:-$(stat -c %Y "$JAR")}" {} +
(cd "$WORK/stage" && find "$APP_NAME" -type f -o -type d | LC_ALL=C sort | zip -X -9 -q "$PORTABLE_ZIP" -@)

# ---------- installateur NSIS ----------
log "Installateur NSIS"
EST_KB=$(du -sk "$STAGE" | cut -f1)
makensis -V2 -WX \
    "-DVERSION=$VERSION" "-DSTAGE_DIR=$STAGE" "-DICON=$ICON" "-DOUTFILE=$SETUP_EXE" "-DEST_KB=$EST_KB" \
    "$SRC/installer.nsi"
sign_file "$SETUP_EXE"

# ---------- vérifications ----------
log "Vérifications"
if command -v file >/dev/null; then
    file "$STAGE/$APP_NAME.exe" "$SETUP_EXE"
fi
ls -l "$STAGE/$APP_NAME.exe" "$PORTABLE_ZIP" "$SETUP_EXE"
(cd "$OUT" && sha256sum "$(basename "$SETUP_EXE")" "$(basename "$PORTABLE_ZIP")" | tee SHA256SUMS)

if [ "${ILO_WIN_SKIP_WINE:-0}" != 1 ] && command -v wine >/dev/null; then
    log "Test d'exécution sous Wine (l'exe du dossier portable : --version)"
    export WINEPREFIX="$WORK/wineprefix" WINEARCH=win64 WINEDEBUG=-all WINEDLLOVERRIDES="mscoree,mshtml="
    got=$(cd "$STAGE" && timeout 300 wine "$APP_NAME.exe" --version 2>&1 | tr -d '\r' | tail -n1)
    echo "wine --version -> $got"
    [ "$got" = "iLO Renard $VERSION" ] || die "sortie inattendue sous Wine"
    wineserver -k 2>/dev/null || true
else
    echo "(test Wine ignoré : wine absent ou ILO_WIN_SKIP_WINE=1)"
fi

printf '\nTerminé :\n  %s\n  %s\n' "$SETUP_EXE" "$PORTABLE_ZIP"
if [ "$SIGNED" = 1 ]; then echo "Signés avec $ILO_SIGN_PFX. SmartScreen n'avertit plus qu'avec un certificat reconnu et une réputation établie. Non testés sur un vrai Windows."; else echo "Non signés (pas de certificat de signature de code) : SmartScreen avertira. Non testés sur un vrai Windows."; fi
