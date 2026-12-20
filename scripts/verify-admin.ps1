[CmdletBinding()]
param(
    [string]$JavaExecutable = 'C:\Program Files\Java\jdk-21\bin\java.exe',
    [string]$ChromeExecutable = 'C:\Program Files\Google\Chrome\Application\chrome.exe',
    [string]$BaselineJar = '',
    [string]$AxeScript = ''
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if ($AxeScript) { $AxeScript = (Resolve-Path -LiteralPath $AxeScript).Path }
Set-Location -LiteralPath $repo
$run = 'mindreflect-admin-check-' + [guid]::NewGuid().ToString('N').Substring(0,12)
$work = Join-Path $env:TEMP $run
$screens = Join-Path $repo ('test-results/' + $run)
New-Item -ItemType Directory -Path $work,$screens | Out-Null
$jar = Join-Path $work 'application.jar'
$backendLog = Join-Path $work 'backend.log'
$backendErrors = Join-Path $work 'backend-errors.log'
$frontendLog = Join-Path $work 'frontend.log'
$frontendErrors = Join-Path $work 'frontend-errors.log'
$backend = $null
$frontend = $null
$baseline = $null
$containerStarted = $false

$env:POSTGRES_DB = 'mindreflect_admin_demo'
$env:POSTGRES_USER = 'admin_demo_runner'
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
$env:DB_NAME = $env:POSTGRES_DB
$env:DB_USER = $env:POSTGRES_USER
$env:DB_PASSWORD = $env:POSTGRES_PASSWORD
$env:DB_HOST = '127.0.0.1'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:NOTIFICATION_SCHEDULER_ENABLED = 'false'
$env:NOTIFICATION_EMAIL_MODE = 'disabled'
$env:GROQ_BASE_URL = 'http://127.0.0.1:1/openai/v1'
$env:GROQ_API_KEY = 'synthetic-admin-browser-only'
$env:AUTH_COOKIE_SECURE = 'false'
$env:AUTH_COOKIE_SAME_SITE = 'Lax'
$env:CORS_ALLOWED_ORIGINS = 'http://localhost:5176'
$env:VITE_ADMIN_DEMO = 'true'
$random = [Security.Cryptography.RandomNumberGenerator]::Create()
$bytes = New-Object byte[] 32
try { $random.GetBytes($bytes); $env:JWT_SECRET = [Convert]::ToBase64String($bytes) }
finally { $random.Dispose() }

try {
    Copy-Item -LiteralPath 'backend/target/backend-0.1.0-SNAPSHOT.jar' -Destination $jar
    docker run -d --rm --name $run -p '127.0.0.1::5432' --env POSTGRES_DB --env POSTGRES_USER --env POSTGRES_PASSWORD --health-cmd 'pg_isready -h 127.0.0.1 -U admin_demo_runner -d mindreflect_admin_demo' --health-interval 1s --health-timeout 3s --health-retries 40 postgres:17 | Out-Null
    if ($LASTEXITCODE) { throw 'Disposable PostgreSQL did not start.' }
    $containerStarted = $true
    $deadline = (Get-Date).AddSeconds(50)
    do {
        $state = docker inspect --format '{{.State.Health.Status}}' $run
        if ($LASTEXITCODE) { throw 'Could not read PostgreSQL health.' }
        if ($state -eq 'healthy') { break }
        if ((Get-Date) -gt $deadline) { throw 'PostgreSQL startup timed out.' }
        Start-Sleep -Milliseconds 400
    } while ($true)

    $binding = docker port $run 5432/tcp
    if ($LASTEXITCODE -or $binding -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'PostgreSQL requires a loopback binding.' }
    $env:DB_PORT = $Matches[1]
    $backend = Start-Process -FilePath $JavaExecutable -ArgumentList @('-jar',('"{0}"' -f $jar),'--server.port=0','--server.address=127.0.0.1') -WorkingDirectory $work -WindowStyle Hidden -PassThru -RedirectStandardOutput $backendLog -RedirectStandardError $backendErrors
    $deadline = (Get-Date).AddSeconds(75)
    do {
        $backend.Refresh()
        if ($backend.HasExited) { throw 'Backend exited before becoming healthy.' }
        $started = Select-String -LiteralPath $backendLog -Pattern 'Tomcat started on port (\d+)' | Select-Object -Last 1
        if ($started) {
            $port = $started.Matches[0].Groups[1].Value
            try {
                $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/actuator/health" -TimeoutSec 2
                if ($health.status -eq 'UP') { break }
            } catch {}
        }
        if ((Get-Date) -gt $deadline) { throw 'Backend health timed out.' }
        Start-Sleep -Milliseconds 400
    } while ($true)
    $env:VITE_API_BASE_URL = "http://localhost:$port"

    $seed = Get-Content -Raw -LiteralPath 'scripts/seed-admin-demo.sql'
    $seed | docker exec -i $run psql -X -q -v ON_ERROR_STOP=1 -v mindreflect_demo_confirm=on -U admin_demo_runner -d mindreflect_admin_demo
    if ($LASTEXITCODE) { throw 'Could not seed the synthetic admin dataset.' }
    $seed | docker exec -i $run psql -X -q -v ON_ERROR_STOP=1 -v mindreflect_demo_confirm=on -U admin_demo_runner -d mindreflect_admin_demo
    if ($LASTEXITCODE) { throw 'Repeat seed failed.' }
    $benchmark = Get-Content -Raw -LiteralPath 'scripts/benchmark-admin-analytics.sql'
    $benchmark | docker exec -i $run psql -X -v ON_ERROR_STOP=1 -U admin_demo_runner -d mindreflect_admin_demo |
        Set-Content -LiteralPath (Join-Path $screens 'analytics-query-plans.txt') -Encoding utf8
    if ($LASTEXITCODE) { throw 'Synthetic query benchmark failed.' }

    $frontend = Start-Process -FilePath (Get-Command node.exe).Source -ArgumentList @('node_modules/vite/bin/vite.js','--host','127.0.0.1','--port','5176','--strictPort') -WorkingDirectory (Join-Path $repo 'frontend') -WindowStyle Hidden -PassThru -RedirectStandardOutput $frontendLog -RedirectStandardError $frontendErrors
    $deadline = (Get-Date).AddSeconds(45)
    do {
        $frontend.Refresh()
        if ($frontend.HasExited) { throw 'Vite exited before becoming ready.' }
        try {
            $page = Invoke-WebRequest -Uri 'http://127.0.0.1:5176/' -TimeoutSec 2 -UseBasicParsing
            if ($page.StatusCode -eq 200) { break }
        } catch {}
        if ((Get-Date) -gt $deadline) { throw 'Vite startup timed out.' }
        Start-Sleep -Milliseconds 400
    } while ($true)

    node.exe scripts/admin-browser-check.mjs $ChromeExecutable $env:VITE_API_BASE_URL $run $screens $AxeScript
    if ($LASTEXITCODE) { throw 'Chrome admin verification failed.' }

    if ($BaselineJar) {
        $oldJar = (Resolve-Path -LiteralPath $BaselineJar).Path
        $oldLog = Join-Path $work 'baseline.log'
        $oldErrors = Join-Path $work 'baseline-errors.log'
        $baseline = Start-Process -FilePath $JavaExecutable -ArgumentList @('-jar',('"{0}"' -f $oldJar),
            '--server.port=0','--server.address=127.0.0.1','--spring.flyway.enabled=false') -WorkingDirectory $work `
            -WindowStyle Hidden -PassThru -RedirectStandardOutput $oldLog -RedirectStandardError $oldErrors
        $deadline = (Get-Date).AddSeconds(75)
        do {
            if ($baseline.HasExited) { throw 'Baseline backend exited before becoming healthy.' }
            $started = Select-String -LiteralPath $oldLog -Pattern 'Tomcat started on port (\d+)' | Select-Object -Last 1
            if ($started) {
                $oldPort = $started.Matches[0].Groups[1].Value
                try {
                    $health = Invoke-RestMethod -Uri "http://127.0.0.1:$oldPort/actuator/health" -TimeoutSec 2
                    if ($health.status -eq 'UP') { break }
                } catch {}
            }
            if ((Get-Date) -gt $deadline) { throw 'Baseline backend health timed out.' }
            Start-Sleep -Milliseconds 400
        } while ($true)
        node.exe scripts/benchmark-http.mjs "http://127.0.0.1:$oldPort" "http://127.0.0.1:$port" $screens
        if ($LASTEXITCODE) { throw 'Local HTTP benchmark failed.' }
    }
    "Screenshots and query plans: $screens"
} catch {
    foreach ($log in @($backendLog,$backendErrors,$frontendLog,$frontendErrors)) {
        if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 10 }
    }
    "Any captured diagnostics are in $screens"
    throw
} finally {
    foreach ($process in @($frontend,$backend,$baseline)) {
        if ($null -ne $process -and -not $process.HasExited) {
            Stop-Process -Id $process.Id
            $process.WaitForExit(5000) | Out-Null
        }
    }
    if ($containerStarted) { docker stop --time 8 $run | Out-Null }
    foreach ($file in @($jar,$backendLog,$backendErrors,$frontendLog,$frontendErrors,$oldLog,$oldErrors)) {
        if ($file -and (Test-Path -LiteralPath $file)) { Remove-Item -LiteralPath $file }
    }
    if (-not (Get-ChildItem -LiteralPath $work)) { Remove-Item -LiteralPath $work }
}
