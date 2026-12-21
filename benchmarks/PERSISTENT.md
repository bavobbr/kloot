# Measuring a resident Kloot worker

Historical experiment with the pre-service client. The old PowerShell harness modified temporary source copies and required the corresponding JARs. It has been retired. The Java driver documents the experiment and the CSV preserves the results.

## What is timed

The driver sends a synthetic, eligible question with a unique session ID. It starts the timer before launching the fresh child or writing to the existing worker's stdin. It stops upon receiving the ready signal after the first snapshot of a new reply document. Every eligible trial uses a new request ID, a real local marker and a separate Firestore listener. We remove the listener after measuring readiness. The benchmark disables FCM sends and database deletes. It uses real authenticated reads, which consume Firestore quota.

| Output | Lifetime and work |
|---|---|
| `boot` | Time to start a worker and receive its first signal. Excludes SDK initialization. |
| `full` | Fresh JVM. Same instrumentation as entry 14. The last column is total elapsed milliseconds. |
| `process` | One persistent JVM. Construct a new relay, HTTP client, credentials and Firestore client each time. This includes the benefits of warmed classes, JIT compilation and any internal library caches. |
| `refresh` | Second persistent JVM. Retain the relay, HTTP client, Google access token and Firestore client. Fetch and decrypt the watch token every time. |
| `cached` | Same worker as refresh. Reuse its last watch token too. |
| `post` | An unmatched completion event in the shared worker. Measure through return, without a network request. |
| `resident_bytes` | One snapshot of the shared worker three seconds after the last round. Windows working set or Linux VmRSS, including shared pages. |

Trial 0 primes each configuration. Exclude it and the extra cached probe after the memory reading from steady-state statistics. The order of fresh versus persistent and refresh versus cached alternates. The Windows series finishes before the Ubuntu series starts. Trial zero for cached already benefits from refresh. Use the first refresh plus boot for a rough cold-start estimate.

## Limits

These are short, sequential, warm trials. The driver uses preconnected anonymous pipes. A real Claude hook would still have to start a small client and connect to the worker. Claude's own processing, shell launch, FCM delivery, user interaction and teardown fall outside the timed interval. No production service is installed. There is no automatic access-token refresh in this test, so keep runs short. A real service needs credential renewal, invalid-token handling, authenticated local communication, and testing after sleep, network changes and idle periods.
