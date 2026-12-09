@echo off
chcp 65001 >nul
echo.
echo  휴대폰 '차번호 자동인식' 업데이트 후 자동으로 다시 켜기 (한 번만 하면 됨)
echo  ------------------------------------------------------------------
echo  준비: 휴대폰 설정 - 개발자 옵션 - USB 디버깅 켜기
echo        (개발자 옵션이 없으면: 설정 - 휴대전화 정보 - 소프트웨어 정보 - 빌드번호 7번 누르기)
echo  그다음 휴대폰을 USB 선으로 이 PC에 연결하세요.
echo.
set D=%LOCALAPPDATA%\sy-adb
if not exist "%D%\platform-tools\adb.exe" (
  echo  1^) 안드로이드 연결 도구 받는 중...
  powershell -NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; New-Item -ItemType Directory -Force -Path '%D%' | Out-Null; Invoke-WebRequest -UseBasicParsing -Uri https://dl.google.com/android/repository/platform-tools-latest-windows.zip -OutFile '%D%\pt.zip'; Expand-Archive -Force '%D%\pt.zip' '%D%'"
)
if not exist "%D%\platform-tools\adb.exe" (
  echo  [실패] 도구를 받지 못했습니다. 인터넷 연결을 확인하세요.
  pause
  exit /b 1
)
echo  2^) 휴대폰 기다리는 중... 휴대폰에 'USB 디버깅을 허용하시겠습니까?' 가 뜨면 [허용] 을 누르세요.
"%D%\platform-tools\adb.exe" wait-for-device
echo  3^) 권한 주는 중...
"%D%\platform-tools\adb.exe" shell pm grant kr.sy.announcer android.permission.WRITE_SECURE_SETTINGS
if errorlevel 1 (
  echo  [실패] 휴대폰에 안내방송 앱이 설치되어 있는지 확인하세요.
  pause
  exit /b 1
)
"%D%\platform-tools\adb.exe" shell am start -n kr.sy.announcer/.MainActivity >nul 2>&1
echo.
echo  [완료] 이제 업데이트해도 차번호 자동인식이 저절로 다시 켜집니다.
echo         USB 선을 빼고, 원하면 USB 디버깅은 다시 꺼도 됩니다.
pause
