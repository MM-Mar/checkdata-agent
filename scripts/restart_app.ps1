# Rebuild jar and restart app on port 8889 (ASCII only - PS 5.1 ANSI parsing)
$ErrorActionPreference = 'Stop'
$jar = 'target/checkdata-agent-1.0.0-SNAPSHOT.jar'

# 1. stop old process listening on 8889
$conn = Get-NetTCPConnection -LocalPort 8889 -State Listen -ErrorAction SilentlyContinue
if ($conn) {
    $oldPid = $conn[0].OwningProcess
    Write-Host "stopping old app pid=$oldPid"
    Stop-Process -Id $oldPid -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
}

# 2. build
Write-Host "building..."
mvn -q package -DskipTests
if ($LASTEXITCODE -ne 0) { Write-Host "BUILD FAILED"; exit 1 }

# 3. start new process in background with logs
$logDir = Join-Path (Get-Location) 'target\logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$outLog = Join-Path $logDir 'app.out.log'
$errLog = Join-Path $logDir 'app.err.log'
$proc = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jar) -WorkingDirectory (Get-Location) `
    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
Write-Host "started pid=$($proc.Id), waiting for port 8889..."

# 4. wait up to 90s for port
$ready = $false
for ($i = 0; $i -lt 90; $i++) {
    Start-Sleep -Seconds 1
    $c = Get-NetTCPConnection -LocalPort 8889 -State Listen -ErrorAction SilentlyContinue
    if ($c) { $ready = $true; break }
}
if ($ready) { Write-Host "APP READY" } else {
    Write-Host "APP START TIMEOUT -- tail of log:"
    Get-Content $outLog -Tail 30 -ErrorAction SilentlyContinue
    Get-Content $errLog -Tail 30 -ErrorAction SilentlyContinue
    exit 1
}
