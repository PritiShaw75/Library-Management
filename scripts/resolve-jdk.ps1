function Resolve-JdkTool {
    param([Parameter(Mandatory = $true)][string]$ToolName)
    if ($env:JAVA_HOME) {
        $fromHome = Join-Path $env:JAVA_HOME "bin\$ToolName.exe"
        if (Test-Path $fromHome) {
            return $fromHome
        }
    }
    $roots = @(
        "C:\Program Files\Java",
        "C:\Program Files\Eclipse Adoptium",
        "C:\Program Files\Microsoft",
        "C:\Program Files\Amazon Corretto",
        "C:\Program Files\Zulu",
        "C:\Program Files\BellSoft",
        "C:\Program Files\Semeru"
    )
    foreach ($root in $roots) {
        if (Test-Path $root) {
            $dirs = Get-ChildItem -Path $root -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending
            foreach ($dir in $dirs) {
                $candidate = Join-Path $dir.FullName "bin\$ToolName.exe"
                if (Test-Path $candidate) {
                    return $candidate
                }
            }
        }
    }
    $cmd = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }
    throw "Could not locate $ToolName. Install JDK 17+ or set JAVA_HOME."
}
