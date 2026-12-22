; Installateur Windows de « iLO Renard » (NSIS 3, Unicode, interface française).
; Installation par utilisateur : aucun droit administrateur requis.
; Compilation : voir dist/build-windows.sh (makensis -DVERSION=... -DSTAGE_DIR=... -DICON=... -DOUTFILE=... -DEST_KB=...).
Unicode true
SetCompressor /SOLID lzma

!ifndef VERSION
  !error "VERSION non défini (-DVERSION=1.2.0)"
!endif
!ifndef STAGE_DIR
  !error "STAGE_DIR non défini"
!endif
!ifndef ICON
  !error "ICON non défini"
!endif
!ifndef OUTFILE
  !error "OUTFILE non défini"
!endif
!ifndef EST_KB
  !define EST_KB 0
!endif

!define APPNAME "iLO Renard"
!define EXENAME "iLO Renard.exe"
!define UNINST_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\iLO Renard"
!define APP_KEY "Software\iLO Renard"

!include "MUI2.nsh"

Name "${APPNAME}"
OutFile "${OUTFILE}"
InstallDir "$LOCALAPPDATA\Programs\iLO Renard"
InstallDirRegKey HKCU "${APP_KEY}" "InstallDir"
RequestExecutionLevel user
BrandingText "${APPNAME} ${VERSION}"

VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=1036 "ProductName" "${APPNAME}"
VIAddVersionKey /LANG=1036 "FileDescription" "Installateur de ${APPNAME}"
VIAddVersionKey /LANG=1036 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=1036 "ProductVersion" "${VERSION}"
VIAddVersionKey /LANG=1036 "CompanyName" "Renard"
VIAddVersionKey /LANG=1036 "LegalCopyright" "Renard"

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\${EXENAME}"
!define MUI_FINISHPAGE_RUN_TEXT "Lancer ${APPNAME}"
!define MUI_FINISHPAGE_SHOWREADME "$INSTDIR\LISEZMOI.txt"
!define MUI_FINISHPAGE_SHOWREADME_TEXT "Afficher le LISEZMOI"
!define MUI_FINISHPAGE_SHOWREADME_NOTCHECKED

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "French"

Section "Install"
  SetShellVarContext current
  SetOutPath "$INSTDIR"

  ; Mise à jour : si l'application est ouverte, ses fichiers (runtime\bin\javaw.exe, jar) sont verrouillés et
  ; l'ancienne version resterait en place. On le détecte en renommant le dossier runtime ; on attend la fermeture.
  IfFileExists "$INSTDIR\runtime\*.*" 0 not_running
  check_running:
    RMDir /r "$INSTDIR\runtime.old"
    ClearErrors
    Rename "$INSTDIR\runtime" "$INSTDIR\runtime.old"
    IfErrors 0 renamed
    MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "${APPNAME} est ouvert : fermez-le (toutes ses fenêtres), puis cliquez sur Réessayer pour terminer la mise à jour." /SD IDCANCEL IDRETRY check_running
    Abort "Mise à jour annulée : ${APPNAME} est ouvert."
  renamed:
    RMDir /r "$INSTDIR\runtime.old"
  not_running:

  ; Repartir d'une application propre (seulement nos dossiers).
  RMDir /r "$INSTDIR\runtime"
  RMDir /r "$INSTDIR\app"
  ClearErrors
  Rename "$INSTDIR\${EXENAME}" "$INSTDIR\${EXENAME}.old"
  Delete /REBOOTOK "$INSTDIR\${EXENAME}.old"

  File "${STAGE_DIR}\${EXENAME}"
  File "${STAGE_DIR}\LISEZMOI.txt"
  File "/oname=ilo-renard.ico" "${ICON}"

  SetOutPath "$INSTDIR\app"
  File /r "${STAGE_DIR}\app\*.*"

  SetOutPath "$INSTDIR\runtime"
  File /r "${STAGE_DIR}\runtime\*.*"

  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Désinstaller.exe"

  ; Raccourcis (menu Démarrer et bureau) avec l'icône de l'application.
  CreateShortcut "$SMPROGRAMS\${APPNAME}.lnk" "$INSTDIR\${EXENAME}" "" "$INSTDIR\ilo-renard.ico" 0
  CreateShortcut "$DESKTOP\${APPNAME}.lnk" "$INSTDIR\${EXENAME}" "" "$INSTDIR\ilo-renard.ico" 0

  ; Enregistrement dans « Applications installées » (HKCU : pas besoin d'être administrateur).
  WriteRegStr HKCU "${APP_KEY}" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "${UNINST_KEY}" "DisplayName" "${APPNAME}"
  WriteRegStr HKCU "${UNINST_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINST_KEY}" "Publisher" "Renard"
  WriteRegStr HKCU "${UNINST_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINST_KEY}" "DisplayIcon" "$INSTDIR\${EXENAME}"
  WriteRegStr HKCU "${UNINST_KEY}" "UninstallString" '"$INSTDIR\Désinstaller.exe"'
  WriteRegStr HKCU "${UNINST_KEY}" "QuietUninstallString" '"$INSTDIR\Désinstaller.exe" /S'
  WriteRegDWORD HKCU "${UNINST_KEY}" "EstimatedSize" ${EST_KB}
  WriteRegDWORD HKCU "${UNINST_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINST_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  SetShellVarContext current

  Delete "$SMPROGRAMS\${APPNAME}.lnk"
  Delete "$DESKTOP\${APPNAME}.lnk"

  ; Seulement ce que l'installateur a posé : jamais de suppression récursive de $INSTDIR lui-même.
  RMDir /r "$INSTDIR\runtime"
  RMDir /r "$INSTDIR\app"
  Delete "$INSTDIR\${EXENAME}"
  Delete "$INSTDIR\${EXENAME}.old"
  Delete "$INSTDIR\LISEZMOI.txt"
  Delete "$INSTDIR\ilo-renard.ico"
  Delete "$INSTDIR\Désinstaller.exe"
  RMDir "$INSTDIR"

  DeleteRegKey HKCU "${UNINST_KEY}"
  DeleteRegKey HKCU "${APP_KEY}"

  ; Les profils de serveurs sont conservés, sauf si l'utilisateur le demande (jamais en mode silencieux).
  IfFileExists "$APPDATA\iLO Renard\*.*" 0 done
  MessageBox MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2 "Supprimer aussi vos profils de serveurs enregistrés ($APPDATA\iLO Renard) ?" /SD IDNO IDNO done
  RMDir /r "$APPDATA\iLO Renard"
  done:
SectionEnd
