@echo off
setlocal
set "turbojava=%~dp0..\..\jre\bin\java.exe"
if not exist "%turbojava%" if exist "%JAVA_HOME%\bin\java.exe" set "turbojava=%JAVA_HOME%\bin\java.exe"
if not exist "%turbojava%" set "turbojava=java"
set "installerjar=%~dp0installer\combat-turbo-installer.jar"
if not "%~1"=="" goto :cli

chcp 65001 >nul
echo.
echo ================================================================
echo   多核无损性能优化 v0.9.3 - 一键启用向导
echo ================================================================
echo 正在自动检测游戏启动文件并添加启动参数（修改前会自动备份）...
echo.
"%turbojava%" -jar "%installerjar%" --install
set "rc=%errorlevel%"
echo.
if "%rc%"=="0" goto :ok
echo [启用失败] 错误码：%rc%
echo 请确认本文件夹已解压到 游戏根目录\mods\starsector-combat-turbo\ 下，
echo 或查看上方提示，必要时参考 README.md 手动配置 vmparams。
goto :done

:ok
echo [启用成功] 启动参数已配置完成，原启动文件已自动备份（.bak-combatturbo-*）。
echo.
echo 下一步：
echo   1. 打开游戏启动器，勾选「多核无损性能优化」；
echo   2. 启动游戏即可生效（大地图按 Ctrl+Shift+F7 可打开开关面板）。
echo.
echo 重要提醒：以后如需卸载或移动游戏文件夹，请先双击本目录的 uninstall.bat！

:done
echo.
pause
exit /b %rc%

:cli
"%turbojava%" -jar "%installerjar%" %*
exit /b %errorlevel%
