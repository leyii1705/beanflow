# Kiem tra cong cua BeanFlow truoc khi khoi dong. Chi dung tien trinh DA XAC MINH la BeanFlow
# (command line chua coffee-management / vn.beanflow / thu muc BeanFlow). Khong dung ung dung khac.
# Ma thoat: 0 = san sang; 2 = cong 8080 bi ung dung KHAC chiem (khong dung no).
param([int[]]$Ports = @(8080, 18080), [string]$ProjectDir = '')
$pattern = 'coffee-management|vn\.beanflow|beanflow'
$blocked = $false
foreach ($port in $Ports) {
  $conns = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
  foreach ($procId in ($conns | Select-Object -ExpandProperty OwningProcess -Unique)) {
    $p = Get-CimInstance Win32_Process -Filter "ProcessId=$procId" -ErrorAction SilentlyContinue
    $cmd = if ($p) { $p.CommandLine } else { '' }
    if ($cmd -match $pattern) {
      Write-Host "Cong ${port}: dung backend BeanFlow cu PID $procId ($($p.Name))."
      # Dung ca tien trinh Maven cha (spring-boot:run) neu thuoc BeanFlow.
      $parent = Get-CimInstance Win32_Process -Filter "ProcessId=$($p.ParentProcessId)" -ErrorAction SilentlyContinue
      Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
      if ($parent -and $parent.CommandLine -match $pattern -and $parent.CommandLine -match 'maven|mvn|plexus') {
        Write-Host "  Dung Maven cha PID $($parent.ProcessId)."
        Stop-Process -Id $parent.ProcessId -Force -ErrorAction SilentlyContinue
      }
    } elseif ($port -eq 8080) {
      Write-Host "Cong 8080 dang bi ung dung KHAC chiem: PID $procId ($($p.Name)). Khong tu dong dung. Hay tu dong ung dung do."
      $blocked = $true
    } else {
      Write-Host "Cong ${port}: PID $procId ($($p.Name)) khong thuoc BeanFlow - giu nguyen."
    }
  }
}
# Dung cac lenh Maven dang build/chay CHINH project nay (tranh 2 build cung xoa target\classes).
if ($ProjectDir) {
  $root = (Resolve-Path $ProjectDir).Path.TrimEnd('\')
  Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -and $_.CommandLine.Contains($root) -and $_.CommandLine -match 'maven|plexus-classworlds' } |
    ForEach-Object {
      Write-Host "Dung Maven BeanFlow dang chay song song PID $($_.ProcessId)."
      Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
    }
}
Start-Sleep -Milliseconds 800
if ($blocked) { exit 2 } else { exit 0 }
