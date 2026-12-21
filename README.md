# Kloot

Answer Claude Code questions and review Bash or PowerShell requests on a Wear OS watch. You can also respond on the computer. Each Windows or Ubuntu installation runs its own background worker and identifies itself on the watch.

[Architecture logbook and sequence diagram](docs/ARCHITECTURE.md) · [Installation and troubleshooting](docs/KLOOT.md)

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

## Build on Windows

Open the repository root in Android Studio. Set JAVA_HOME to JDK 21 and ANDROID_HOME to the Android SDK. The Windows convenience wrappers expect both under %LOCALAPPDATA%\Android as jdk-21 and Sdk.

For message delivery, import the Android configuration for dev.bavon.orbit using the command below. Keep the downloaded JSON outside this checkout. The app ID preserves existing watch installations.

    .\firebase\Configure-Firebase.ps1 -ConfigPath PATH_TO_GOOGLE_SERVICES_JSON
    .\gradlew.bat :app:assembleDebug
    .\kloot.cmd --self-test

The Android build uses %LOCALAPPDATA%\Android\OrbitBuild\app to avoid OneDrive locks. For an existing paired watch, use watch.cmd run IP:DEBUGGING_PORT to deploy the debug build.

## Package the client

Run the first command in Bash with Go installed, then the second in Windows PowerShell from the checkout root.

    bash service/build.sh
    .\gradlew.bat -p client portable

Extract %LOCALAPPDATA%\Android\Kloot\relay-build\distributions\kloot.zip and follow the installation guide. The launchers target x86-64 Windows and Linux. Each machine needs its own enrollment. Keep Google credentials, generated rules, signing keys and pairing data outside Git.

## Firestore rules

For initial setup, enable Firebase anonymous sign-in and open Kloot once. Run the following with the paired watch identifier and the serial number verified in the watch settings.

    .\firebase\Register-CloudWatch.ps1 -Device DEVICE -ExpectedSerial SERIAL

Review the generated %LOCALAPPDATA%\Android\Kloot\firestore.rules before publishing it to the dedicated project. The checked-in template contains a placeholder.
