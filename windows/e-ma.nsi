!include "MUI2.nsh"

!define APP_NAME "E-MA"
!define APP_VERSION "2.2.1"
!define APP_EXE "e-ma.exe"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\E-MA"

Name "${APP_NAME} ${APP_VERSION}"
OutFile "E-MA-Setup-${APP_VERSION}.exe"
InstallDir "$PROGRAMFILES64\E-MA"
InstallDirRegKey HKLM "${UNINSTALL_KEY}" "InstallLocation"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
Unicode true

!define MUI_ICON "..\assets\e-ma.ico"
!define MUI_UNICON "..\assets\e-ma.ico"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\${APP_EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "Launch ${APP_NAME}"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "English"

Section "E-MA (App + mpv + yt-dlp + ffmpeg)" SecMain
  SectionIn RO
  SetOutPath "$INSTDIR"

  Delete "$INSTDIR\ani-gui.exe"
  File "bundle\${APP_EXE}"
  File "..\assets\e-ma.ico"
  File "..\assets\e-ma-obsidian.ico"
  File "..\assets\e-ma-crimson.ico"
  File "..\assets\e-ma-cyan.ico"
  File "..\assets\e-ma-purple.ico"
  File "..\assets\e-ma-gold.ico"
  File "..\assets\e-ma-emerald.ico"

  SetOutPath "$INSTDIR\bin"
  File /r "bundle\bin\*.*"

  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"

  ; Start Menu Shortcuts
  CreateDirectory "$SMPROGRAMS\${APP_NAME}"
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\e-ma.ico" 0
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\Uninstall ${APP_NAME}.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\Uninstall.exe" 0

  ; Desktop Shortcut
  CreateShortcut "$DESKTOP\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\e-ma.ico" 0

  ; Windows Add/Remove Programs Registration
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayName" "${APP_NAME}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "Publisher" "Keera"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\e-ma.ico"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  Delete "$DESKTOP\${APP_NAME}.lnk"
  Delete "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk"
  Delete "$SMPROGRAMS\${APP_NAME}\Uninstall ${APP_NAME}.lnk"
  RMDir "$SMPROGRAMS\${APP_NAME}"

  Delete "$INSTDIR\${APP_EXE}"
  Delete "$INSTDIR\ani-gui.exe"
  Delete "$INSTDIR\e-ma.ico"
  Delete "$INSTDIR\e-ma-obsidian.ico"
  Delete "$INSTDIR\e-ma-crimson.ico"
  Delete "$INSTDIR\e-ma-cyan.ico"
  Delete "$INSTDIR\e-ma-purple.ico"
  Delete "$INSTDIR\e-ma-gold.ico"
  Delete "$INSTDIR\e-ma-emerald.ico"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir /r "$INSTDIR\bin"
  RMDir "$INSTDIR"

  DeleteRegKey HKLM "${UNINSTALL_KEY}"
SectionEnd
