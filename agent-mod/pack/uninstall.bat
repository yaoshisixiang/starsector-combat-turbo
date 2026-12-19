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
echo   多核无损性能优化 v0.9.4 - 一键安全卸载还原向导
echo ================================================================
echo 正在从游戏启动文件中移除本 Mod 的启动参数（修改前会自动备份）...
echo.
"%turbojava%" -jar "%installerjar%" --uninstall
set "rc=%errorlevel%"
echo.
if "%rc%"=="0" goto :ok
echo [还原失败] 错误码：%rc%
echo 若游戏无法启动，可用记事本打开游戏根目录的 vmparams，删除其中含
echo combat-turbo-agent.jar 的那一段，或用同目录 .bak-combatturbo-* 备份覆盖恢复。
goto :done

:ok
echo [还原成功] 启动参数已全部清除，游戏启动文件已恢复原状。
echo.
echo 下一步：
echo   现在可以在启动器中取消勾选「多核无损性能优化」，
echo   并放心删除本文件夹（不会影响任何存档）。

:done
echo.
pause
exit /b %rc%

:cli
"%turbojava%" -jar "%installerjar%" %*
exit /b %errorlevel%
