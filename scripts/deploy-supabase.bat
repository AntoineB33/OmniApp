@echo off
setlocal EnableDelayedExpansion

REM =====================================================================
REM  deploy-supabase.bat - apply the DB schema and deploy the Edge
REM  Function to Supabase with the CLI, so you never copy-paste SQL into
REM  the Dashboard SQL Editor again.
REM
REM    [1] supabase db push            - applies supabase/migrations/*.sql
REM    [2] supabase functions deploy   - deploys BOTH pause-cue Edge Functions
REM                                      (pause-cue = e1, the app's clean-lock report;
REM                                       pause-cue-cron = e2, the cron's dirty-kill backstop)
REM    [3] supabase db query           - applies supabase/pause-cue-setup.sql
REM                                      (pg_cron/pg_net + Vault secrets + cron job), with the secret
REM                                      service-role key injected from accounts.env. Skipped if unset.
REM
REM  Every statement is idempotent, so re-running is safe.
REM
REM  ONE-TIME setup (interactive, do these yourself first):
REM    supabase login                          (opens a browser to authorize)
REM    supabase link --project-ref <ref>       (<ref> = subdomain of your
REM                                             project URL; prompts for the DB
REM                                             password once and caches it)
REM  After that this script is non-interactive. Optionally put
REM  SUPABASE_DB_PASSWORD / SUPABASE_PROJECT_REF in scripts/accounts.env to
REM  let it link/push without prompting.
REM
REM  Step [3] needs SUPABASE_SERVICE_ROLE_KEY in accounts.env (secret; never
REM  committed); step [4] FCM_SERVICE_ACCOUNT_FILE. Only the iOS APNS_ secrets
REM  remain a manual `supabase secrets set`.
REM  Location: <project-root>\scripts\deploy-supabase.bat
REM =====================================================================

set "SCRIPT_DIR=%~dp0"
set "PROJECT_ROOT=%SCRIPT_DIR%.."

REM ---- Keep the window open on failure when double-clicked -----------
REM  Every error path below does `goto :fail`, which pauses so the error stays
REM  on screen long enough to read/copy. We only pause when the console would
REM  otherwise vanish, i.e. when this .bat is its own cmd /c command line
REM  (Explorer double-click). Launched from an existing terminal - or from
REM  another script / CI - the window stays anyway, so we exit straight away.
REM  Set OMNIAPP_NO_PAUSE=1 to force the non-pausing behavior.
REM  (substring test, NOT `echo !cmdcmdline! | find ...`: the left side of a pipe
REM   runs in a child cmd that has delayed expansion OFF, so !cmdcmdline! would
REM   stay literal there and the detection would never match.)
set "PAUSE_ON_FAIL="
set "OMNI_CMDLINE=!cmdcmdline!"
if defined OMNI_CMDLINE if not "!OMNI_CMDLINE:%~nx0=!"=="!OMNI_CMDLINE!" set "PAUSE_ON_FAIL=1"
if defined OMNIAPP_NO_PAUSE set "PAUSE_ON_FAIL="

REM ---- accounts.env is optional here (only for the two vars below) ----
if exist "%SCRIPT_DIR%accounts.env" call "%SCRIPT_DIR%internal\load-accounts-env.bat"

REM `call supabase ...` everywhere below: if PATH resolves supabase to a .cmd wrapper (e.g. an npm global
REM install), invoking it without `call` transfers control and the rest of this script silently never runs.
where supabase >nul 2>nul || (
  echo [x] The Supabase CLI is not on PATH.
  echo     Install/update it with update-supabase-cli.bat ^(npm global if npm is
  echo     available, else a standalone binary under %%LOCALAPPDATA%%\supabase\bin^),
  echo     then open a NEW terminal and run 'supabase login' + 'supabase link' once.
  goto :fail
)

set "REF="
if defined SUPABASE_PROJECT_REF set "REF=%SUPABASE_PROJECT_REF%"

REM ---- Link once if not already linked (harmless to re-run) -----------
if not exist "%PROJECT_ROOT%\supabase\.temp\project-ref" (
  echo [*] Not linked yet - linking...
  if not defined REF (
    echo [x] No link found and SUPABASE_PROJECT_REF is unset.
    echo     Run once:  supabase link --project-ref ^<ref^>
    goto :fail
  )
  if defined SUPABASE_DB_PASSWORD (
    call supabase link --project-ref "%REF%" --password "%SUPABASE_DB_PASSWORD%" || (echo [x] link failed.& goto :fail)
  ) else (
    call supabase link --project-ref "%REF%" || (echo [x] link failed.& goto :fail)
  )
)

REM ---- [1/3] Apply the schema (migrations) ---------------------------
echo [1/3] Applying DB migrations ^(supabase db push^)...
if defined SUPABASE_DB_PASSWORD (
  call supabase db push --workdir "%PROJECT_ROOT%" --password "%SUPABASE_DB_PASSWORD%"
) else (
  call supabase db push --workdir "%PROJECT_ROOT%"
)
if errorlevel 1 (echo [x] db push failed.& goto :fail)

REM ---- [2/3] Deploy the two pause-cue Edge Functions -----------------
REM  pause-cue      ("e1") - the app's own clean-lock report; DECIDES whether a data payload must be sent.
REM  pause-cue-cron ("e2") - the t_b cron's backstop for a phone that died without reporting; pushes directly.
REM  Both must be deployed: tick_pause_cues() calls e2 by name, and the app calls e1 by name.
echo [2/3] Deploying Edge Function 'pause-cue' ^(e1, clean lock^)...
call supabase functions deploy pause-cue --workdir "%PROJECT_ROOT%"
if errorlevel 1 (echo [x] functions deploy 'pause-cue' failed.& goto :fail)
echo [2/3] Deploying Edge Function 'pause-cue-cron' ^(e2, cron backstop^)...
call supabase functions deploy pause-cue-cron --workdir "%PROJECT_ROOT%"
if errorlevel 1 (echo [x] functions deploy 'pause-cue-cron' failed.& goto :fail)

REM ---- [3/3] Pause-cue project setup (extensions/GUCs/cron) ----------
REM Optional: needs the SECRET service-role key, kept only in accounts.env (never committed). Runs the
REM non-migration, project-level SQL (pg_cron/pg_net + the omni_* Vault secrets + the cron job) via `supabase db query`,
REM injecting the key from the environment. Skipped when the key is absent (the rest of sync works without it).
if defined SUPABASE_SERVICE_ROLE_KEY (
  echo [3/3] Applying pause-cue project setup ^(supabase/pause-cue-setup.sql^)...
  powershell -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT_DIR%internal\apply-pause-cue-setup.ps1"
  if errorlevel 1 (echo [x] pause-cue project setup failed.& goto :fail)
) else (
  echo [3/3] Skipping pause-cue project setup - SUPABASE_SERVICE_ROLE_KEY not set in accounts.env.
  echo       ^(It also schedules the daily clean-up jobs that keep the database under its limit:
  echo       set it - docs\SERVER_SETUP.md step 6.^)
)

REM ---- [4] The phone's push credential (optional) --------------------
REM  FCM_SERVICE_ACCOUNT_FILE in accounts.env names the Firebase service-account JSON; the secret is set
REM  from it the one way that works on Windows (internal\set-fcm-secret.ps1). Unset: left as it is.
if defined FCM_SERVICE_ACCOUNT_FILE (
  echo [4] Setting the phone's push credential ^(FCM_SERVICE_ACCOUNT^)...
  powershell -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT_DIR%internal\set-fcm-secret.ps1"
  if errorlevel 1 (echo [x] setting FCM_SERVICE_ACCOUNT failed.& goto :fail)
) else (
  echo [4] Skipping the phone's push credential - FCM_SERVICE_ACCOUNT_FILE not set in accounts.env.
  echo     ^(Without it the phone does not speak at the end of a break taken away from every screen:
  echo     docs\GETTING_STARTED.md step 5.^)
)

echo.
echo [OK] Supabase schema + Edge Functions deployed.

endlocal
exit /b 0

REM ---- Failure handler: keep the error readable -----------------------
:fail
echo.
echo ======================================================================
echo  [x] deploy-supabase.bat FAILED - the error is printed above.
echo      Nothing further was applied; re-run after fixing it (all steps
echo      are idempotent).
echo ======================================================================
if defined PAUSE_ON_FAIL (
  echo.
  echo  To copy the error: drag-select the text with the mouse, then press
  echo  Enter ^(console QuickEdit^) or Ctrl+Shift+C ^(Windows Terminal^).
  echo.
  pause
)
endlocal
exit /b 1
