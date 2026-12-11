$ErrorActionPreference = 'Stop'
$localExe = Join-Path $PSScriptRoot 'mailpit.exe'
$mailpitCommand = Get-Command mailpit.exe -ErrorAction SilentlyContinue
if (Test-Path -LiteralPath $localExe) { $mailpitPath = (Resolve-Path -LiteralPath $localExe).Path }
elseif ($mailpitCommand) { $mailpitPath = $mailpitCommand.Source }
else { throw 'Không tìm thấy mailpit.exe trong tools hoặc PATH. Xem backend/PASSWORD_RECOVERY_SETUP.md.' }
$listeners = netstat -ano -p tcp | Select-String ':(1025|8025)\s+\S+\s+LISTENING\s+'
if ($listeners) { throw 'Cổng 1025 hoặc 8025 đang có tiến trình sử dụng; không dừng hoặc ghi đè tiến trình đó.' }
Write-Host 'Mailpit chỉ lắng nghe trên 127.0.0.1. Web UI: http://localhost:8025'
& $mailpitPath --listen 127.0.0.1:8025 --smtp 127.0.0.1:1025
