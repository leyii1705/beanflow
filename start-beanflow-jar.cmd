@echo off
setlocal
rem Chay BeanFlow chinh (8080, database beanflow) tu JAR DA CO, KHONG build lai source.
rem Cach dung: start-beanflow-jar.cmd [duong-dan-jar]
rem Mac dinh dung JAR ghi trong runtime\main-jar.txt (JAR dang van hanh). Rollback: chay voi JAR cu.
cd /d "%~dp0"
set "JAR=%~1"
if not defined JAR if exist "runtime\main-jar.txt" set /p JAR=<"runtime\main-jar.txt"
if not defined JAR (echo Chua chi dinh JAR. & pause & exit /b 1)
if not exist "%JAR%" (echo Khong tim thay %JAR% & pause & exit /b 1)
where java >nul 2>&1 || (echo Java khong duoc tim thay. & pause & exit /b 1)
powershell -NoProfile -Command "$c=New-Object Net.Sockets.TcpClient; try {$c.Connect('127.0.0.1',8080); exit 0} catch {exit 1} finally {$c.Dispose()}" >nul 2>&1
if not errorlevel 1 (echo Cong 8080 da co ung dung. Khong khoi dong them. & pause & exit /b 0)
rem Dev/TEST: Mailpit cuc bo cho ma OTP quen mat khau (tu khoi dong neu chua chay, khong tao tien trinh trung).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\ensure-mailpit.ps1"
set "BEANFLOW_MAILPIT_OTP_ENABLED=true"
if not defined BEANFLOW_MAILPIT_OTP_SECRET for /f "tokens=2,*" %%A in ('reg query HKCU\Environment /v BEANFLOW_MAILPIT_OTP_SECRET 2^>nul ^| find "REG_"') do set "BEANFLOW_MAILPIT_OTP_SECRET=%%B"
set "PRODUCT_IMAGES_DIRECTORY=%~dp0uploads\products"
echo BeanFlow chinh: http://localhost:8080  ^(JAR %JAR%, database beanflow^)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\beanflow-java.ps1" "%JAR%" --spring.profiles.active=mailpit --server.port=8080 --server.address=0.0.0.0 --spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow --app.internal-acknowledgement.enabled=true --app.seed-data=false --app.startup-upgrade=false --app.initialize-sizes=false
if errorlevel 1 exit /b 1
echo BeanFlow da dung.
pause
