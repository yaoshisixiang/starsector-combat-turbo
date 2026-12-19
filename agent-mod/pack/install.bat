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
echo   多核无损性能优化 v0.9.4 - 一键启用向导
echo ================================================================
echo 正在自动检测游戏启动文件并添加启动参数（修改前会自动备份）...
echo.
"%turbojava%" -jar "%installerjar%" --install
set "rc=%errorlevel%"
echo.
if "%rc%"=="0" goto :ok
if "%rc%"=="9009" goto :nojava
echo [启用失败] 错误码：%rc%
echo 请逐项排查：
echo   1. 解压路径须为 游戏根目录\mods\starsector-combat-turbo\install.bat（不要多套一层文件夹）；
echo   2. 若使用 Miko（Miko_Simple.txt）或其他第三方 Java 启动器，请按 README.md 手动在对应参数文件中加入 -javaagent；
echo   3. 查看上方英文报错信息，或把窗口截图反馈给作者。
goto :done

:nojava
echo [启用失败] 错误码：9009（未找到 Java 运行时）
echo 请确认游戏根目录存在 jre\bin\java.exe，或已安装 Java 17+ 并配置 JAVA_HOME。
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
