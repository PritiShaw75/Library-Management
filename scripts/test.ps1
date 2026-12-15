Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

. (Join-Path $PSScriptRoot "resolve-jdk.ps1")

$ProjectRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot "build.ps1")

$JavaExe = Resolve-JdkTool -ToolName "java"
$OutMain = Join-Path $ProjectRoot "out\main"
$OutTest = Join-Path $ProjectRoot "out\test"
$Classpath = "$OutMain;$OutTest"

Write-Output "[INFO] Running automated test suite..."
& $JavaExe -cp $Classpath com.library.test.TestSuiteRunner
if ($LASTEXITCODE -ne 0) {
    throw "Test suite failed with exit code $LASTEXITCODE"
}
Write-Output "[OK] All tests passed."
