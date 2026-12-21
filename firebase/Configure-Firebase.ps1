param([Parameter(Mandatory)][string]$ConfigPath)
# Import the Android app configuration, never a service account file.
$ErrorActionPreference = 'Stop'
$file = Get-Content -LiteralPath $ConfigPath -Raw | ConvertFrom-Json
$clients = @($file.client | Where-Object { $_.client_info.android_client_info.package_name -ceq 'dev.bavon.orbit' })
if ($clients.Count -ne 1 -or $file.private_key) { throw 'Expected Kloot Android google-services.json' }
$client = $clients[0]
$settings = [ordered]@{
    google_app_id = $client.client_info.mobilesdk_app_id
    google_api_key = $client.api_key[0].current_key
    project_id = $file.project_info.project_id
    gcm_defaultSenderId = $file.project_info.project_number
}
$lines = foreach ($name in $settings.Keys) {
    $value = [string]$settings[$name]
    if ($value -notmatch '^[A-Za-z0-9_:-]+$') { throw "Invalid $name" }
    "$name=$value"
}
$dir = "$env:LOCALAPPDATA\Android\Kloot"
[IO.Directory]::CreateDirectory($dir) | Out-Null
if (Test-Path "$dir\cloud.enabled") { throw 'Disable the existing cloud link before changing its project.' }
[IO.File]::WriteAllLines("$dir\firebase.properties", [string[]]$lines, [Text.Encoding]::ASCII)
Write-Output 'Android configuration saved. Rebuild and install Kloot.'
