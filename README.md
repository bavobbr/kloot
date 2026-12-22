# Kloot

Answer Claude Code questions and review Bash or PowerShell commands on a Wear OS watch. Short questions have buttons right on the notification. Commands always open a review screen. You can still answer on the computer.

**You need your own dedicated Firebase project.** Kloot uses Firebase Cloud Messaging (FCM) to deliver encrypted requests, Firestore to return encrypted answers, and Firebase Authentication to identify the watch. Each computer runs its own relay. You can start on the [Spark plan](https://firebase.google.com/pricing) within its free quotas. No hosted Kloot server, Cloud Functions deployment or service account key file is required.

[First installation](#first-installation) · [Add a computer](docs/KLOOT.md#add-another-computer-to-your-watch) · [Timeouts](docs/KLOOT.md#reply-windows) · [Architecture and sequence diagram](docs/ARCHITECTURE.md#the-system-today)

## Before you install

Kloot handles blocking Claude Code permission prompts for `AskUserQuestion`, `Bash` and `PowerShell`. The user-wide hooks apply across projects. Claude's end-of-turn suggestions, including `wrap_up` buttons, do not trigger Kloot. See [supported requests and limits](docs/KLOOT.md#operation).

Use a trusted computer and watch. The debug build allows an authorized ADB client to read pairing material. Disable debugging after enrollment. The watch decrypts questions locally and puts question text and short answer labels into notifications. Notification listeners can see that content and may invoke quick answers on an unlocked watch. Commands require review inside Kloot. Review the exact command and directory before allowing it.

Screenshots inside the watch app are blocked by default. For a demo, see [Allow screenshots](docs/KLOOT.md#screenshots-on-the-watch).

## First installation

The walkthrough uses PowerShell 7 on Windows for the initial build and setup. The resulting ZIP supports x86-64 Windows and Ubuntu, including WSL. For an Ubuntu-only build, see [Ubuntu build notes](#ubuntu-build-notes). If the watch already runs Kloot and shows **Cloud ready**, use the same project and skip to [desktop enrollment](#6-enroll-each-computer).

### 1. Prepare the computer and watch

- A Wear OS watch with Google Play services, Android API 30 or later, internet access and wireless debugging. Direct notification replies require API 31 or later. Tested on a Galaxy Watch Ultra.
- [Claude Code](https://code.claude.com/docs/en/setup), Git, JDK 21, [Google Cloud CLI](https://cloud.google.com/sdk/docs/install), [Go](https://go.dev/doc/install) and Bash. On Windows, install Git for Windows with Git Bash.
- [Android Studio](https://developer.android.com/studio) or the Android command-line tools. Install Android SDK Platform 35, Build-Tools 36.0.0 and current Platform-Tools. The Windows registration helper expects the SDK in `%LOCALAPPDATA%\Android\Sdk`.
- A Google account that can create a Firebase project, enable APIs and manage IAM. Only initial provisioning needs project administration.

Clone the repository and keep the same PowerShell session for the numbered steps. Set `JAVA_HOME` to your JDK 21 installation first. Run commands from the repository root unless indicated otherwise.

```powershell
git clone https://github.com/bavobbr/kloot.git
Set-Location kloot
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
$kloot = "$env:LOCALAPPDATA\Android\Kloot"
java -version
adb version
gcloud version
```

### 2. Create the Firebase project

1. Open the [Firebase console](https://console.firebase.google.com/) and create a dedicated project. Copy the **project ID** from Project settings. The display name and numeric project number are different values.
2. [Register an Android app](https://firebase.google.com/docs/android/setup) with the exact package name `dev.bavon.orbit`. This is Kloot's existing application ID. Download `google-services.json` outside the checkout. The build already includes the Firebase libraries.
3. In **Authentication → Sign-in method**, enable [Anonymous](https://firebase.google.com/docs/auth/android/anonymous-auth). The watch uses this identity even if you have a Google account on it.
4. In **Firestore Database**, [create the default database](https://firebase.google.com/docs/firestore/quickstart) in Standard edition, Native mode. Choose a suitable region and start in **production mode**. Leave access locked down until step 5.
5. Check that the [FCM HTTP v1 API](https://firebase.google.com/docs/cloud-messaging/auth-server) is enabled for this same project. The next step enables it together with the IAM APIs.

### 3. Provision the relay once

The client expects a service account named `kloot-relay`. It asks the Google CLI for [short-lived credentials](https://cloud.google.com/iam/docs/create-short-lived-credentials-direct). The following PowerShell commands create two custom roles. The first grants the relay access across the dedicated project, including Firestore document reads and deletes. The second lets a specific desktop login mint tokens for this relay alone.

Replace both example values. Sign in as the project administrator for this step. For better isolation, use a separate Google login for the desktop worker.

```powershell
$project = 'your-firebase-project-id'
$operator = 'your-desktop-login@example.com'
$relay = "kloot-relay@$project.iam.gserviceaccount.com"
gcloud auth login
gcloud projects describe $project --format="value(projectId)"
```

Confirm the printed ID belongs to the dedicated project before proceeding. Run each command once and stop if any fails.

```powershell
gcloud services enable iam.googleapis.com iamcredentials.googleapis.com fcm.googleapis.com --project=$project
gcloud iam service-accounts create kloot-relay --display-name="Kloot relay" --project=$project
gcloud iam roles create klootRelay --project=$project --title="Kloot relay" --stage=GA --permissions="cloudmessaging.messages.create,datastore.entities.get,datastore.entities.delete,serviceusage.services.use"
gcloud projects add-iam-policy-binding $project --member="serviceAccount:$relay" --role="projects/$project/roles/klootRelay" --condition=None
gcloud iam roles create klootMint --project=$project --title="Kloot short-lived access" --stage=GA --permissions="iam.serviceAccounts.getAccessToken"
gcloud iam service-accounts add-iam-policy-binding $relay --project=$project --member="user:$operator" --role="projects/$project/roles/klootMint" --condition=None
```

For another Google login repeat only the last grant with the new `$operator`. On each desktop, sign in as the authorized operator. Allow a few minutes for new grants to propagate. The last command checks impersonation and discards the token.

```powershell
gcloud auth login $operator
gcloud auth print-access-token --impersonate-service-account=$relay --quiet | Out-Null
if ($LASTEXITCODE) { throw 'Check the active Google login and relay grant' }
```

### 4. Build and install the watch app

Adjust the download path if necessary. The helper extracts the Android registration into a local properties file. Import it **before building**. An APK built without it can launch but cannot receive requests.

```powershell
.\firebase\Configure-Firebase.ps1 -ConfigPath "$HOME\Downloads\google-services.json"
.\gradlew.bat :app:assembleDebug
```

Put the computer and watch on the same trusted Wi-Fi. On the watch enable Developer options, ADB debugging and Wireless debugging. Select **Pair new device**. Enter the pairing code at the ADB prompt. Use the separate debugging port from the main Wireless debugging screen for the connection.

```powershell
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:DEBUGGING_PORT
adb devices -l
$device = Read-Host 'Paste the watch identifier from the first column'
adb -s $device shell getprop ro.product.model
```

Confirm the model, then install the debug APK. Enrollment uses Android's `run-as` to transfer the pairing key to Kloot's private storage, so this workflow needs a debuggable build.

```powershell
$apk = "$env:LOCALAPPDATA\Android\OrbitBuild\app\outputs\apk\debug\app-debug.apk"
adb -s $device install --no-streaming -r $apk
adb -s $device shell am start -W -n dev.bavon.orbit/.MainActivity
```

Allow notifications. **Cloud setup pending** can appear on first launch. The app saves the anonymous UID locally before trying to write its encrypted registration to Firestore.

### 5. Restrict Firestore to your watch

Find the hardware serial number in the watch's About screen. This is different from the ADB connection identifier. The helper checks the serial and substitutes the watch's anonymous UID into the [rules template](firebase/firestore.rules).

```powershell
$serial = Read-Host 'Enter the serial number shown on the watch'
.\firebase\Register-CloudWatch.ps1 -Device $device -ExpectedSerial $serial
Get-Content "$kloot\firestore.rules"
```

Review the generated file. In **Firebase console → Firestore Database → Rules**, replace the initial rules in the dedicated project with the **generated** contents and select **Publish**. The repository template alone still contains `PAIRED_WATCH_UID` and will reject the watch.

Reopen Kloot after the rules take effect. Wait for **Cloud ready** before continuing.

```powershell
adb -s $device shell am start -W -f 0x10008000 -n dev.bavon.orbit/.MainActivity
```

### 6. Enroll each computer

Build the portable package once. Run the first command in Git Bash or Linux Bash with Go on the path, from the checkout root. It builds both launchers.

```bash
bash service/build.sh
```

Back in PowerShell, package and extract to a fresh directory. If you already have the ZIP, just extract it. Run the installer from the extracted directory so it can find the JAR, libraries and launchers.

```powershell
.\gradlew.bat -p client portable
$package = Join-Path $env:TEMP ("kloot-" + [guid]::NewGuid())
Expand-Archive "$kloot\relay-build\distributions\kloot.zip" -DestinationPath $package
Set-Location $package
.\install.ps1 -Check
.\install.ps1 -Device $device -Name windows-pc -Project $project -Service
```

On **Ubuntu**, extract the same ZIP, sign in with native Linux `gcloud auth login`, and connect to the watch from Ubuntu's ADB. Use that environment's own device ID. The service requires a systemd user session and Java 21 at `/usr/bin/java` or `~/.config/kloot/jre/bin/java`.

```bash
bash install.sh --check
KLOOT_SERVICE=1 bash install.sh DEVICE linux-pc PROJECT_ID
```

Use a distinct name per installation, including Windows and WSL on one laptop. Names allow 1–32 letters, digits, dots, underscores or hyphens. The installer sends a theme question. **Answer it on the watch** to finish activation. It backs up and updates your user-wide Claude Code hooks in `~/.claude/settings.json`. The service starts at Windows sign-in or with the Ubuntu systemd user session. To run Java per request instead, omit `-Service` or `KLOOT_SERVICE=1`.

### 7. Verify the complete flow

Turn off Wireless debugging and ADB debugging. Leave the watch online through Bluetooth to an internet-connected phone, Wi-Fi or provisioned LTE. Start a **fresh Claude Code session** and paste this prompt.

> Use AskUserQuestion to ask which theme I prefer. Offer Dark (Recommended) and Light. Wait for my answer.

Expand the Kloot notification on the unlocked watch and tap **Light**. Claude should continue with Light. Repeat and answer on the computer to check dismissal. Commands always require review inside Kloot. The default reply windows are 15 minutes for questions and 5 for commands. [Configure them per computer](docs/KLOOT.md#reply-windows).

## Troubleshooting

| Symptom | Check |
| --- | --- |
| No cloud status | Import the correct Android configuration, rebuild and reinstall with the same signing key. |
| Cloud setup pending | Check anonymous sign-in, internet access, the default database and the UID in the published rules. Reopen Kloot after publishing. |
| Impersonation fails | Confirm the active account with `gcloud auth list`, the project ID, the IAM Credentials API and the service-account-level grant. |
| Theme test times out | Check notification permission and Cloud ready. From the extracted folder retry `.\install.ps1 -Service` or `KLOOT_SERVICE=1 bash install.sh` after pairing. |
| Theme test works but Claude stays silent | Start a new session, check hook permissions and [check the worker](docs/KLOOT.md#check-the-workers-after-a-reboot). |
| Reinstalled or cleared the watch app | The anonymous UID may change. Repeat watch registration and review existing desktop enrollment before pairing again. |

Keep credentials, generated rules, signing keys and `client.properties` outside Git. Retain the Android debug signing key for updates. See the [operating guide](docs/KLOOT.md) for WSL, [disabling Kloot](docs/KLOOT.md#disable-kloot) and rollback details.

## Ubuntu build notes

If you have the configured APK and ZIP, use step 6. To build everything on Ubuntu without Windows, install JDK 21, the Android SDK, Go, Python 3 and the Google Cloud CLI. Make sure `ANDROID_HOME` and `JAVA_HOME` are set and `adb` is on your path. Follow step 2. In Bash set these variables, run `gcloud auth login` and use the six provisioning commands in step 3. Then run `gcloud auth login "$operator"` and `gcloud auth print-access-token --impersonate-service-account="$relay" --quiet > /dev/null`.

```bash
project='your-firebase-project-id'
operator='your-desktop-login@example.com'
relay="kloot-relay@$project.iam.gserviceaccount.com"
```

The Android build reads its local configuration relative to `LOCALAPPDATA`. Set it in this shell for the watch build. This Python snippet replaces the Windows import helper.

```bash
export LOCALAPPDATA="$HOME/.local/share"
umask 077
python3 - "$HOME/Downloads/google-services.json" <<'PY'
import json, os, pathlib, sys
config = json.loads(pathlib.Path(sys.argv[1]).read_text())
client, = [c for c in config["client"]
           if c["client_info"]["android_client_info"]["package_name"] == "dev.bavon.orbit"]
values = dict(google_app_id=client["client_info"]["mobilesdk_app_id"],
              google_api_key=client["api_key"][0]["current_key"],
              project_id=config["project_info"]["project_id"],
              gcm_defaultSenderId=config["project_info"]["project_number"])
out = pathlib.Path(os.environ["LOCALAPPDATA"]) / "Android/Kloot/firebase.properties"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text("".join(f"{key}={value}\n" for key, value in values.items()))
PY
bash gradlew :app:assembleDebug
```

Pair and connect as in step 4, then use Bash from the checkout root. Verify the watch model and serial before installation.

```bash
read -r -p 'ADB watch identifier: ' device
adb -s "$device" shell getprop ro.product.model
adb -s "$device" shell getprop ro.serialno
adb -s "$device" install --no-streaming -r "$LOCALAPPDATA/Android/OrbitBuild/app/outputs/apk/debug/app-debug.apk"
adb -s "$device" shell am start -W -n dev.bavon.orbit/.MainActivity
```

Allow notifications. Once anonymous sign-in completes, generate the scoped rules locally.

```bash
uid=$(adb -s "$device" exec-out run-as dev.bavon.orbit cat files/cloud-uid.txt | tr -d '\r\n')
if [[ "$uid" =~ ^[A-Za-z0-9_-]{10,128}$ ]]; then
  sed "s/PAIRED_WATCH_UID/$uid/g" firebase/firestore.rules > "$LOCALAPPDATA/Android/Kloot/firestore.rules"
  cat "$LOCALAPPDATA/Android/Kloot/firestore.rules"
else
  echo 'Check watch sign-in before publishing rules.'
fi
```

Publish the generated rules as in step 5 and reopen Kloot. Build and extract the desktop package, then use the Ubuntu commands in step 6.

```bash
bash service/build.sh
bash gradlew -p client portable
package=$(mktemp -d)
unzip client/build/distributions/kloot.zip -d "$package"
cd "$package"
```

## Source map

| Directory | Contents |
| --- | --- |
| [app](app/src/main) | Wear OS app in Kotlin and Jetpack Compose |
| [client](client/src/main/java) | Java 21 worker, Claude hooks, enrollment and offline tests |
| [shared](shared/src/main/java) | Message encryption shared by the watch and client |
| [service](service) | Go launcher, Windows startup and Ubuntu user service |
| [install](install) | Installers packaged at the root of the portable ZIP |
| [firebase](firebase) | Local configuration helpers and Firestore rules template |
| [benchmarks](benchmarks) | Historical startup and worker experiments |

## License

Kloot is available under the [MIT License](LICENSE).
