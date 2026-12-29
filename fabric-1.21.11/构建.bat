@echo off
chcp 65001 >nul
title 构建 Fabric 1.21.11
color 0A

echo ============================================
echo   Fabric 1.21.11 一键构建
echo   正在构建 better-biome-display 模组...
echo ============================================
echo.

cd /d "%~dp0.."
call gradlew.bat :fabric-1.21.11:build

echo.
echo ============================================
if errorlevel 1 goto FAILED
echo   构建成功！(BUILD SUCCESSFUL)
echo.
echo   产物位置：
echo   fabric-1.21.11\build\libs\
echo.
echo   正在打开产物文件夹...
start "" "%~dp0build\libs"
goto END

:FAILED
echo   构建失败！(BUILD FAILED)
echo   请检查上方错误信息。
echo ============================================
goto END

:END
echo ============================================
pause
