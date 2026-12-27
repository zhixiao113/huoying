[CmdletBinding()]
param(
    [ValidateSet('lite', 'full', 'backend', 'all')]
    [string] $Target = 'all',
    [string] $LocalRepo
)

$ErrorActionPreference = 'Stop'
$previousTemp = $env:TEMP
$previousTmp = $env:TMP
Push-Location -LiteralPath $PSScriptRoot
try {
    $work = Join-Path $PSScriptRoot '.local'
    $scratch = New-Item -ItemType Directory -Path (Join-Path $work 'tmp') -Force
    $env:TEMP = $scratch.FullName
    $env:TMP = $scratch.FullName
    $options = @('--offline', '--gradle-user-home', (Join-Path $work 'gradle'), '--console', 'plain')
    if ($LocalRepo) {
        $repo = (Resolve-Path -LiteralPath $LocalRepo).Path.Replace('\', '/')
        $options += "-PlocalRepo=$repo"
    }
    $tasks = @(':timer-core:test', ':game-huoying:test', ':android-capture:test')
    if ($Target -in 'all','lite','full') { $tasks += ':timer-cli:test' }
    if ($Target -in 'all','full') { $tasks += ':automation-core:test' }
    foreach ($module in 'lite','full','backend') {
        if ($Target -eq 'all' -or $Target -eq $module) {
            $tasks += @(":${module}:check", ":${module}:installDist", ":${module}:distZip")
        }
    }
    & gradle @options @tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle exited with $LASTEXITCODE" }
} finally {
    Pop-Location
    $env:TEMP = $previousTemp
    $env:TMP = $previousTmp
}
