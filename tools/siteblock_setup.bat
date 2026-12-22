@echo off
chcp 65001 >nul
cd /d "%~dp0"
set LOG=%~dp0siteblock_log.txt
set ADB=%~dp0..\platform-tools\adb.exe
echo start %date% %time% > "%LOG%"
if exist "%ADB%" goto ready
echo adb download...
powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -Uri https://dl.google.com/android/repository/platform-tools-latest-windows.zip -OutFile pt.zip; Expand-Archive -Force pt.zip ." >> "%LOG%" 2>&1
set ADB=%~dp0platform-tools\adb.exe
:ready
echo [1/3] スマホを待っています。スマホに許可の画面が出たら「許可」を押してください。
"%ADB%" start-server >> "%LOG%" 2>&1
"%ADB%" wait-for-device
"%ADB%" devices >> "%LOG%" 2>&1
echo [2/3] アプリを入れています。スマホに「インストール」が出たら押してください。
"%ADB%" install -r site-block.apk >> "%LOG%" 2>&1
if errorlevel 1 goto failed
if exist claude-button.apk "%ADB%" install -r claude-button.apk >> "%LOG%" 2>&1
echo [3/3] 設定とテスト中です。1分ほどスマホに触らないでください。
"%ADB%" push siteblock_setup.sh /data/local/tmp/siteblock_setup.sh >> "%LOG%" 2>&1
"%ADB%" shell sh /data/local/tmp/siteblock_setup.sh >> "%LOG%" 2>&1
"%ADB%" pull /data/local/tmp/siteblock result >> "%LOG%" 2>&1
"%ADB%" shell rm -r /data/local/tmp/siteblock /data/local/tmp/siteblock_setup.sh >> "%LOG%" 2>&1
echo done >> "%LOG%"
echo 終わりました。この画面は閉じてOKです。
pause
exit /b
:failed
echo install_failed >> "%LOG%"
echo インストールできませんでした。スマホの開発者オプションで「USB経由でインストール」をONにして、もう一度実行してください。
pause
