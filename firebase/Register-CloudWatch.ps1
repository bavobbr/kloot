param([Parameter(Mandatory)][string]$Device, [Parameter(Mandatory)][string]$ExpectedSerial)
$ErrorActionPreference = 'Stop'
$dir = "$env:LOCALAPPDATA\Android\Kloot"
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = & $adb -s $Device shell getprop ro.serialno
if (!$serial -or $LASTEXITCODE -ne 0 -or $serial -cne $ExpectedSerial -or $serial -eq "unknown") { throw 'Unexpected device' }
$uid = & $adb -s $Device exec-out run-as dev.bavon.orbit cat files/cloud-uid.txt
if ($LASTEXITCODE -or $uid -cnotmatch '^[a-zA-Z0-9_-]{10,128}$') { throw 'Check Firebase anonymous sign-in on watch' }
$rules = (Get-Content "$PSScriptRoot\firestore.rules" -Raw).Replace('PAIRED_WATCH_UID',$uid)
[IO.File]::WriteAllText("$dir\cloud-uid.txt",$uid,[Text.Encoding]::ASCII)
[IO.File]::WriteAllText("$dir\firestore.rules",$rules,[Text.Encoding]::ASCII)
Write-Output 'Enrolled watch UID locally. Publish the scoped rules in the dedicated Firebase project, then reopen Kloot.'
