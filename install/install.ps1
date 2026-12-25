param([string]$Device,[string]$Name=$env:COMPUTERNAME,[string]$Project,[switch]$Check,[switch]$Service,[switch]$JavaClient)
$ErrorActionPreference='Stop'
$dir="$env:LOCALAPPDATA\Android\Kloot"
$bin="$env:LOCALAPPDATA\Android\jdk-21\bin\java.exe"
if (!(Test-Path $bin)) { $bin=(Get-Command java.exe).Source }
$env:PATH="$env:LOCALAPPDATA\Android\Sdk\platform-tools;$env:PATH"
function Invoke-KlootClient {
    & $bin -jar "$PSScriptRoot\kloot.jar" @args
    if ($LASTEXITCODE) { throw 'Kloot setup stopped' }
}
Invoke-KlootClient --self-test
if ($Check) { return }
New-Item $dir -ItemType Directory -Force | Out-Null
$gc="$env:LOCALAPPDATA\Google\Cloud SDK\google-cloud-sdk\bin\gcloud.cmd"
if (!(Test-Path $gc)) { $gc=(Get-Command gcloud.cmd).Source }
[IO.File]::WriteAllText("$dir\gcloud.path",$gc)
if ($Device) {
    Invoke-KlootClient --pair $Device $Name $Project
    Start-Sleep -Seconds 5
} elseif (!(Test-Path "$dir\client.properties")) { throw 'Supply -Device, -Name and -Project' }
Write-Host 'Tap either reply on the Kloot theme test to activate.'
Invoke-KlootClient --test
New-Item "$dir\app" -ItemType Directory -Force | Out-Null
Copy-Item "$PSScriptRoot\lib","$PSScriptRoot\kloot.jar" "$dir\app" -Recurse -Force
& $bin -jar "$dir\app\kloot.jar" --install
if ($LASTEXITCODE) { throw 'Hook installation failed' }
if ($Service) {
    & "$PSScriptRoot\service\start.ps1" -JavaClient:$JavaClient
    if ($JavaClient) { Invoke-KlootClient --install-java-service }
    else { Invoke-KlootClient --install-service }
}
