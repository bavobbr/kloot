# Kloot for Windows and Ubuntu

The same Java 21 client handles Claude Code questions, Bash and PowerShell requests, and notification dismissal on both systems. Keep the entire extracted folder together. The JAR loads its dependencies from lib. This package contains no Firebase credentials.

Notifications contain only a generic Review action. Unlock the watch and tap Review to see the computer, question or command and choose a response. All replies require an unlocked watch.

## Relay account

Use a dedicated Firebase project. The client always requests a short-lived access token for `kloot-relay@PROJECT_ID.iam.gserviceaccount.com` through the Google Cloud CLI. Both the HTTP client and Firestore listener use that identity. Failure to mint a token leaves the request on the computer.

For a new project, enable the IAM and IAM Service Account Credentials APIs. Create the service account without keys. Bind a project custom role containing only `cloudmessaging.messages.create`, `datastore.entities.get`, `datastore.entities.delete` and `serviceusage.services.use` to that account. Give the CLI user a second custom role containing only `iam.serviceAccounts.getAccessToken` on that service account. Allow time for grants to propagate.

These Firestore grants cover the database. Keep unrelated data in another project. Impersonation limits the credentials Kloot uses for requests. A process running as the same OS user can still invoke the underlying Google CLI. For isolation, use a separate login with only the token grant. A WSL bridge must accept the extra `--impersonate-service-account` argument and validate the exact account.

## Add another computer to your watch

1. Install Claude Code, Java 21, the Google Cloud CLI and current Android SDK Platform Tools on the new computer. Windows also uses Git Bash for the Claude hook launcher. Ubuntu needs Bash. On Ubuntu, check that `java -version`, `gcloud version` and `adb version` work in the same terminal. Use a native Linux gcloud installation. Sign in with `gcloud auth login` using an account authorized for the existing Kloot project. Kloot needs permission to send FCM messages, read the paired token, listen to replies and delete consumed reply documents.
2. Temporarily connect both devices to the same trusted Wi-Fi. On your watch enable Wireless debugging and choose Pair new device. Run `adb pair IP:PAIRING_PORT` and enter the code at the prompt. Then run `adb connect IP:DEBUGGING_PORT` with the port on the main screen. Run `adb devices -l` and confirm your watch. Use the exact device identifier in the first column below.
3. Give this computer a distinct name of 1–32 letters, digits, dots, underscores or hyphens. The watch uses this name on notifications. Keep the watch unlocked and open Kloot once. Run the installer from the extracted folder.

Ubuntu example, replacing DEVICE with the ADB identifier:

    bash install.sh DEVICE linux-pc PROJECT_ID

Windows example:

    powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\install.ps1 -Device DEVICE -Name win-dev -Project PROJECT_ID

4. Tap a reply on the theme test. On success the installer backs up Claude settings and adds the hooks for your user account. Start a fresh Claude Code session. Turn off Wireless debugging. Your phone's Bluetooth internet connection, Wi-Fi or provisioned LTE can carry subsequent requests.

For an offline check use `bash install.sh --check` or `.\install.ps1 -Check`. Run the installer with no arguments to retry activation after pairing. For a live sample run `java -jar kloot.jar --test`. The current watch debug build must be installed and its Firestore rules deployed before pairing.

## Persistent workers

On a new x86-64 computer add `-Service` to the Windows installation command or prefix the Ubuntu command with `KLOOT_SERVICE=1`. Ubuntu requires a systemd user session and Java 21 in the Kloot private runtime or /usr/bin/java. For a service upgrade on an already enrolled device, run the matching service/start script from the extracted package, then use Java 21 to run `java -jar kloot.jar --install-service`. Start fresh Claude sessions after changing hooks.

Windows starts **Kloot Watch Relay** at user logon using Task Scheduler. Ubuntu starts **kloot.service** with the systemd user manager. Windows does not boot WSL to run this service. If a worker is down, a request to its native launcher attempts to start it. The launcher connects through a user-private local socket. Failure yields no decision. Neither service opens a network port. No watch registration token is kept across sends.

Windows PowerShell checks:

    Get-ScheduledTask -TaskName 'Kloot Watch Relay'
    & "$env:LOCALAPPDATA\Android\Kloot\service\kloot-hook.exe" --status
    Stop-ScheduledTask -TaskName 'Kloot Watch Relay'
    Start-ScheduledTask -TaskName 'Kloot Watch Relay'

Ubuntu checks:

    systemctl --user status kloot.service
    ~/.config/kloot/service/kloot-hook --status
    systemctl --user restart kloot.service

The status line reports the worker PID, initial warm-up result, registration lookup count, prompts sent, last time to listener readiness in milliseconds and unexpected request errors. A lookup also happens at warm-up and on dismissal. The readiness time excludes the hook launcher, FCM delivery and reply. If your Google session expires, sign in again and restart the worker. This WSL installation uses the Windows gcloud login through its existing helper.

To revert to per-hook Java, run `java -jar kloot.jar --standalone` from the new extracted package with the same Java installation used by Kloot. Then stop and disable the Windows task, or run `systemctl --user disable --now kloot.service` in Ubuntu. A service restart interrupts pending decisions. Continue those on the laptop.

## Operation

- Each computer generates its own random ID and key. Pairing uses ADB once. Do not copy client.properties to another computer. Keep it private in ~/.config/kloot on Linux or %LOCALAPPDATA%\Android\Kloot on Windows. Do not place this directory inside a shared project.
- Kloot uses PermissionRequest for one recommended single-choice question or an individual Bash or PowerShell permission prompt. Only an explicit watch reply makes a decision. Commands require review inside Kloot. At most 64 printable ASCII characters are allowed for a command and 120 for its directory. Background, sandbox override, unknown execution options, multiline commands, several shell operators and common secret patterns stay on the desktop. Filters cannot detect every sensitive argument. Check the computer name, directory and command.
- The watch holds separate alerts. Open the matching notification to review each request. The desktop subscribes to one private reply path before sending a 45-second push. The watch encrypts the reply under that computer's key. Consumed replies are deleted on a best-effort basis. Late or interrupted deliveries can leave encrypted documents behind.
- PostToolUse and PostToolUseFailure dismiss matching alerts. PermissionRequest omits the tool ID, so identical overlapping requests in a single session share a marker. A duplicate stays on the desktop. A command may only report completion when it finishes. If no completion arrives, the watch alert expires.
- To disable hooks, remove the Kloot JAR entries from PermissionRequest, PostToolUse and PostToolUseFailure in ~/.claude/settings.json and restart Claude Code. The installer stores settings backups alongside client.properties. Review other settings changes before restoring a backup.

The project is intended for computers you control. Project IAM access is separate from application pairing. Keep ADB access restricted to trusted devices, especially with a debuggable watch app.
