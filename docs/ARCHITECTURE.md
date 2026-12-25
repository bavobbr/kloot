# Kloot architecture logbook

*19–21 December 2026 · From a standalone watch app to persistent workers on Windows and WSL*

We wanted to walk away from the laptop while Claude Code was working, answer a short question from a Galaxy Watch Ultra, and keep typing on the laptop whenever that was easier. The hardest part turned out to be deciding **who owns a pending question, and when that ownership ends**.

This is a retrospective, ordered by decisions rather than exact timestamps. **Retired** means we used the design and later replaced it. **Current** describes the deployed design. **Open** means we have an idea to test. The tests below distinguish real Claude sessions from sample events sent through the installed hooks.

| If you're wondering… | Start here |
|---|---|
| Why did we ever need the watch's IP address? | [From ADB to discovery](#03-from-adb-to-discovery) |
| Why use two Firebase services? | [Delivery and replies](#05-delivery-and-replies) |
| Why could I see the question but not answer it? | [The blocked desktop](#08-the-blocked-desktop) |
| How do two computers avoid answering each other's questions? | [Separate identities](#11-separate-identities) |
| What stays running between requests? | [Sequence diagram](#the-system-today) · [Persistent workers](#16-persistent-workers-on-windows-and-wsl) |

## The system today

In service mode each environment runs its own Java worker. Follow the long activation bar down the diagram. The worker reuses Google credentials and Firebase connections, while each prompt and dismissal gets a fresh watch token lookup. Each Claude event starts a short-lived native launcher.

```mermaid
sequenceDiagram
    participant C as Claude Code
    participant H as Native launcher
    participant K as Java worker
    participant G as Google CLI and IAM
    participant D as Firestore
    participant F as FCM
    participant W as Galaxy Watch Ultra
    alt Windows sign-in
        Note over K: Task Scheduler starts windows-pc
    else Ubuntu user session
        Note over K: systemd starts linux-pc
    end
    activate K
    K->>K: Open private local socket
    K->>G: Request a short-lived relay token
    G-->>K: Scoped service account credentials
    Note over K,G: Refresh as needed. On failure leave decisions in Claude.
    K->>D: Warm up connection and check registration
    D-->>K: Registration verified
    loop Each eligible request
        C->>H: PermissionRequest
        H->>K: Forward event over local socket
        Note over C,H: Laptop choices stay active
        K->>K: Check eligibility and assign a random ID
        K->>D: Fetch this computer's watch token
        D-->>K: Encrypted token for this send
        K->>D: Subscribe to this request's reply document
        D-->>K: Initial snapshot, listener ready
        K->>F: Encrypted prompt, ID and configured deadline
        F->>W: Deliver encrypted request
        W->>W: Preview question or show generic command alert
        alt Watch answers first
            alt Simple question
                W->>W: Answer from notification or open full details
            else Command or complex question
                W->>W: Review inside Kloot
            end
            W->>W: Verify unlocked state when answering
            W->>D: Write encrypted decision and ID
            D-->>K: Notify listener
            K->>K: Verify reply, close listener and check marker
            K-->>H: Return answer or one-time command decision
            H-->>C: Pass decision to Claude
        else Laptop answers first
            C->>H: PostToolUse or PostToolUseFailure
            H->>K: Forward completion from a new launcher
            K->>K: Remove marker and close listener
            K-->>H: Release original launcher without a decision
            K->>D: Fetch watch token again
            D-->>K: Current encrypted token
            K->>F: Encrypted dismissal with matching ID
            F->>W: Clear only that alert
        else Reply window expires
            W->>W: Expire notification
            K->>K: Close listener
            K-->>H: No decision
            H-->>C: Leave question on laptop
        end
        Note over K: Same JVM ready for another request
    end
    deactivate K
```

The phone can provide the watch's internet connection over Bluetooth. It runs no Kloot companion app. The watch can also use its own internet connection. The laptop and watch each connect outward to Google services.

## 01. Start with one real watch

**Current · Native Windows development, standalone Wear OS app**

We built a small Kotlin app with Jetpack Compose for Wear OS in Android Studio on Windows 11. The first milestone was finding the installed app on the actual Galaxy Watch Ultra and using it. That established the SDK, signing, ADB and deployment path before we introduced Claude or Firebase.

The prototype was called Orbit. We renamed the product **Kloot** and kept the Android application ID `dev.bavon.orbit` so updates could preserve app data and pairing. That also explains the old name in build paths.

**A failure worth remembering.** Gradle's `dexBuilderDebug` could not delete generated files in the OneDrive project tree. We moved app build output to `%LOCALAPPDATA%\Android\OrbitBuild\app`. The error showed a file lock. It did not establish which process held it. Keeping disposable build files separate from synced source removed that source of contention.

**Lesson.** The place where we build the watch app and the places where we run Claude are separate decisions. Ubuntu support later required no migration of Android Studio.

## 02. Give the watch a small job

**Retired · Recommended answers only. See [all single-choice options](#21-all-single-choice-options).**

We chose one single-choice question with exactly one option marked `(Recommended)`. Kloot shows the suggestion and lets the user accept it or choose **On laptop**. The client preserves the original option label when returning the answer to Claude. Long questions, previews, multiple selections and ambiguous recommendations stay on the computer.

**Lesson.** A watch can be useful without duplicating a desktop interface. We made the fallback part of the design from the beginning. Silence, errors and expiry do not mean consent.

## 03. From ADB to discovery

**Retired for everyday delivery · ADB remains for installation and enrollment**

| Iteration | What it solved | Why we moved on |
|---|---|---|
| Wireless ADB | Installed, debugged and exercised the first end-to-end prototype. | Debugging could go offline, especially around sleep and network changes. |
| Direct Wi-Fi with TLS | The watch ran a foreground listener. The laptop checked a pinned certificate and authenticated with a pairing secret. We verified delivery with debugging off. | The user still had to start the link and supply an address after changing networks. |
| DNS-SD / mDNS discovery | The watch advertised `_kloot._tcp`. Windows discovered candidate addresses, then authenticated the watch. | Discovery depended on the local network and an active listener. It could not reach a watch away from that network. |

**Lesson.** Finding an address and proving the device's identity are different problems. Discovery solved only the first. Later, an FCM registration token replaced address discovery for routing.

## 04. Treat a notification as a sequence of events

**Current · Native Wear OS notifications with explicit actions**

The watch sometimes received a question without vibrating. We checked notification permission, sound and vibration settings, notification history and the difference between an open app and the watch face. Samsung recorded a system vibration while blocking a separate app pulse. The user confirmed feeling the system alert.

**Debugging checklist.** Did Firebase accept the push? Did the watch decrypt it? Did Android post the notification? Did the user notice it? Did a reply arrive before expiry? Each question needs its own evidence. A successful send proves only the first step.

## 05. Delivery and replies

**Current · Firebase Cloud Messaging plus Cloud Firestore on Spark**

We wanted to leave the local network without running a public server or enabling billing. We chose the free Spark plan and a Firestore database in the European `eur3` location. Billing was verified disabled during setup. The database location does not establish Europe-only routing for FCM.

| Component | Job |
|---|---|
| FCM | Deliver a short-lived question or dismissal to the watch in the background. |
| Firestore | Hold the encrypted registration token and carry the encrypted reply back to a waiting computer. |
| Firebase Authentication | Give the watch an anonymous identity that the database rules can restrict to this enrollment. |
| Google Cloud CLI | Mint short-lived credentials for the dedicated relay service account without bundling a key. |

We initially retained direct Wi-Fi and used Firebase as a fallback. Once the cloud path worked through the phone and after a reboot, we removed the listener, discovery helper, Wi-Fi controls and persistent connection notification. Maintaining two paths would have complicated troubleshooting and duplicate prevention.

**Evidence.** We received a watch reply with watch Wi-Fi and debugging disabled, then repeated the test after reboot and unlock without opening Kloot. We tested the phone-assisted path. Independent LTE remains unverified. After a force stop, reopen Kloot.

## 06. Separate authentication, encryption and consent

**Current · Three independent checks**

1. **Who can access Firebase?** Firestore rules restrict client writes to the enrolled watch UID and specific document shapes. Desktop reads and reply cleanup use Google Cloud IAM. We verified that an unauthenticated read was denied.
2. **Which client can interpret the message?** The paired secret protects the token, question, reply and dismissal using authenticated encryption with AES-GCM. Message purpose is authenticated too. A new random request ID and deadline let the client reject stale or unrelated answers.
3. **What did the user authorize?** The hook checks the kind of reply. Accepting a recommended answer cannot grant permission to execute a command.

Firebase still sees routing metadata, timing and sizes. An unlocked or compromised endpoint remains a trust boundary. Keep pairing files private and restrict ADB access. Separate application keys do not create separate Google IAM accounts.

## 07. Replace polling with a temporary subscription

**Retired · REST polling → Current · Firestore Java SDK snapshot listener**

The first Windows relay used HTTP requests and fetched the latest reply about every 1.3 seconds. It was straightforward to implement with the JDK. A question left open for 45 seconds could generate roughly 35 read attempts, even when nobody answered. A tap just after a read had to wait for the next one.

The client now subscribes **before** sending the push. It waits for the initial snapshot, then starts the configured timer and sends the question. A change wakes the listener. It closes on a decision, timeout, dismissal or failure. We accepted more Java dependencies in exchange for fewer idle reads and quicker reply detection. We have not benchmarked the latency improvement.

**Two bugs that looked like missing watch replies.** One Firebase connection took longer than the original five-second timeout. Later, a diagnostic on Java's standard error interrupted the PowerShell wrapper even though Firestore had received an answer. We adjusted connection timeouts and kept the hook's output clean. A local timeout can have a remote cause, and a remote success can still fail locally.

## 08. The blocked desktop

**Retired · Synchronous PreToolUse → Current · PermissionRequest**

This was our most useful correction. We originally ran a synchronous `PreToolUse` hook. It could return an answer to `AskUserQuestion`, but Claude waited for that hook before accepting normal input. Seeing the question in both places led us to think either device could answer. Trying to click it proved otherwise.

Making the hook asynchronous would have let Claude proceed, but the background result could no longer decide that same call. Instead, we moved the decision to `PermissionRequest`, leaving completion handling asynchronous.

**Real Claude Desktop tests.** Selecting Light mode on the laptop cleared the watch alert. In the reverse direction, accepting Blue on the watch let Claude continue without a laptop click. These observations apply to the tested client. Different Claude hosts or versions can dispatch hooks differently.

**Lesson.** Test the action the user needs to perform. A visible button is weak evidence that the underlying workflow accepts input.

## 09. End the losing side of the interaction

**Current · Completion hooks, local markers and targeted dismissals**

Each desktop invocation has a short-lived marker file containing a random request ID. The waiting process watches that file. A matching `PostToolUse` or `PostToolUseFailure` removes it and sends an encrypted dismissal. The watch remembers dismissed IDs so a delayed question cannot revive a closed alert. The dismissal carries no desktop answer text.

Two identifiers serve different jobs. The **local match key** joins separate Claude events. The **random request ID** ties a specific encrypted message to its reply. Because `PermissionRequest` omits the tool ID, the local match uses the session, tool and question plus ordered options, or the exact command. An identical overlapping request in the same session stays local.

**Limits.** Completion can follow a long-running command well after the laptop click. If Claude omits completion or a dismissal is lost, the deadline remains the fallback. The design reduces races but does not guarantee atomic first-writer wins across every Claude host.

## 10. Add command decisions deliberately

**Current · Bash and PowerShell only**

We added command decisions only after the two-device question flow worked. A command has consequences beyond choosing a theme. The notification opens a review screen showing the computer, shell, working directory and command. The choices are **Allow once**, **Deny** and **On laptop**. A denial is an explicit refusal. Deferral leaves Claude's normal prompt in control.

The hook handles only requests Claude submits for permission. It neither executes the command itself nor saves permanent approval rules. It limits commands to 64 printable ASCII characters and directories to 120. It skips multiline input, background execution, sandbox overrides, unknown execution options, several shell operators and common secret patterns. These filters cannot classify every dangerous command or secret.

**Evidence.** We exercised allow and deny with simulated permission events and real watch taps. The test harness did not run the commands. We also verified that excluded requests produced no approval.

## 11. Separate identities

**Retired · One latest reply per watch → Current · One path per computer and request**

With one computer, a single `replies/latest` document and one active watch prompt were sufficient. With two computers, a second write could replace a reply before its intended client read it. An ID check would reject the wrong reply but could not recover the overwritten one.

```text
watches/{watchUid}/clients/{computerId}                       encrypted FCM token
watches/{watchUid}/clients/{computerId}/replies/{requestId}   encrypted decision
```

Each computer gets a random ID and an independent pairing key. The review screen shows the paired display name. Kloot tags each notification with the computer and request IDs. Each client listens only to its own request document. The watch can create a reply once at that path. The desktop attempts to delete the consumed document. Late replies and interrupted cleanup can leave encrypted documents behind.

**Evidence.** We first paired an expendable TEST-PC identity and removed it after the simultaneous dismissal test. We then used the actual Windows and WSL clients. See the next entry for the results.

## 12. One client, two operating systems

**Current · Java 21 JAR with bundled libraries and native installers**

The Windows prototype used PowerShell to parse Claude events and Java for Firebase. Windows paths and executable names appeared in both layers. We considered installing PowerShell on Ubuntu, then moved parsing, filtering, decision formatting, matching, pairing and settings installation into Java. The platform installers handle local setup. Keep the JAR and its `lib` directory together.

| | Windows | Ubuntu 26.04 under WSL |
|---|---|---|
| Watch label | windows-pc | linux-pc |
| Client home | `%LOCALAPPDATA%\Android\Kloot` | `~/.config/kloot` |
| Runtime | Windows JDK 21 | Private Linux Java 21 runtime |
| Claude configuration | Windows user settings | Linux user settings |
| Google login | Windows gcloud | Fixed helper calling Windows gcloud |

Ubuntu creates its own pairing key. Its WSL-specific helpers reuse Windows ADB for enrollment and Windows gcloud for short-lived access tokens. The saved Google credentials were not copied. Both clients therefore depend on the same Google login. A standalone Ubuntu computer needs its own native tools and login.

**What we actually tested.** The packaged client passed offline tests in an isolated Ubuntu profile. Using sample hook events and the real watch, we observed two active alerts together. In the successful staggered reply test Windows received **Blue** and Ubuntu received **Orange**. One earlier check showed both alerts disappearing after a single completion. Timed repeats with different and identical questions both showed the expected sequence of two alerts, then one, then none. We did not establish the cause of the earlier result.

## 13. Process lifetime

**Historical baseline · Still available in standalone mode. See [persistent workers](#16-persistent-workers-on-windows-and-wsl) for the service installation.**

In standalone mode a matching hook launches a new JVM. An irrelevant event can exit after parsing. An eligible request obtains a Google access token, reads the encrypted watch token and opens a temporary listener. Completion hooks run separately and can return early when no marker exists.

| Candidate | Potential gain | Cost to investigate |
|---|---|---|
| Keep the current process model | No idle process and simple failure recovery | Repeated JVM and SDK startup |
| Persistent Java service | Reuse connections and cache short-lived tokens | Secure local IPC, startup, upgrades, token refresh and WSL lifecycle |
| Native executable | Potentially faster startup without an idle service | Per-platform builds and Firebase SDK compatibility |

**Original experiment plan.** Measure startup, authentication, token lookup and listener readiness separately. Keep human reaction time out of the startup measurement. Never log access tokens, command text or pairing secrets.

## 14. Startup measurements

**20 December 2026 · Keep the current launcher for now. Measure reuse before adding a service.**

Our hypothesis was that starting a JVM per hook explained much of the delay. We measured the period from launching Java to the point just before Kloot sends the push. The parent recorded elapsed time with a monotonic clock. HotSpot's own `Create VM` event isolates a narrower part of the launch. The child recorded successive stages of the actual request path in an instrumented copy of Kloot.

| Median elapsed time, milliseconds | Windows 11 | Ubuntu 26.04 WSL |
|---|---:|---:|
| Launch through entry to main | 98 | 27 |
| ↳ JVM creation, included above | 32 | 16 |
| Parse event, filter and create pending marker | 100 | 60 |
| Initialize HTTP client, pairing configuration and cipher | 177 | 183 |
| Retrieve access token through gcloud | 772 | 790 |
| Fetch and decrypt watch token | 355 | 337 |
| Initialize Firestore SDK and wait for initial snapshot | 861 | 801 |
| **Total launch to ready** | **2,391** | **2,247** |
| Separate completion hook with no matching marker, including exit | 175 | 82 |

Both platforms ran Temurin 21.0.13+2 and matching Kloot JARs. Each trial started a fresh JVM. We excluded trial 0 from each median and measured ten subsequent trials per platform. The OS caches were warm and WSL was already running. There was no reboot or cache flush. Total times ranged from 2,309–2,442 ms on Windows and 2,094–2,496 ms in WSL. Individual medians need not sum to the median total.

**Interpretation.** The median per-trial share for JVM creation was 1.33% on Windows and 0.74% in WSL. Even the whole launch to main represented only 4.14% and 1.19%. In contrast, gcloud plus Firestore listener setup accounted for 69% and 72%. Both environments use Windows gcloud. The listener stage includes SDK class loading, connection establishment and the initial response. A native executable could affect some later stages too. This test does not predict native executable performance.

**Boundary.** The test used a synthetic question, real authentication and read-only Firestore access. It excluded Claude and shell startup, FCM delivery, the watch, human reaction time and shutdown of the active request. No test notification was sent. An unmatched completion hook used the unmodified JAR and was timed through process exit. For those frequent short hooks, launch cost matters more.

**Next experiment.** Compare a fresh process with a long-lived test client that reuses short-lived credentials and the Firestore connection. Keep a separate reply listener per request. Measure the second and later requests, idle memory, and recovery after sleep or token expiry before deciding whether a background service is worthwhile.

[Raw samples](../benchmarks/startup.csv) · [Trial driver](../benchmarks/Latency.java)

These measurements used temporary instrumentation of the pre-worker client. The old PowerShell runners depended on that version and have been retired. The raw samples and Java trial drivers are retained for study.

## 15. What a persistent worker buys us

**21 December 2026 · Prototype measurements before service installation**

We tested two separate ideas. Keeping Java running avoids repeated class loading and lets the JIT warm up. Keeping the relay running also allows reuse of credentials, HTTP connections and the Firestore client. Each question still needs its own reply listener.

| Median time to listener readiness, ten trials per mode after warm-up | Windows | Ubuntu WSL |
|---|---:|---:|
| Fresh process, measured again in this run | 7,186 ms | 7,773 ms |
| Persistent JVM, recreate the relay each time | 3,122 ms | 4,420 ms |
| Reuse credentials and clients, fetch watch token each time | 204 ms | 207 ms |
| Also cache the watch token | 129 ms | 160 ms |

Today's baseline was much slower than entry 14. We did not isolate the cause, so comparisons use the new interleaved controls. The reuse mode with a fresh watch-token lookup cut the median by about 97% on both platforms. Caching the token saved another 75 ms and 47 ms respectively, with overlapping ranges. An unmatched completion event in the shared worker took 2.2 ms and 1.6 ms.

**Trade-off.** A new reuse worker took 371 ms on Windows and 148 ms in WSL to start, then 6.81 and 7.42 seconds respectively for its first request. Three seconds after the measured rounds, the Windows process working set was 192 MiB and Linux resident memory was 221 MiB. These are snapshots including shared pages. A persistent process can shift startup cost away from the first user request only if it initializes its clients ahead of time.

**Recommendation at the time.** Prototype a lightweight hook launcher and a worker that reuses credentials and connections. Keep fetching the watch token until the smaller benefit of caching justifies handling token rotation. Test time to first request after extended idle, credential expiry, suspend and reconnect. The experiment used preconnected pipes and stopped before the push. It cannot predict the full time from Claude to a vibrating watch.

[Trial data](../benchmarks/persistent.csv) · [Historical method and limits](../benchmarks/PERSISTENT.md) · [Benchmark driver](../benchmarks/Persistent.java)

## 16. Persistent workers on Windows and WSL

**21 December 2026 · Deployed. Supersedes the per-hook lifetime in entry 13.**

[Follow the sequence diagram](#the-system-today) from service startup through a watch reply, laptop dismissal or timeout.

We chose one Java 21 process per environment, with a small native Go executable as the Claude hook. Each launcher sends one event over a local Unix-domain socket in the user's private Kloot directory. A separate virtual thread handles each connection so that a completion hook can release a waiting permission hook. There is no TCP listener. The launcher attempts startup when the endpoint is unavailable. Failed connections and incomplete responses produce no automatic decision.

The worker reuses the HTTP client, Firestore client and Google credentials. Google access tokens are held in memory with a bounded lifetime and can be renewed through gcloud. **Every prompt and dismissal reads the watch registration token from Firestore.** A new request still gets its own ID, deadline and subscription. An initial registration read during warm-up also verifies the pairing.

Windows runs the limited-privilege **Kloot Watch Relay** scheduled task at user logon, including on battery. Ubuntu uses **kloot.service** under its systemd user manager. Starting Windows does not launch the Ubuntu distribution. WSL retains its existing Windows Google login bridge. Standalone Java hooks are available as a rollback option.

**Evidence.** We stopped both workers and sent an empty event through each launcher. Both restarted with new PIDs and authenticated. We compared Claude settings before and after the migration, verifying only the three Kloot command strings changed in each environment. The first pair of samples expired with no decision. On retry the same worker PIDs returned Blue for Windows and Orange for Ubuntu through the installed hooks. Each worker's registration lookup counter advanced from two to three. Readiness on that retry was 349 ms and 398 ms respectively, excluding launcher time, push delivery and reaction time. These are individual observations, not a repeat of the benchmark.

**Follow-up.** See [the reboot test](#20-reboot-and-simultaneous-replies). Still to observe are access token renewal over an extended session, and recovery after sleep or network changes. Earlier benchmark instruments target the pre-service source and require that revision for exact reproduction.

[Worker](../client/src/main/java/Worker.java) · [Native launcher](../service/launcher.go) · [Windows startup](../service/start.ps1) · [Ubuntu unit](../service/kloot.service) · [Operations and rollback](KLOOT.md#persistent-workers)

## 17. One repository for the watch and both computers

The Wear OS app stays in app for Android Studio. Windows and Ubuntu build the same Java client from client. Both Gradle builds compile CloudEnvelope from shared so protocol changes have one home. The Go launcher and startup files live in service. The old PowerShell hooks are retired. Setup still recognizes their registrations during migration.

The repository holds source and benchmark records. Each installation keeps its own credentials, pairing state and compiled packages locally.

## 18. Keep request details inside Kloot

Notification listeners can read the contents of private notifications even when the lock screen hides them. At this stage a generic Review action opened the matching request in the secure activity. This costs one extra tap for suggested answers. The answer handler checks the device lock for every reply, including on API 30. We removed the broadcast reply path.

## 19. Short-lived relay credentials

The original relay passed the CLI user's token to Firestore and FCM. When that user owns the project, a leaked token carries administrative permissions. The worker now asks the CLI for a short-lived token for a dedicated relay service account. A failed refresh never falls back to the operator's token. Both the HTTP client and Firestore listener use the same credentials. Every send still reads the latest watch registration.

The relay can read and delete documents in the dedicated project, send pushes and consume the APIs. It cannot change IAM or create or update documents. This distinction matters because the desktop uses Google Cloud IAM and the watch uses Firebase rules. The desktop login itself retains its existing access. See the [relay setup](KLOOT.md#relay-account) for the account boundary.

**Dependency checks.** Scan both runtime classpaths and the Android plugin classpath. Updating the app libraries alone leaves build dependencies unchanged. Test a real build after applying constraints because a successful dependency resolution does not establish binary compatibility.

## 20. Reboot and simultaneous replies

After the Windows reboot, the scheduled worker reported ready. Ubuntu started its existing user service when the distribution opened. We then upgraded both Ubuntu client copies, activated the restricted Windows login bridge and restarted the Ubuntu worker. Its package matched the Windows worker. We have yet to test a complete reboot with the upgraded Ubuntu client already installed.

We sent two synthetic PermissionRequest events through the installed launchers at the same time. Both used the real Firebase services and the updated Galaxy Watch Ultra. Neither event ran a shell command.

| Worker | Answer returned | Time until listener ready | Reported errors |
| --- | --- | ---: | ---: |
| Windows | Dark | 662 ms | 0 |
| Ubuntu on WSL | Blue | 6,441 ms | 0 |

Both answers reached the correct caller. These timings exclude launcher startup, push delivery and the time to answer. The Ubuntu PID changed between the startup check and the test. We did not establish why it changed or how much the restart contributed to latency. Check the PID and repeat with the same worker before comparing warm performance.

## 21. All single-choice options

A question with A, B and C never reached the watch because the first hook required a recommendation. The review screen now scrolls, so we can show every option in order and leave the choice to the wearer. A trailing `(Recommended)` marker adds a green background and a visible Recommended label. The watch never preselects an answer.

The encrypted reply carries the request ID and the selected index. The desktop checks that index against the original question and returns the exact original label to Claude. Command decisions use separate actions. **On laptop** and timeouts leave the decision with Claude Code.

When space is tight the client drops descriptions first. If the full list and question still exceed the payload budget, the hook leaves the entire question on the computer. Previews, ambiguous labels, multiple questions and multiple selections also stay there.

**Watch test.** Two simultaneous sample events returned B from the unmarked Windows A/B/C list and Blue (Recommended) from the Ubuntu color list. The wearer confirmed that only Blue was highlighted. Both workers reported zero errors. The offline test also checked that selecting a different option overrides the recommendation.

## 22. Question previews and configurable deadlines

A generic notification made it hard to decide whether to interrupt other work. Kloot now puts only the question text into the local preview. Notification listeners can see it. Command text stays in the secure activity. The watch supplies a redacted public version for lock screens and still checks the lock before accepting any decision.

The desktop reads [local settings](KLOOT.md#reply-windows) for each send. Questions default to 15 minutes and commands to 5. The encrypted deadline governs the listener and watch. FCM gets a matching delivery lifetime. Dismissals cover the maximum 30-minute window so that an earlier dismissal can suppress a delayed prompt. Worker, launcher and Claude hook safety limits are 1,890, 1,920 and 1,950 seconds respectively. These include startup and cleanup margins.

**Verification.** We sent a synthetic question through the Windows launcher and a simulated command through Ubuntu. Android reported nearly 15 and 5 minutes at delivery. The watch showed the question and omitted the simulated command and directory. Both markers and alerts remained after two minutes. Simulated laptop completion cleared both alerts and returned no decisions. This exercised the installed launchers and workers. A full-duration wait inside a fresh Claude session remains untested.

## 23. Direct answers for simple questions

The first tap expands the Wear OS notification. Short questions offer every choice on the card. A star marks a recommendation. Two choices leave space for **On laptop**. Commands and complex questions retain the full review step.

Each immutable action identifies a request and choice. A non-exported receiver restores that request and checks eligibility. Android requires authentication and the shared answer handler checks the lock, expiry and whether a reply was already sent. Notification access exposes quick labels and can allow an app to invoke a quick action while unlocked. Commands never get a direct decision action.

**Verified on the watch.** Two simultaneous synthetic questions returned Dark to Windows and A to Ubuntu. The wearer confirmed both taps happened directly in notifications. A long label and a simulated command each produced only the Review action. The command details remained private.

## 24. Which questions belong on the watch?

**Historical decision.** Entry 26 adds a separate opt-in background route for end-of-turn feedback.

Kloot helps Claude continue an active task when it needs a decision. A button can also suggest a new task after the turn ends. We intentionally leave those suggestions on the computer.

In the Tea/Coffee test, Claude Desktop on Ubuntu called `mcp__ccd_turn__wrap_up`. We observed `PreToolUse`, `PostToolUse` and then `Stop` while the choices were still visible. The click produced a later `UserPromptSubmit`. We saw neither `PermissionRequest` nor `Elicitation` for that prompt. This observation applies to the tested workflow. The production hook filter remains limited to `AskUserQuestion`, `Bash` and `PowerShell`.

## 25. Screenshot protection on the watch

The watch sets Android's `FLAG_SECURE` before displaying Kloot unless the wearer has enabled **Allow screenshots** in [Settings](KLOOT.md#screenshots-on-the-watch). The preference is local to the watch and applies to the whole app, including command review. Changing it updates the active window immediately. It has no effect on notification content, Firebase messages or the lock check for replies.

## 26. End-of-turn questions revisited

**Experimental, service mode only.** A Desktop test confirmed the observation in entry 24. A wrap-up finishes before a button is clicked. An asynchronous PostToolUse hook with asyncRewake can nevertheless wake the idle WSL session by returning exit 2 with feedback. Desktop acknowledged the simulated Coffee selection and left its original buttons visible. A second desktop click can still submit a new message.

The worker holds one pending follow-up per session, identified by tool use and a fresh random delivery ID. UserPromptSubmit withdraws it on ordinary input. A newer wrap-up replaces it. The watch receives a separate FCM field so older versions ignore the alert. The notification hides all options. Only an unlocked in-app selection can produce feedback, never a permission decision. The worker arbitrates cancellation locally, but async delivery cannot guarantee ordering against Desktop. See [configuration and limits](KLOOT.md#end-of-turn-questions).

**Live checks.** A watch selection reached the Ubuntu Desktop session, which acknowledged Tea. In a separate Ubuntu session a desktop answer cleared the watch alert. The Windows Java socket client returned the selected Cake label and description on stderr with code 2 in a standalone simulation. Desktop wake-up on native Windows remains unverified. The Java transport adds a JVM launch per event on Windows hosts that cannot run the native launcher. Firebase clients continue to live in the worker.

## Where to look in the code

| Question | Source |
|---|---|
| What starts each time Claude invokes Kloot? | [Service launcher](../service/launcher.go), [worker](../client/src/main/java/Worker.java) and [standalone entry point](../client/src/main/java/Kloot.java) |
| Which requests qualify, and what decision goes back? | [Hook.java](../client/src/main/java/Hook.java) |
| How are clients enrolled and hooks registered? | [Setup.java](../client/src/main/java/Setup.java) |
| Where do the deadlines, subscription and dismissal live? | [Settings](../client/src/main/java/Timeouts.java), [shared limits](../shared/src/main/java/dev/bavon/orbit/RequestWindow.java) and [relay](../client/src/main/java/CloudRelay.java) |
| How does the watch route simultaneous requests? | [CloudMessages.kt](../app/src/main/java/dev/bavon/orbit/CloudMessages.kt) |
| What can be tapped directly? | [Questions.kt](../app/src/main/java/dev/bavon/orbit/Questions.kt) and [MainActivity.kt](../app/src/main/java/dev/bavon/orbit/MainActivity.kt) |
| How are messages protected and writes restricted? | [CloudEnvelope.java](../shared/src/main/java/dev/bavon/orbit/CloudEnvelope.java) and [firestore.rules](../firebase/firestore.rules) |
| How are follow-ups handled? | [WrapUp.java](../client/src/main/java/WrapUp.java) and [LocalClient.java](../client/src/main/java/LocalClient.java) |
| Which offline checks can we repeat? | [CloudTest.java](../client/src/main/java/CloudTest.java) and [setup guide](KLOOT.md) |

## Template for the next entry

Copy this block when a decision changes. Keep earlier entries and mark them retired so the reasoning survives.

> **Date and decision number** — What changed?
>
> **Status** — Proposed, current, retired or open.
>
> **Problem** — What did we observe? What assumption did it challenge?
>
> **Choice** — What did we choose, what else did we consider, and what did we give up?
>
> **Evidence** — Which version, device and test? Real session or simulation? What remains uncertain?
>
> **Revisit when** — What new evidence would change the decision? How can we roll back?
