param([switch]$JavaClient)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$dir="$env:LOCALAPPDATA\Android\Kloot\service"
$java="$env:LOCALAPPDATA\Android\jdk-21\bin\javaw.exe"
if (!(Test-Path $java)) { $java=(Get-Command javaw.exe).Source }
$name='Kloot Watch Relay'
if (!(Test-Path "$env:LOCALAPPDATA\Android\Kloot\client.properties") -or !(Test-Path "$root\kloot.jar")) {throw 'Install and pair Kloot first'}
New-Item -ItemType Directory -Force $dir | Out-Null
$existing=Get-ScheduledTask -TaskName $name -ErrorAction SilentlyContinue
if ($existing) {
    if ($existing.Actions.Arguments -ne "-jar `"$dir\kloot.jar`" --service") { throw 'Task name already in use' }
    Stop-ScheduledTask -TaskName $name
    Start-Sleep -Seconds 2
}
Copy-Item "$root\lib","$root\kloot.jar" $dir -Recurse -Force
Copy-Item "$PSScriptRoot\bin\kloot-windows" "$dir\kloot-hook.exe" -Force
$user=[Security.Principal.WindowsIdentity]::GetCurrent().Name
$action=New-ScheduledTaskAction -Execute $java -Argument "-jar `"$dir\kloot.jar`" --service" -WorkingDirectory $dir
$trigger=New-ScheduledTaskTrigger -AtLogOn -User $user
$principal=New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
$settings=New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -MultipleInstances IgnoreNew
Register-ScheduledTask -TaskName $name -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName $name
for ($i=0;$i -lt 30;$i++) {
    Start-Sleep -Milliseconds 500
    if ($JavaClient) {
        $health = & (Join-Path (Split-Path $java) 'java.exe') -jar "$dir\kloot.jar" --ipc-status 2>$null
    } else {
        $health = & "$dir\kloot-hook.exe" --status
    }
    if ($health -match '^pid=') {Write-Output $health; return}
}
throw 'Worker did not respond'
