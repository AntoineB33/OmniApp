# =====================================================================
#  set-fcm-secret.ps1 - set the Edge Functions' FCM_SERVICE_ACCOUNT secret from
#  the Firebase service-account JSON named by FCM_SERVICE_ACCOUNT_FILE in
#  scripts/accounts.env (exported by deploy-supabase.bat).
#
#  Why a script: on Windows, `supabase secrets set FCM_SERVICE_ACCOUNT="$(cat f.json)"`
#  stores the literal text "$(cat f.json)" (neither cmd nor PowerShell expands it),
#  and the phone's pause-end voice cue then fails silently at the push
#  (docs/PAUSE_CUE_DELIVERY.md Step 2). A secret's value may not span lines, so the
#  JSON is flattened, written to a temporary env file, and the file deleted.
#  Location: <project-root>\scripts\internal\set-fcm-secret.ps1
# =====================================================================
$ErrorActionPreference = 'Stop'

$scriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = (Resolve-Path (Join-Path $scriptDir '..\..')).Path

$file = $env:FCM_SERVICE_ACCOUNT_FILE
if ([string]::IsNullOrWhiteSpace($file)) { Write-Error 'FCM_SERVICE_ACCOUNT_FILE is not set.'; exit 1 }
# A relative path is read from the scripts folder, where accounts.env is.
if (-not [IO.Path]::IsPathRooted($file)) { $file = Join-Path (Join-Path $projectRoot 'scripts') $file }
if (-not (Test-Path -LiteralPath $file)) { Write-Error "FCM_SERVICE_ACCOUNT_FILE: no file at $file"; exit 1 }

$one = ((Get-Content -Raw -LiteralPath $file) -replace "\r?\n", "").Trim()
try { $parsed = $one | ConvertFrom-Json } catch { Write-Error "$file is not JSON: $_"; exit 1 }
if ($parsed.type -ne 'service_account' -or -not $parsed.private_key) {
    Write-Error ("$file is not a Firebase service-account key (Firebase console > Project settings > " +
                 'Service accounts > Generate new private key). google-services.json is a different file.')
    exit 1
}

$envFile = Join-Path $env:TEMP ("omniapp-fcm-" + [guid]::NewGuid().ToString('N') + '.env')
try {
    [IO.File]::WriteAllText($envFile, "FCM_SERVICE_ACCOUNT=$one", (New-Object Text.UTF8Encoding $false))
    & supabase secrets set --env-file $envFile --workdir $projectRoot
    if ($LASTEXITCODE -ne 0) { Write-Error 'supabase secrets set failed.'; exit 1 }
} finally {
    Remove-Item -LiteralPath $envFile -Force -ErrorAction SilentlyContinue
}
Write-Host "      FCM_SERVICE_ACCOUNT set from $file (project $($parsed.project_id))."
exit 0
