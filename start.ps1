#requires -Version 5.1
[CmdletBinding()]
param(
    [ValidateSet('start','stop','status','configure','doctor','inbox')][string]$Action='start',
    [int]$HttpPort=0,
    [int]$AuthPort=0,
    [string]$ModelRoot=''
)
$ErrorActionPreference='Stop'
$pythonCommand=$null
$pythonPrefix=@()
foreach ($candidate in @('python3.11','python','python3','py')) {
    $found=Get-Command $candidate -ErrorAction SilentlyContinue
    if (-not $found) { continue }
    $prefix=@()
    if ($candidate -eq 'py') { $prefix=@('-3.11') }
    $probeArgs=@($prefix)+@('-c','import sys; sys.exit(0 if sys.version_info[:2] == (3,11) else 1)')
    $savedPreference=$ErrorActionPreference
    $ErrorActionPreference='SilentlyContinue'
    & $found.Source @probeArgs 2>$null
    $probeExit=$LASTEXITCODE
    $ErrorActionPreference=$savedPreference
    if ($probeExit -eq 0) { $pythonCommand=$found.Source; $pythonPrefix=$prefix; break }
}
if (-not $pythonCommand) { Write-Error 'FAILED: Python 3.11 and Docker Compose v2 are required. See docs/STARTUP_GUIDE.md.'; exit 1 }
$driverArgs=@((Join-Path $PSScriptRoot 'tools/primary.py'),$Action)
if ($HttpPort) { $driverArgs+=@('--http-port',"$HttpPort") }
if ($AuthPort) { $driverArgs+=@('--auth-port',"$AuthPort") }
if ($ModelRoot) { $driverArgs+=@('--model-root',$ModelRoot) }
& $pythonCommand @pythonPrefix @driverArgs
exit $LASTEXITCODE
