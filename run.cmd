@echo off
setlocal DisableDelayedExpansion
where java >nul 2>&1
if errorlevel 1 (
  echo Khong tim thay Java. Hay cai JDK 17 tro len va them vao PATH.
  pause
  exit /b 1
)
where mvn.cmd >nul 2>&1
if errorlevel 1 (
  echo Khong tim thay Maven. Hay cai Maven va them thu muc bin vao PATH.
  pause
  exit /b 1
)
rem Nap bien moi truong tu file .env (neu co), vi du GEMINI_API_KEY, DB_PASSWORD.
rem Spring Boot cung tu doc .env (spring.config.import), nen moi cach khoi dong deu co key.
rem Xoa gia tri cu cua cua so CMD de khong dung nham key/model cu.
set "GEMINI_API_KEY="
set "GEMINI_MODEL="
if exist "%~dp0.env" (
  for /f "usebackq eol=# tokens=1,* delims==" %%A in ("%~dp0.env") do if not "%%B"=="" set "%%A=%%B"
)
rem Test mode overrides only this process; never rewrites PostgreSQL settings in .env.
set "SERVER_ADDRESS=0.0.0.0"
set "SERVER_PORT=8080"
set "SEED_DATA=false"
set "APP_STARTUP_UPGRADE=false"
set "APP_INITIALIZE_SIZES=false"
set "SPRING_JPA_HIBERNATE_DDL_AUTO=validate"
if /I "%~1"=="--test-db" (
  set "SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/beanflow_fix_restore_20261114"
)
if /I "%~1"=="--production" (
  set "SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/beanflow"
  set "APP_INTERNAL_ACKNOWLEDGEMENT_ENABLED=true"
)
if not defined GEMINI_API_KEY (
  echo [LOI CAU HINH] Khong tim thay GEMINI_API_KEY trong file .env cua project.
  echo Tro ly AI se bao NOT_CONFIGURED. Them dong GEMINI_API_KEY=... vao .env roi chay lai.
  if /I "%~1"=="--production" (
    pause
    exit /b 1
  )
) else (
  echo Gemini: da nap GEMINI_API_KEY ^(an^), model=%GEMINI_MODEL%
)
rem Never stop an existing service as a side effect of building.
powershell -NoProfile -Command "$c=New-Object Net.Sockets.TcpClient; try {$c.Connect('127.0.0.1',8080); exit 0} catch {exit 1} finally {$c.Dispose()}" >nul 2>&1
if not errorlevel 1 (
  echo Cong 8080 dang su dung. Khong dung tien trinh va khong khoi dong them.
  pause
  exit /b 1
)
pushd "%~dp0backend"
echo BeanFlow: http://localhost:%SERVER_PORT%
echo Dang build lai tu source moi ^(khong su dung target cu^).
echo Can PostgreSQL dang chay. Nhan Ctrl+C de dung ung dung.
rem Use a unique name and never clean or overwrite a JAR held by a JVM.
set "BUILD_NAME=beanflow-candidate-%RANDOM%-%RANDOM%"
if exist "target\%BUILD_NAME%.jar" goto build_failed
if exist "..\runtime\%BUILD_NAME%.jar" goto build_failed
call mvn.cmd package -Dmaven.test.skip=true "-Dbeanflow.artifact.name=%BUILD_NAME%"
if errorlevel 1 goto build_failed
if not exist "..\runtime" mkdir "..\runtime"
copy /-Y "target\%BUILD_NAME%.jar" "..\runtime\%BUILD_NAME%.jar" >nul
if errorlevel 1 goto build_failed
java -Djavax.net.ssl.trustStoreType=Windows-ROOT -jar "..\runtime\%BUILD_NAME%.jar"
set "BEANFLOW_EXIT=%ERRORLEVEL%"
goto finished
:build_failed
set "BEANFLOW_EXIT=1"
:finished
popd
if not "%BEANFLOW_EXIT%"=="0" (
  echo Khoi dong that bai. Xem thong bao loi ben tren.
  pause
)
exit /b %BEANFLOW_EXIT%
