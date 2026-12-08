!include "MUI2.nsh"

!define APP_NAME "E-MA"
!define APP_VERSION "2.1.0"
!define APP_EXE "ani-gui.exe"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\E-MA"

Name "${APP_NAME} ${APP_VERSION}"
OutFile "Ani-GUI-Setup-${APP_VERSION}.exe"
InstallDir "$PROGRAMFILES64\E-MA"
InstallDirRegKey HKLM "${UNINSTALL_KEY}" "InstallLocation"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
Unicode true

!define MUI_ICON "..\assets\ani-gui.ico"
!define MUI_UNICON "..\assets\ani-gui.ico"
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

  File "bundle\${APP_EXE}"
  File "..\assets\ani-gui.ico"
  File "..\assets\ani-gui-crimson.ico"
  File "..\assets\ani-gui-cyan.ico"
  File "..\assets\ani-gui-purple.ico"
  File "..\assets\ani-gui-gold.ico"
  File "..\assets\ani-gui-emerald.ico"

  SetOutPath "$INSTDIR\bin"
  File /r "bundle\bin\*.*"

  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"

  ; Start Menu Shortcuts
  CreateDirectory "$SMPROGRAMS\${APP_NAME}"
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\ani-gui.ico" 0
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\Uninstall ${APP_NAME}.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\Uninstall.exe" 0

  ; Desktop Shortcut
  CreateShortcut "$DESKTOP\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\ani-gui.ico" 0

  ; Windows Add/Remove Programs Registration
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayName" "${APP_NAME}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "Publisher" "Keera"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\ani-gui.ico"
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
  Delete "$INSTDIR\ani-gui.ico"
  Delete "$INSTDIR\ani-gui-crimson.ico"
  Delete "$INSTDIR\ani-gui-cyan.ico"
  Delete "$INSTDIR\ani-gui-purple.ico"
  Delete "$INSTDIR\ani-gui-gold.ico"
  Delete "$INSTDIR\ani-gui-emerald.ico"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir /r "$INSTDIR\bin"
  RMDir "$INSTDIR"

  DeleteRegKey HKLM "${UNINSTALL_KEY}"
SectionEnd
