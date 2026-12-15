param(
    [string]$BaseDir = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

. (Join-Path $PSScriptRoot "resolve-jdk.ps1")

$ProjectRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot "test.ps1")

$JavaExe = Resolve-JdkTool -ToolName "java"
$OutMain = Join-Path $ProjectRoot "out\main"
$TargetDir = if ($BaseDir) { $BaseDir } else { $ProjectRoot }

Write-Output "[INFO] Starting Library Management System..."
& $JavaExe -cp $OutMain com.library.app.Main --cli --base-dir $TargetDir
exit $LASTEXITCODE
