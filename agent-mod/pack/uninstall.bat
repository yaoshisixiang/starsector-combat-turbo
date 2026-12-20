@echo off
setlocal
set "turbojava=%~dp0..\..\jre\bin\java.exe"
if not exist "%turbojava%" if exist "%JAVA_HOME%\bin\java.exe" set "turbojava=%JAVA_HOME%\bin\java.exe"
if not exist "%turbojava%" set "turbojava=java"
set "installerjar=%~dp0installer\combat-turbo-installer.jar"
if not "%~1"=="" goto :cli

chcp 65001 >nul
set "outfile=%TEMP%\combat-turbo-uninstall-%RANDOM%-%RANDOM%.log"
echo.
echo ================================================================
echo   多核无损性能优化 v0.9.5 - 一键安全卸载还原向导
echo ================================================================
echo 正在从游戏启动文件中移除本 Mod 的启动参数（修改前会自动备份）...
echo.
"%turbojava%" -jar "%installerjar%" --uninstall > "%outfile%" 2>&1
set "rc=%errorlevel%"
type "%outfile%"
echo.
if "%rc%"=="9009" goto :nojava
if "%rc%"=="1" goto :failed
if not "%rc%"=="0" goto :warn
set "warn=0"
set "noop=0"
findstr /i /c:"DETECTED_PRESET_NOT_EDITABLE" /c:"CONFLICT_" /c:"MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT" /c:"SKIPPED_FOREIGN_SAME_NAME_AGENT" /c:"BLOCKED_AMBIGUOUS_CWD" /c:"RESTORED_PREIMAGE_WITH_EXISTING_TOKEN" /c:"REMAINING_JAVAAGENT" /c:"StarFG warning" /c:"StarFG: warning" /c:"WARNING" /c:"cannot restore " "%outfile%" >nul 2>&1 && set "warn=1"
findstr /i /c:"(unchanged)" /c:"already removed" /c:"already uninstalled" /c:"already absent" /c:"already clean" /c:"already installed" "%outfile%" >nul 2>&1 && set "noop=1"
findstr /i /c:"-> change" "%outfile%" >nul 2>&1 && set "noop=0"
if exist "%outfile%" del "%outfile%" >nul 2>&1
if "%warn%"=="1" goto :warn
if "%noop%"=="1" goto :noop
goto :ok

:nojava
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [还原失败] 错误码：9009（未找到 Java 运行时）
echo 请确认游戏根目录存在 jre\bin\java.exe，或已安装 Java 17+ 并配置 JAVA_HOME。
echo 处理完成前请勿删除本文件夹。
goto :done

:failed
if exist "%outfile%" del "%outfile%" >nul 2>&1
echo [还原失败] 错误码：%rc%
echo 若游戏无法启动，可用记事本打开游戏根目录的 vmparams，删除其中含
echo combat-turbo-agent.jar 的那一段，或用同目录 .bak-combatturbo-* 备份覆盖恢复。
echo 处理完成前请勿删除本文件夹。
goto :done

:warn
echo ================================================================
echo   [WARNING] 卸载器未完全清除启动参数（退出码 %rc%）
echo ================================================================
echo 请勿删除本文件夹！
echo 被跳过或无法恢复的启动文件可能仍含 Combat Turbo 的 -javaagent 引用。
echo 请查看上方以 REMAINING_JAVAAGENT / RESTORED_PREIMAGE_WITH_EXISTING_TOKEN
echo / SKIPPED_FOREIGN_SAME_NAME_AGENT / BLOCKED_AMBIGUOUS_CWD / CONFLICT_ 等标记开头的行，
echo 按列出的文件与目标手动核对并清理剩余 Combat Turbo -javaagent 引用后，再考虑删除本文件夹。
echo 不属于 Combat Turbo 的第三方 -javaagent（如 fr.jar 等）请勿删除。
echo 在完成核对清理之前，请勿删除本文件夹（不要删除）。
goto :done

:noop
echo [还原成功] 启动参数原本已不在（安装器报告 unchanged / already removed），无需修改。
echo 未发现需要处理的 Combat Turbo 启动参数。
goto :done

:ok
echo [还原成功] 启动参数已全部清除，游戏启动文件已恢复原状。
echo.
echo 下一步：
echo   现在可以在启动器中取消勾选「多核无损性能优化」，
echo   并放心删除本文件夹（不会影响任何存档）。
goto :done

:done
echo.
pause
exit /b %rc%

:cli
"%turbojava%" -jar "%installerjar%" %*
exit /b %errorlevel%
