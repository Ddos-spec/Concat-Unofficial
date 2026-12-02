param([Parameter(Mandatory=$true)][string]$Directory,
      [Parameter(Mandatory=$true)][ValidateSet('x64', 'ARM64')][string]$Architecture)
$ErrorActionPreference = 'Stop'
$dll = Join-Path $Directory 'onnxruntime.dll'
if (-not (Test-Path $dll)) { throw "Missing runtime: $dll" }
$dumpbin = & "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -find 'VC\Tools\MSVC\**\bin\Host*\*\dumpbin.exe' | Select-Object -First 1
if (-not $dumpbin) { throw 'dumpbin.exe not found via vswhere' }
$libExe = Join-Path (Split-Path $dumpbin) 'lib.exe'
if (-not (Test-Path $libExe)) { throw 'lib.exe not found next to dumpbin' }
$exports = & $dumpbin /exports $dll | ForEach-Object {
  if ($_ -match '^\s*\d+\s+[0-9A-Fa-f]+\s+[0-9A-Fa-f]+\s+(\S+)') { $Matches[1] }
}
if ($LASTEXITCODE -ne 0 -or -not ($exports -contains 'OrtGetApiBase')) { throw 'Could not read ORT exports' }
$definition = Join-Path $Directory 'onnxruntime.def'
$library = Join-Path $Directory 'onnxruntime.lib'
@('LIBRARY onnxruntime', 'EXPORTS') + $exports | Set-Content $definition -Encoding Ascii
& $libExe "/def:$definition" "/out:$library" "/machine:$Architecture"
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $library)) { throw 'Could not generate ORT import library' }
