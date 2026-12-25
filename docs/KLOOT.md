# Kloot for Windows and Ubuntu

The same Java 21 client handles Claude Code questions, Bash and PowerShell requests, and notification dismissal on both systems. Keep the entire extracted folder together. The JAR loads its dependencies from lib. This package contains no Firebase credentials.

Question notifications show the question and, for simple questions, the answer labels. Anyone who can see that preview and apps with notification access may read it. Command alerts say **Review a command** and omit the command, shell, folder and computer. Unlock to answer. Use **Review** or **Open app** for details.

## Screenshots on the watch

Open Kloot, scroll to **Settings**, turn on **Allow screenshots** and tap **Done**. You can also reach Settings below the actions on a pending request. The switch is off by default. It takes effect immediately and stays set on this watch across restarts.

While enabled, screenshots and screen recordings can include real questions, commands and project details. Turn it off again after capturing a safe example. This setting applies to the app window only. Notification previews and the unlock requirement for replies stay unchanged.

## Reply windows

Edit the plain-text file for each computer. Kloot reads it for every new request. No restart is required for edits. Requests already sent keep their original deadline.

- Windows uses `%LOCALAPPDATA%\Android\Kloot\timeouts.properties`
- Ubuntu uses `~/.config/kloot/timeouts.properties`

```properties
questionMinutes=15
commandMinutes=5
```

Use whole minutes from 1 through 30. A missing setting uses its default. An invalid duration leaves that request on the computer. The timer starts just before sending, so delivery time counts. Answering on the computer can dismiss the alert early when Claude reports completion. A command may have to finish first. If time runs out, continue in Claude Code.

Upgrade the watch, desktop JARs and native launchers together. Run `java -jar kloot.jar --install-service` after updating a service installation to refresh the Claude hook timeout. Start fresh Claude Code sessions to load the updated hooks.

## Choosing an answer

Expand a simple question and tap a button to answer immediately. A star (★) marks a recommendation. Two choices leave space for **On laptop**. With three, use **Open app** to defer or see the descriptions and computer name. Apps with notification access may see the labels and invoke notification actions while the device is unlocked.

Direct actions require API 31 or newer, two or three distinct labels of at most 20 characters, a question of at most 120 characters and included descriptions of at most 80 characters each. Labels that conflict with system actions stay in the app.

For longer questions, tap **Review** and scroll through all listed answers in Claude’s order. Green buttons marked **Recommended** indicate Claude’s suggestions. With no recommendation, all answers have the same neutral styling. Tap any option to send it immediately, or **On laptop** to type a custom answer there.

Kloot includes descriptions when they fit. It never drops individual choices. If the question and labels together are too large, or a request has previews, ambiguous duplicate labels, multiple questions or multiple selections, use Claude Code directly. Update the watch before upgrading the desktop clients.

## Relay account

Use a dedicated Firebase project. The client always requests a short-lived access token for `kloot-relay@PROJECT_ID.iam.gserviceaccount.com` through the Google Cloud CLI. Both the HTTP client and Firestore listener use that identity. Failure to mint a token leaves the request on the computer.

For a new project, enable the IAM and IAM Service Account Credentials APIs. Create the service account without keys. Bind a project custom role containing only `cloudmessaging.messages.create`, `datastore.entities.get`, `datastore.entities.delete` and `serviceusage.services.use` to that account. Give the CLI user a second custom role containing only `iam.serviceAccounts.getAccessToken` on that service account. Allow time for grants to propagate.

These Firestore grants cover the database. Keep unrelated data in another project. Impersonation limits the credentials Kloot uses for requests. A process running as the same OS user can still invoke the underlying Google CLI. For isolation, use a separate login with only the token grant. A WSL bridge must accept the extra `--impersonate-service-account` argument and validate the exact account.

## Add another computer to your watch

1. Install Claude Code, Java 21, the Google Cloud CLI and current Android SDK Platform Tools on the new computer. Windows also uses Git Bash for the Claude hook launcher. Ubuntu needs Bash. On Ubuntu, check that `java -version`, `gcloud version` and `adb version` work in the same terminal. For a regular Ubuntu installation, use native Linux gcloud. The original WSL test environment used a separate Windows login bridge. This package does not install that bridge. Sign in with `gcloud auth login` using an account authorized for the existing Kloot project. Kloot needs permission to send FCM messages, read the paired token, listen to replies and delete consumed reply documents.
2. Temporarily connect both devices to the same trusted Wi-Fi. On your watch enable Wireless debugging and choose Pair new device. Run `adb pair IP:PAIRING_PORT` and enter the code at the prompt. Then run `adb connect IP:DEBUGGING_PORT` with the port on the main screen. Run `adb devices -l` and confirm your watch. Use the exact device identifier in the first column below.
3. Give this computer a distinct name of 1–32 letters, digits, dots, underscores or hyphens. Kloot shows this name inside the review screen. Keep the watch unlocked and open Kloot once. Run the installer from the extracted folder.

Ubuntu example, replacing DEVICE with the ADB identifier:

    bash install.sh DEVICE linux-pc PROJECT_ID

Windows example:

    powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\install.ps1 -Device DEVICE -Name win-dev -Project PROJECT_ID

4. Unlock the watch, expand the theme test and select the suggested answer. On success the installer backs up Claude settings and adds the hooks for your user account. Start a fresh Claude Code session. Turn off Wireless debugging. Your phone's Bluetooth internet connection, Wi-Fi or provisioned LTE can carry subsequent requests.

For an offline check use `bash install.sh --check` or `.\install.ps1 -Check`. After pairing, omit the device, name and project to retry activation. Keep `-Service` or `KLOOT_SERVICE=1` for service mode. For a live sample run `java -jar kloot.jar --test`. The current watch debug build must be installed and its Firestore rules deployed before pairing.

## Persistent workers

On a new x86-64 computer add `-Service` to the Windows installation command or prefix the Ubuntu command with `KLOOT_SERVICE=1`. Ubuntu requires a systemd user session and Java 21 in the Kloot private runtime or /usr/bin/java. To upgrade an existing service, finish pending requests and run `.\service\start.ps1` on Windows or `bash service/start.sh` on Ubuntu from the extracted folder. Then use Java 21 to run `java -jar kloot.jar --install-service`. This updates the worker and hooks. The separate standalone JAR remains unchanged. Start fresh Claude sessions after changing hooks.

Windows starts **Kloot Watch Relay** at user logon using Task Scheduler. Ubuntu starts **kloot.service** with the systemd user manager. Windows does not boot WSL to run this service. If a worker is down, a request to its native launcher attempts to start it. The launcher connects through a user-private local socket. Failure yields no decision. Neither service opens a network port. No watch registration token is kept across sends.

## Check the workers after a reboot

Windows starts its worker at sign-in. Start Ubuntu before checking its worker. Each status command queries an existing worker without starting it. Look for `warmup=ready`. This confirms the initial registration check. A live question tests delivery and replies.

Windows PowerShell checks

    Get-ScheduledTask -TaskName 'Kloot Watch Relay'
    & "$env:LOCALAPPDATA\Android\Kloot\service\kloot-hook.exe" --status

Ubuntu checks

    systemctl --user status kloot.service
    ~/.config/kloot/service/kloot-hook --status

The status line reports the worker PID, initial warm-up result, registration lookup count, prompts sent, last time to listener readiness in milliseconds and unexpected request errors. A lookup also happens at warm-up and on dismissal. The readiness time excludes the hook launcher, FCM delivery and reply. If your Google session expires, sign in again and restart the worker. For a standard Ubuntu installation, renew the login inside Ubuntu. If you configured a custom WSL bridge to Windows gcloud, renew the login on Windows and preserve your bridge configuration when upgrading.

**Restart only when needed.** Finish pending requests first. On Windows run `Stop-ScheduledTask -TaskName 'Kloot Watch Relay'` followed by `Start-ScheduledTask -TaskName 'Kloot Watch Relay'`. On Ubuntu run `systemctl --user restart kloot.service`. A changed PID indicates a new worker process. It does not explain why the previous one exited.

## Test both computers

Open a fresh Claude Code session on each computer. Ask Windows Claude to use AskUserQuestion with Dark (Recommended) and Light. Ask Ubuntu Claude to offer Blue (Recommended) and Green. Send both before answering either.

Unlock the watch and answer directly or use **Open app** to check the computer name before choosing. Confirm that Windows receives Dark and Ubuntu receives Blue within their respective configured reply windows. To test dismissal, repeat and answer one question on the laptop. Only its matching alert should disappear. If an alert expires, answer in Claude Code.

To revert to per-hook Java, run `java -jar kloot.jar --standalone` from the new extracted package with the same Java installation used by Kloot. Then stop and disable the Windows task, or run `systemctl --user disable --now kloot.service` in Ubuntu. A service restart interrupts pending decisions. Continue those on the laptop.

## Operation

- Each computer generates its own random ID and key. Pairing uses ADB once. Do not copy client.properties to another computer. Keep it private in ~/.config/kloot on Linux or %LOCALAPPDATA%\Android\Kloot on Windows. Do not place this directory inside a shared project.
- Kloot uses PermissionRequest for one single-choice question or an individual Bash or PowerShell permission prompt. Only an explicit watch reply makes a decision. Commands require review inside Kloot. At most 64 printable ASCII characters are allowed for a command and 120 for its directory. Background, sandbox override, unknown execution options, multiline commands, several shell operators and common secret patterns stay on the desktop. Filters cannot detect every sensitive argument. Check the computer name, directory and command.
- The watch holds separate alerts. Open the matching notification to review each request. The desktop subscribes to one private reply path before sending a push with the matching deadline. The watch encrypts the reply under that computer's key. Consumed replies are deleted on a best-effort basis. Late or interrupted deliveries can leave encrypted documents behind.
- PostToolUse and PostToolUseFailure dismiss matching alerts. PermissionRequest omits the tool ID, so identical overlapping requests in a single session share a marker. A duplicate stays on the desktop. A command may only report completion when it finishes. If no completion arrives, the watch alert expires.
- Automatically approved operations do not generate permission prompts. The installer registers no diagnostic probes.

## End-of-turn questions

Experimental. Update the watch app and both service binaries before enabling this feature. Use a Claude Code version supporting `asyncRewake`. Service installation registers two user-wide background hooks. Restart Claude sessions after changing hooks. In the existing `timeouts.properties` file, set:

```properties
wrapUpMode=blocked
wrapUpDelaySeconds=15
```

Use `off` (default), `blocked` (only explicit boolean true), or `all` (all eligible questions). Delay is 0–999 seconds before sending. The question reply window starts at delivery preparation. Changes apply to new requests. Switching to standalone removes the two background hooks.

The watch only shows **Review a follow-up question** in the notification. Open Kloot to see the question, project, labels and any option descriptions. Text-only choices are supported, including a single choice. Subagents, app actions, step lists, oversized or potentially sensitive text stay on the laptop. The first choice is not automatically a recommendation. Treat the options as potentially sensitive even with filtering.

A watch choice sends background feedback to Claude via `PostToolUse` and exit 2. This can start another turn. It does not click a Desktop button or grant command permission. **Desktop buttons may remain active.** Avoid answering twice. Ordinary same-session input withdraws the alert through asynchronous `UserPromptSubmit`. A simultaneous click can race with a watch reply. A newer wrap-up replaces the older one. Expiry and **On laptop** return no feedback.

For Windows hosts where the native launcher cannot run, use `-Service -JavaClient` with install.ps1. On upgrade, use `.\service\start.ps1 -JavaClient` then `java -jar kloot.jar --install-java-service`. This starts a small Java client per hook and still reuses the service's Firebase connections. Check the service with `java -jar "$env:LOCALAPPDATA\Android\Kloot\service\kloot.jar" --ipc-status` in PowerShell. If the service is down, the Java client returns silently. Restart the scheduled task to resume delivery.

## Disable Kloot

1. Finish any pending requests. Back up `~/.claude/settings.json` in each environment where Kloot was installed.
2. In `PermissionRequest`, `PostToolUse`, `PostToolUseFailure` and `UserPromptSubmit`, remove only the command entries for Kloot. The service uses `kloot-hook.exe` on Windows or `kloot-hook` on Ubuntu, optionally with `--wrap`. Java transport uses `kloot.jar --ipc` or `--ipc-wrap`. Standalone mode runs `kloot.jar --hook`. Preserve other hooks in the same groups. Restart Claude Code. Restoring an old settings backup can undo unrelated changes.
3. If you enabled a service, disable it too. Stopping it alone leaves automatic startup enabled.

Windows PowerShell

```powershell
Disable-ScheduledTask -TaskName 'Kloot Watch Relay'
Stop-ScheduledTask -TaskName 'Kloot Watch Relay'
```

Ubuntu

```bash
systemctl --user disable --now kloot.service
```

This keeps enrollment and local settings for reuse. To revoke access, review the relay account's token grants in Google Cloud IAM. If several computers share one Google login, revoking its grant affects all of them. Protect the settings backups in the client home as carefully as the original settings.

The project is intended for computers you control. Project IAM access is separate from application pairing. Keep ADB access restricted to trusted devices, especially with a debuggable watch app.
