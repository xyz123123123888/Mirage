@echo off
chcp 65001 >nul
REM Mirage Compat Test - 运行兼容性测试
REM 用法: run.bat [host] [port] [user] [pass]
setlocal
cd /d "%~dp0"
set "JAVA=java"
where java >nul 2>nul
if errorlevel 1 (
    set "JAVA=C:\Program Files\Java\jdk-25.0.3\bin\java.exe"
)
set "CP=..\..\frontier\lib\mysql-connector-j-8.4.0.jar"
"%JAVA%" -cp "%CP%" CompatTest.java %*
endlocal
