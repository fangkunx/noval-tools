param(
    [string]$Version = "1.0.0"
)

$ErrorActionPreference = "Stop"

$gateway = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $gateway "target\gateway-$Version.jar"
if (-not (Test-Path $jar)) {
    throw "Jar not found: $jar. Run: mvn -pl gateway -am package -DskipTests"
}

$name = "noval-gateway-$Version-win64"
$build = Join-Path $gateway "build"
$stage = Join-Path $build $name

if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Path $stage -Force | Out-Null

Copy-Item (Join-Path $PSScriptRoot "*") $stage -Recurse -Force
Remove-Item (Join-Path $stage "package.ps1") -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $stage "package.bat") -Force -ErrorAction SilentlyContinue

New-Item -ItemType Directory -Path (Join-Path $stage "app")  -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $stage "data") -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $stage "logs") -Force | Out-Null
Copy-Item $jar (Join-Path $stage "app\gateway.jar") -Force

$zip = Join-Path $build "$name.zip"
if (Test-Path $zip) { Remove-Item $zip -Force }
Compress-Archive -Path $stage -DestinationPath $zip -CompressionLevel Optimal

$hash = Get-FileHash $zip -Algorithm SHA256
"$($hash.Hash)  $name.zip" | Set-Content -Path "$zip.sha256" -Encoding ASCII

Write-Host "Stage : $stage"
Write-Host "Zip   : $zip"
Write-Host "SHA256: $($hash.Hash)"
