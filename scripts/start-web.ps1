param(
    [int]$Port = 8080,
    [string]$BaseDir = "",
    [switch]$OpenBrowser
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

. (Join-Path $PSScriptRoot "resolve-jdk.ps1")

$ProjectRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot "test.ps1")

$JavaExe = Resolve-JdkTool -ToolName "java"
$OutMain = Join-Path $ProjectRoot "out\main"
$TargetDir = if ($BaseDir) { $BaseDir } else { $ProjectRoot }

$JavaArgs = @("-cp", $OutMain, "com.library.app.Main", "--web", "--port", "$Port", "--base-dir", $TargetDir)
if ($OpenBrowser) {
    $JavaArgs += "--open"
}

Write-Output "[INFO] Starting LibraBooks Web Portal on http://127.0.0.1:$Port ..."
& $JavaExe @JavaArgs
exit $LASTEXITCODE
