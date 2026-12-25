@echo off
setlocal
set "gameroot=%~dp0..\.."
for %%I in ("%gameroot%") do set "gameroot=%%~fI"
set "turbojava=%gameroot%\jre\bin\java.exe"
if not exist "%turbojava%" if exist "%JAVA_HOME%\bin\java.exe" set "turbojava=%JAVA_HOME%\bin\java.exe"
if not exist "%turbojava%" set "turbojava=java"
set "installerjar=%~dp0installer\combat-turbo-installer.jar"
if not "%~1"=="" goto :cli

chcp 65001 >nul
set "outfile=%TEMP%\combat-turbo-tune-%RANDOM%-%RANDOM%.log"
echo.
echo ================================================================
echo   多核无损性能优化 v1.0.0 - 小白一键深度性能调优向导
echo ================================================================
echo 正在执行：
echo   1. 自动安装/检查 -javaagent 启动参数（修改前自动备份）
echo   2. 检测物理内存并匹配最优堆内存（-Xms/-Xmx）与调用栈（-Xss4m）
echo   3. 探测游戏 JRE 版本并匹配低延迟 GC（Java 21+ ZGC / Java 17 Shenandoah）
echo   4. 写入前通过实时 java -version 校验，防止启动失败
echo   5. 绑定 Windows 用户级高性能独立显卡偏好（无需管理员权限）
echo.
"%turbojava%" -jar "%installerjar%" --tune > "%outfile%" 2>&1
set "rc=%errorlevel%"
type "%outfile%"
echo.
if "%rc%"=="9009" goto :nojava
if "%rc%"=="1" goto :failed

set "gpu_count=0"
for %%F in ("%gameroot%\jre\bin\java.exe" "%gameroot%\jre\bin\javaw.exe" "%gameroot%\starsector.exe") do (
    if exist "%%~fF" (
        reg add "HKCU\Software\Microsoft\DirectX\UserGpuPreferences" /v "%%~fF" /t REG_SZ /d "GpuPreference=2;" /f >nul 2>&1 && (
            echo [独显绑定] 已设置为高性能独立显卡：%%~fF
            set /a gpu_count+=1
        )
    )
)
if "%gpu_count%"=="0" echo [独显绑定] 未检测到可绑定的本地 exe（可忽略，不影响参数调优）。

set "warn=0"
findstr /i /c:"DETECTED_PRESET_NOT_EDITABLE" /c:"CONFLICT_" /c:"MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT" /c:"TUNE_SKIPPED_" /c:"TUNE_VERIFICATION_FAILED" /c:"WARNING" /c:"SKIP unrecognized launcher" "%outfile%" >nul 2>&1 && set "warn=1"
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo.
echo ================================================================
if not "%rc%"=="0" (
    echo   [完成（含警告）] 退出码 %rc% - 请查看上方标记信息。
) else if "%warn%"=="1" (
    echo   [完成（含跳过或提示）] 部分启动项或 GC 调优已按安全策略跳过。
) else (
    echo   [调优成功] 启动参数与独显偏好已全部配置完成！
)
echo ================================================================
echo.
echo 调优摘要：请查看上方 [TUNE] 与 [独显绑定] 输出（内存档位 / Java 版本 / GC）。
echo 下一步：打开游戏启动器，勾选「多核无损性能优化」后启动游戏即可。
echo 重要提醒：以后如需卸载或还原原始参数，请双击本目录的 uninstall.bat！
goto :done

:nojava
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [调优失败] 错误码：9009（未找到 Java 运行时）
echo 请确认游戏根目录存在 jre\bin\java.exe，或已安装 Java 17+ 并配置 JAVA_HOME。
goto :done

:failed
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [调优失败] 错误码：%rc%
echo 请确认解压路径为 游戏根目录\mods\starsector-combat-turbo\tune.bat，
echo 并查看上方英文报错信息。
goto :done

:done
echo.
pause
exit /b %rc%

:cli
"%turbojava%" -jar "%installerjar%" %*
exit /b %errorlevel%
