param(
    [string]$BaseDir = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

. (Join-Path $PSScriptRoot "resolve-jdk.ps1")

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$OutMain = Join-Path $ProjectRoot "out\main"
if (-not (Test-Path $OutMain)) {
    & (Join-Path $PSScriptRoot "build.ps1")
}

$JavaExe = Resolve-JdkTool -ToolName "java"
if ($BaseDir) {
    & $JavaExe -cp $OutMain com.library.app.Main --cli --base-dir $BaseDir
}
else {
    & $JavaExe -cp $OutMain com.library.app.Main --cli --base-dir $ProjectRoot
}
exit $LASTEXITCODE
