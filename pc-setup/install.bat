@echo off
chcp 65001 >nul
echo.
echo  성열카센터 대기실 안내방송 - PC 설치
echo  ------------------------------------
if not exist C:\sy-announcer-updater mkdir C:\sy-announcer-updater
if exist "%~dp0update.ps1" (
  copy /Y "%~dp0update.ps1" C:\sy-announcer-updater\update.ps1 >nul
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing -Uri https://raw.githubusercontent.com/dirhadl1212/sy-announcer-Public/main/pc-setup/update.ps1 -OutFile C:\sy-announcer-updater\update.ps1"
)
echo  1) 최신 버전 받는 중...
powershell -NoProfile -ExecutionPolicy Bypass -File C:\sy-announcer-updater\update.ps1
if not exist C:\sy-announcer-pc\manifest.json (
  echo.
  echo  [실패] 인터넷 연결을 확인한 뒤 다시 실행하세요.
  type C:\sy-announcer-updater\update.log 2>nul
  pause
  exit /b 1
)
echo  2) 자동 업데이트 예약 (3분마다 확인)
echo CreateObject("WScript.Shell").Run "powershell -NoProfile -ExecutionPolicy Bypass -File C:\sy-announcer-updater\update.ps1", 0, False> C:\sy-announcer-updater\run-hidden.vbs
schtasks /Create /TN "SY-Announcer-Update" /TR "wscript.exe //B //Nologo C:\sy-announcer-updater\run-hidden.vbs" /SC MINUTE /MO 3 /F >nul
echo.
echo  설치 완료! 이제 크롬에서 한 번만 연결하면 됩니다.
echo   - chrome://extensions 에서 개발자 모드 켜기
echo   - 예전 안내방송 확장이 있으면 삭제
echo   - "압축해제된 확장 프로그램을 로드합니다" 에서 C:\sy-announcer-pc 선택
echo  이후 새 버전은 자동으로 적용됩니다.
echo.
pause
