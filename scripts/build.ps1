Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

. (Join-Path $PSScriptRoot "resolve-jdk.ps1")

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$SrcMain = Join-Path $ProjectRoot "src\main\java"
$ResMain = Join-Path $ProjectRoot "src\main\resources"
$SrcTest = Join-Path $ProjectRoot "src\test\java"
$OutMain = Join-Path $ProjectRoot "out\main"
$OutTest = Join-Path $ProjectRoot "out\test"

$JavacExe = Resolve-JdkTool -ToolName "javac"
Write-Output "[INFO] Using javac: $JavacExe"

if (Test-Path $OutMain) {
    Remove-Item -Path $OutMain -Recurse -Force
}
New-Item -ItemType Directory -Path $OutMain -Force | Out-Null

$MainSources = @(Get-ChildItem -Path $SrcMain -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
if ($MainSources.Count -eq 0) {
    throw "No main Java source files found under $SrcMain"
}

$MainArgFile = Join-Path $OutMain "sources.txt"
$MainSources | Set-Content -Path $MainArgFile -Encoding ASCII

& $JavacExe -encoding UTF-8 -Xlint:all -Werror -d $OutMain "@$MainArgFile"
$ExitCode = $LASTEXITCODE
Remove-Item -Path $MainArgFile -Force -ErrorAction SilentlyContinue
if ($ExitCode -ne 0) {
    throw "Main compilation failed with exit code $ExitCode"
}
if (Test-Path $ResMain) {
    Copy-Item -Path (Join-Path $ResMain "*") -Destination $OutMain -Recurse -Force
}
Write-Output "[OK] Compiled $($MainSources.Count) main source files to $OutMain"

if (Test-Path $SrcTest) {
    $TestSources = @(Get-ChildItem -Path $SrcTest -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
    if ($TestSources.Count -gt 0) {
        if (Test-Path $OutTest) {
            Remove-Item -Path $OutTest -Recurse -Force
        }
        New-Item -ItemType Directory -Path $OutTest -Force | Out-Null

        $TestArgFile = Join-Path $OutTest "test-sources.txt"
        $TestSources | Set-Content -Path $TestArgFile -Encoding ASCII

        & $JavacExe -encoding UTF-8 -Xlint:all -Werror -cp $OutMain -d $OutTest "@$TestArgFile"
        $TestExitCode = $LASTEXITCODE
        Remove-Item -Path $TestArgFile -Force -ErrorAction SilentlyContinue
        if ($TestExitCode -ne 0) {
            throw "Test compilation failed with exit code $TestExitCode"
        }
        Write-Output "[OK] Compiled $($TestSources.Count) test source files to $OutTest"
    }
}
