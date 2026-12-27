# Dot-source this script so the current terminal can use the workspace Go SDK:
# . ./scripts/enable-go.ps1
$workspaceGoBin = Join-Path $PSScriptRoot '../.appdata/toolchains/go/bin'
$workspaceGoExe = Join-Path $workspaceGoBin 'go.exe'
if (Test-Path -LiteralPath $workspaceGoExe) {
    $workspaceGoBin = (Resolve-Path -LiteralPath $workspaceGoBin).Path
    if (($env:Path -split ';') -notcontains $workspaceGoBin) {
        $env:Path = $workspaceGoBin + ';' + $env:Path
    }
} elseif (-not (Get-Command go -ErrorAction SilentlyContinue)) {
    throw 'Go SDK not found. Install Go 1.24+ or place it in .appdata/toolchains/go.'
}
go version
if ($LASTEXITCODE -ne 0) { throw 'Go SDK could not start.' }
