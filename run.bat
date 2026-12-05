@echo off
set "JAVA_HOME=%USERPROFILE%\.gradle\jdks\eclipse_adoptium-17-amd64-windows.2"
set "PATH=%JAVA_HOME%\bin;%PATH%"
set "USER_DIR="
set "ADMIN_DIR="
set "BE_DIR="

for /r "%~dp0" %%F in (gradlew.bat) do (
    if exist "%%~dpFsrc\main\kotlin\Main.kt" (
        for %%P in ("%%~dpF.") do (
            if /i "%%~nxP"=="user" set "USER_DIR=%%~fP"
            if /i "%%~nxP"=="admin" set "ADMIN_DIR=%%~fP"
        )
    )
    if exist "%%~dpFsrc\main\kotlin\Application.kt" (
        for %%P in ("%%~dpF.") do (
            if /i "%%~nxP"=="Card_CuoiKy_BE" set "BE_DIR=%%~fP"
        )
    )
)

if /i "%~1"=="be" (
    if not defined BE_DIR (echo Khong tim thay thu muc backend! & exit /b 1)
    cd /d "%BE_DIR%"
    call gradlew.bat run
    exit /b
)
if /i "%~1"=="user" (
    if not defined USER_DIR (echo Khong tim thay thu muc user! & exit /b 1)
    cd /d "%USER_DIR%"
    call gradlew.bat run
    exit /b
)
if /i "%~1"=="admin" (
    if not defined ADMIN_DIR (echo Khong tim thay thu muc admin! & exit /b 1)
    cd /d "%ADMIN_DIR%"
    call gradlew.bat run
    exit /b
)

if not defined BE_DIR (echo Khong tim thay thu muc backend! & exit /b 1)
if not defined USER_DIR (echo Khong tim thay thu muc user! & exit /b 1)
if not defined ADMIN_DIR (echo Khong tim thay thu muc admin! & exit /b 1)
start "Backend" /D "%BE_DIR%" cmd /k gradlew.bat run
start "User" /D "%USER_DIR%" cmd /k gradlew.bat run
start "Admin" /D "%ADMIN_DIR%" cmd /k gradlew.bat run
