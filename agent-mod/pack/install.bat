@echo off
setlocal
set "turbojava=%~dp0..\..\jre\bin\java.exe"
if not exist "%turbojava%" if exist "%JAVA_HOME%\bin\java.exe" set "turbojava=%JAVA_HOME%\bin\java.exe"
if not exist "%turbojava%" set "turbojava=java"
set "installerjar=%~dp0installer\combat-turbo-installer.jar"
if not "%~1"=="" goto :cli

chcp 65001 >nul
set "outfile=%TEMP%\combat-turbo-install-%RANDOM%-%RANDOM%.log"
echo.
echo ================================================================
echo   多核无损性能优化 v1.0.0 - 一键启用向导
echo ================================================================
echo 正在自动检测游戏启动文件并添加启动参数（修改前会自动备份）...
echo.
"%turbojava%" -jar "%installerjar%" --install > "%outfile%" 2>&1
set "rc=%errorlevel%"
type "%outfile%"
echo.
if "%rc%"=="9009" goto :nojava
if "%rc%"=="1" goto :failed
if not "%rc%"=="0" goto :warn
set "warn=0"
set "noop=0"
findstr /i /c:"DETECTED_PRESET_NOT_EDITABLE" /c:"CONFLICT_" /c:"MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT" /c:"StarFG warning" /c:"StarFG: warning" /c:"WARNING" /c:"SKIP unrecognized launcher" "%outfile%" >nul 2>&1 && set "warn=1"
findstr /i /c:"(unchanged)" /c:"already installed" /c:"already enabled" /c:"already satisfied" "%outfile%" >nul 2>&1 && set "noop=1"
findstr /i /c:"-> change" "%outfile%" >nul 2>&1 && set "noop=0"
if exist "%outfile%" del "%outfile%" >nul 2>&1
if "%warn%"=="1" goto :warn
if "%noop%"=="1" goto :noop
goto :ok

:nojava
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [启用失败] 错误码：9009（未找到 Java 运行时）
echo 请确认游戏根目录存在 jre\bin\java.exe，或已安装 Java 17+ 并配置 JAVA_HOME。
goto :done

:failed
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [启用失败] 错误码：%rc%
echo 请逐项排查：
echo   1. 解压路径须为 游戏根目录\mods\starsector-combat-turbo\install.bat（不要多套一层文件夹）；
echo   2. 若使用 Miko（Miko_Simple.txt）或其他第三方 Java 启动器，请按 README.md 手动在对应参数文件中加入 -javaagent；
echo   3. 查看上方英文报错信息，或把窗口截图反馈给作者。
goto :done

:warn
echo ================================================================
echo   [WARNING] 安装器已完成但包含跳过或警告项（退出码 %rc%）
echo ================================================================
echo 请查看上方以 DETECTED_PRESET_NOT_EDITABLE / CONFLICT_ / StarFG warning
echo 等标记开头的行；被跳过的启动文件保持原样，可按 README.md 手动加入 -javaagent。
goto :nextsteps

:noop
echo [启用成功] 启动参数已满足（安装器报告 unchanged / already installed），无需修改。
goto :nextsteps

:ok
echo [启用成功] 启动参数已配置完成，原启动文件已自动备份（.bak-combatturbo-*）。

:nextsteps
echo.
echo 下一步：
echo   1. 打开游戏启动器，勾选「多核无损性能优化」；
echo   2. 启动游戏即可生效（大地图按 Ctrl+Shift+F7 可打开开关面板）。
echo   提示：想一键优化内存 / 低延迟 GC / 独显绑定？请双击本目录的 tune.bat！
echo.
echo 重要提醒：以后如需卸载或移动游戏文件夹，请先双击本目录的 uninstall.bat！

:done
echo.
pause
exit /b %rc%

:cli
"%turbojava%" -jar "%installerjar%" %*
exit /b %errorlevel%
