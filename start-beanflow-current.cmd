@echo off
setlocal
cd /d "%~dp0"
where java >nul 2>&1 || (echo Java khong duoc tim thay. & pause & exit /b 1)
if not exist ".env" (echo Khong tim thay file .env. Can cau hinh DB_PASSWORD. & pause & exit /b 1)
powershell -NoProfile -Command "$c=New-Object Net.Sockets.TcpClient; try {$c.Connect('127.0.0.1',8080); exit 0} catch {exit 1} finally {$c.Dispose()}" >nul 2>&1
if not errorlevel 1 (
  echo Cong 8080 da co ung dung dang chay. Mo http://localhost:8080 de kiem tra.
  echo Khong khoi dong them tien trinh va khong dung ung dung hien tai.
  pause
  exit /b 0
)
where mvn >nul 2>&1 || (echo Khong tim thay Maven. Cai Maven hoac chay JAR da build thu cong. & pause & exit /b 1)
echo Dang build BeanFlow tu source moi nhat...
rem Use a unique artifact name: Maven must never overwrite a JAR held by a running JVM.
set "BUILD_NAME=beanflow-candidate-%RANDOM%-%RANDOM%"
if exist "backend\target\%BUILD_NAME%.jar" (echo Ten build da ton tai; khong ghi de. & exit /b 1)
if exist "runtime\%BUILD_NAME%.jar" (echo Ten runtime da ton tai; khong ghi de. & exit /b 1)
call mvn -q -f "backend\pom.xml" -DskipTests "-Dbeanflow.artifact.name=%BUILD_NAME%" package
if errorlevel 1 (echo Build that bai. Kiem tra loi phia tren. & pause & exit /b 1)
if not exist "runtime" mkdir "runtime"
copy /-Y "backend\target\%BUILD_NAME%.jar" "runtime\%BUILD_NAME%.jar" >nul
if errorlevel 1 (echo Khong cap nhat duoc JAR. & pause & exit /b 1)
set "PRODUCT_IMAGES_DIRECTORY=%~dp0uploads\products"
echo Dang chay BeanFlow tai http://localhost:8080. Giu cua so nay mo.
java -Djavax.net.ssl.trustStoreType=Windows-ROOT -jar "runtime\%BUILD_NAME%.jar" --spring.profiles.active=mailpit --server.port=8080 --server.address=0.0.0.0 --spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow --app.internal-acknowledgement.enabled=true --app.seed-data=false --app.startup-upgrade=false --app.initialize-sizes=false
echo BeanFlow da dung. Neu co loi, kiem tra PostgreSQL va file .env.
pause
