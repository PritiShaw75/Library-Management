param(
    [string]$Version = "1.0.0"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot "test.ps1")

$DistRoot = Join-Path $ProjectRoot "dist"
$PackageName = "LibraBooks-v$Version"
$StageDir = Join-Path $DistRoot $PackageName
$ZipPath = Join-Path $DistRoot "$PackageName.zip"
$HashPath = Join-Path $DistRoot "$PackageName.zip.sha256"

if (Test-Path $StageDir) {
    Remove-Item -Path $StageDir -Recurse -Force
}
if (Test-Path $ZipPath) {
    Remove-Item -Path $ZipPath -Force
}
if (Test-Path $HashPath) {
    Remove-Item -Path $HashPath -Force
}

New-Item -ItemType Directory -Path $StageDir -Force | Out-Null

# Copy clean source, compiled main runtime, launch scripts, and docs (never local data/logs/exports)
Copy-Item -Path (Join-Path $ProjectRoot "src") -Destination (Join-Path $StageDir "src") -Recurse -Force
New-Item -ItemType Directory -Path (Join-Path $StageDir "out") -Force | Out-Null
Copy-Item -Path (Join-Path $ProjectRoot "out\main") -Destination (Join-Path $StageDir "out\main") -Recurse -Force
Copy-Item -Path (Join-Path $ProjectRoot "scripts") -Destination (Join-Path $StageDir "scripts") -Recurse -Force

$RootFiles = @(
    "start.bat",
    "start-web.bat",
    "run.bat",
    "start.sh",
    "start-web.sh",
    "README.md",
    "LICENSE.txt",
    "TRANSFER_INSTRUCTIONS.txt",
    ".gitignore"
)
foreach ($file in $RootFiles) {
    $srcPath = Join-Path $ProjectRoot $file
    if (Test-Path $srcPath) {
        Copy-Item -Path $srcPath -Destination (Join-Path $StageDir $file) -Force
    }
}

# Normalize .sh launchers to LF line endings without BOM for macOS/Linux compatibility
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
foreach ($shName in @("start.sh", "start-web.sh")) {
    $stagedSh = Join-Path $StageDir $shName
    if (Test-Path $stagedSh) {
        $text = [System.IO.File]::ReadAllText($stagedSh).Replace("`r`n", "`n")
        [System.IO.File]::WriteAllText($stagedSh, $text, $Utf8NoBom)
    }
}

Compress-Archive -Path $StageDir -DestinationPath $ZipPath -Force
$HashHex = (Get-FileHash -Path $ZipPath -Algorithm SHA256).Hash.ToLowerInvariant()
[System.IO.File]::WriteAllText($HashPath, "$HashHex  $PackageName.zip`n", $Utf8NoBom)

Write-Output "[OK] Clean customer release staged at: $StageDir"
Write-Output "[OK] Transfer archive ready: $ZipPath"
Write-Output "[OK] SHA-256 checksum file: $HashPath ($HashHex)"
