# Dev/TEST only: make sure local Mailpit (SMTP 127.0.0.1:1025, web 127.0.0.1:8025) runs before BeanFlow starts.
# Never starts a duplicate; never stops another program on those ports. Creates the OTP HMAC secret once in the
# Windows User environment (not in source, not printed).
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
function Get-Listener($port) { Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1 }
$smtp = Get-Listener 1025; $web = Get-Listener 8025
if ($smtp -and $web) {
  $name = (Get-Process -Id $smtp.OwningProcess -ErrorAction SilentlyContinue).Name
  if ($name -eq 'mailpit') { Write-Host "Mailpit: dang chay (PID $($smtp.OwningProcess)), http://localhost:8025" }
  else { Write-Host "[CANH BAO] Cong 1025 dang do '$name' su dung; khong khoi dong Mailpit." }
} elseif ($smtp -or $web) {
  Write-Host '[CANH BAO] Chi mot trong hai cong 1025/8025 dang mo; khong khoi dong them Mailpit.'
} else {
  $exe = Join-Path $PSScriptRoot 'mailpit.exe'
  if (!(Test-Path -LiteralPath $exe)) { Write-Host '[CANH BAO] Khong tim thay tools\mailpit.exe; quen mat khau se bao loi.' }
  else {
    # Win32_Process.Create: hidden, detached, inherits no handles (a caller reading our output never hangs,
    # and Mailpit keeps running when the BeanFlow window is closed).
    $startup = New-CimInstance -ClassName Win32_ProcessStartup -ClientOnly -Property @{ ShowWindow = [uint16]0 }
    Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{
      CommandLine = "`"$exe`" --listen 127.0.0.1:8025 --smtp 127.0.0.1:1025"; CurrentDirectory = $PSScriptRoot; ProcessStartupInformation = $startup } | Out-Null
    for ($i = 0; $i -lt 20 -and !((Get-Listener 1025) -and (Get-Listener 8025)); $i++) { Start-Sleep -Milliseconds 500 }
    if ((Get-Listener 1025) -and (Get-Listener 8025)) { Write-Host 'Mailpit: da khoi dong, http://localhost:8025 (chi 127.0.0.1)' }
    else { Write-Host '[CANH BAO] Mailpit chua san sang tren 1025/8025.' }
  }
}
if (-not [Environment]::GetEnvironmentVariable('BEANFLOW_MAILPIT_OTP_SECRET', 'User')) {
  $bytes = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  [Environment]::SetEnvironmentVariable('BEANFLOW_MAILPIT_OTP_SECRET', [Convert]::ToBase64String($bytes), 'User')
  Write-Host 'Da tao khoa OTP cuc bo (luu trong bien moi truong User, an).'
}
exit 0

