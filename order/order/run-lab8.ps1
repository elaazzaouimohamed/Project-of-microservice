$ErrorActionPreference = 'Stop'
$previous = @{}
foreach ($key in 'DB_PASSWORD','DB_USER','DB_URL','SPRING_PROFILES_ACTIVE','JAVA_HOME') {
    $previous[$key] = [Environment]::GetEnvironmentVariable($key)
}
Push-Location $PSScriptRoot
try {
    $settings = docker inspect orders-lab8-postgres-1 --format '{{json .Config.Env}}' | ConvertFrom-Json
    if ($LASTEXITCODE) { throw 'Start PostgreSQL with compose.lab8.yaml first.' }
    $env:DB_PASSWORD = ($settings | Where-Object { $_ -like 'POSTGRES_PASSWORD=*' }).Substring(18)
    $env:DB_USER = 'orders_lab'
    $env:DB_URL = 'jdbc:postgresql://localhost:55432/orders_db'
    $env:SPRING_PROFILES_ACTIVE = 'lab,postgres'
    if (Test-Path 'C:\Program Files\Java\jdk-26.0.1') {
        $env:JAVA_HOME = 'C:\Program Files\Java\jdk-26.0.1'
    }
    .\mvnw.cmd clean spring-boot:run
} finally {
    foreach ($key in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($key, $previous[$key])
    }
    Pop-Location
}
