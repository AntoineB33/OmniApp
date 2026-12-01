# Getting started: from the git URL to the phone saying "your pause is over"

User 2026-12-01: *"Tell me the thinking process and actions (click where, hover over what…) of a new user that just has
the git url of the project and wants to create an account, define two tasks and use the scheduler on the desktop and
vocal messages on the phone when the screen breaks are done."*

The walk below is that user's, on Windows with an Android phone. Each step: what they think, then what they do. The
notes marked *Fixed 2026-12-01* are where the walk used to stumble.

**What it takes:** about an hour the first time, most of it waiting for builds. Free accounts on
[Supabase](https://supabase.com/) (the server) and [Firebase](https://console.firebase.google.com/) (the phone's push).
The app itself needs neither: without them it works on one device, and the desktop still speaks its own cues.

## 1. Get the code and a server

*"An app that syncs a phone and a computer needs a server. The README says I run my own."*

1. Install Git, a JDK 17+ (21 recommended), Node.js LTS, and the Android SDK (Android Studio installs it).
2. `git clone <the git URL>`, `cd OmniApp`.
3. Follow [`SERVER_SETUP.md`](SERVER_SETUP.md) steps 2–7: a free Supabase project, two authentication switches,
   the Supabase CLI, `scripts\accounts.env`, then `scripts\deploy-supabase.bat`.

*"In `accounts.env` I put my project's URL and public key once."* Step 6 has them write `SUPABASE_URL` and
`SUPABASE_ANON_KEY` there.

*Fixed 2026-12-01:* the server was typed **on each device's Settings page** — a URL and a ~200-character key, on the
phone too, with a restart, and *before* the device's first sync (a device that started on the built-in server kept its
account there). Now the build reads `scripts\accounts.env`: every app built from this checkout, desktop and phone,
starts on that server, nothing typed. The Settings page's **Server** says which: *"The server built into the app:
https://<ref>.supabase.co"*.

## 2. Start the desktop app

*"Run it."*

```powershell
.\gradlew :desktopApp:run
```

The first build takes several minutes. The app opens on the **Task Scheduler** page, an empty tree, already on a
**guest account** of your server (no sign-up screen: *"it just works?"* — yes, the account exists, it only has no
password yet).

## 3. Create an account

*"To get the same data on my phone I need an account with a password. Where are accounts? Probably in settings."*

1. Click the **page button at the top-left corner** (it reads *Task Scheduler*). Pick **Settings**.
2. The left-side menu now holds **Online**. Click it: the **Online** window says *Guest*.
3. Type a user name (or an email) in **Email or user name**, a password (6+ characters), click **Create account**.
   The status turns *☁ Synced*. Your guest account *became* this account: nothing you did before is lost.

*Fixed 2026-12-01:* the field read **Email** and refused a plain user name, while `SERVER_SETUP.md` and the scripts
said a user name works (`alice` is `alice@omniapp.local` to the server). The field takes both now — the one mapping,
`usernameToEmail`, the scripts' too.

## 4. Define two tasks

*"Back to the scheduler. Where is my list?"*

1. Top-left page button → **Task Scheduler**. In the left-side menu, click **Task trees**: a window with an empty row.
2. **Click the empty row and type** `Job hunting`, **Enter**. A new empty row appears below: type `Spanish`, **Enter**.
   (Or the left-side menu's **New task**, then its **Name** field.)
3. *"Job hunting matters more."* Each row shows a percentage at its right (50 % / 50 %). **Click the percentage** of
   Job hunting: its weights open in a pop-up. Set its weight to 2 (Spanish stays 1): 67 % / 33 %.
4. *"I don't want ten-minute scraps."* Right-click **Job hunting** › **edit task** › **How long it takes** ›
   **Minimum time**: 45 min is the default; change it if you like.

## 5. Let the scheduler plan, and the breaks run

*"Now how do I schedule?"* You don't: open the left-side menu's **Calendar**. The week is already filled — Job hunting
and Spanish blocks in proportion, a 20-second look-away every 20 minutes, a 5-minute pose every hour and a 15-minute
pose every two hours. It re-plans by itself when you change a task.

*"Will it talk to me?"* The left-side menu's **Voice** and **Notifications** switches are on. At each break the
desktop notifies and speaks (*"Look 20 feet away"*); when a task switch is due it says which.

## 6. The phone

*"Now the phone should tell me when a break I took away from the screens is over."*

**Once, on the computer** (the push the phone is woken by):

1. [Firebase console](https://console.firebase.google.com/) → **Add project** → **Add app** › Android, package
   `org.example.project`. Download `google-services.json` and **replace** `androidApp\google-services.json` with it
   (the one in the repository is the OmniApp project's; your server cannot push to it). Do not commit it.
2. Firebase **Project settings** › **Service accounts** › **Generate new private key**. Save the file as
   `scripts\firebase-service-account.json` (git ignores it), and in `scripts\accounts.env` add
   `FCM_SERVICE_ACCOUNT_FILE=firebase-service-account.json`.
3. Run `scripts\deploy-supabase.bat` again: its step **[4]** sets that key on your server.

*Fixed 2026-12-01:* the key was set by hand with `supabase secrets set FCM_SERVICE_ACCOUNT="$(cat …)"`, which on
Windows stores the literal text `$(cat …)`: nothing complained, and the phone simply stayed silent. Step [4] does it
the one way that works, and refuses a file that is not a service-account key (`google-services.json` is not one).

**On the phone:**

1. Turn on USB debugging (Settings › About › tap *Build number* 7 times; Developer options › **USB debugging**), plug
   it in, accept the prompt.
2. `.\gradlew tryAndroid` installs and starts the app — already on your server.
3. Accept **notifications** when asked, and the battery-optimization exemption (it keeps the app's background service
   alive). On Android 12 only: Settings › Apps › OmniApp › **Alarms & reminders** on.
4. Top-left page button › **Settings** › **Online** › type the same user name and password › **Already have an
   account? Sign in**. Your two tasks and their calendar appear.

## 7. Take a break away from every screen

*"The 5-minute pose is due: the desktop says so. I get up."*

1. **Lock the computer** (`Win+L`) and **lock the phone**. Locking is what says "nobody is at any screen": the desktop
   reports it at once, and the server arms a cue on the phone for the end of the break.
2. Five minutes later the phone speaks: *"Your pause is over. You can resume your work."* — even with the app swiped
   away.
3. Come back, unlock: the calendar shows the pose taken where you took it.

If you come back early (unlock a device before the end), the cue is cancelled. Pressing **Sleep / Work** for the night
stops cues until morning. Nothing spoken? [`PAUSE_CUE_DELIVERY.md`](PAUSE_CUE_DELIVERY.md) § *Testing A* checks each
link of the chain, and `scripts\collect-diagnostics.bat` prints both devices' logs.

## Still rough, not fixed yet

- **The account is under Settings**, behind the page button: a new user looks for "account" in the scheduler's menu
  first (user rule 2026-11-04 moved Online there).
- **`google-services.json` is replaced in place**, so git shows it changed; the Android build reads it from
  `androidApp\` only.
- **Firebase is needed for the phone's cue at all**: a phone with the app in front still speaks its own cues without
  it, but the end of a break taken away from every screen is a server push.
