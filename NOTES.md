# NOTES

## 1. Which parts did an AI tool write? What did you change about its output, and why?

Claude wrote all of the code and tests. The decisions were mine. Before any code, I settled the schema, the write rules and the module split, and froze the interfaces between modules. During implementation I worked as the product owner: three sessions ran in parallel, one keeping the spec and docs and two each owning a module (`:data`, `:app`) in its own git worktree. For every task, one agent wrote the code and a fresh agent reviewed it, including breaking the code on purpose to check that a test would catch it (mutation testing). I set the scope, made the trade-off calls, and approved each stage. Claude also drafted the docs, these notes included; I reviewed and edited them. The day-by-day record is in [docs/devlog.md](docs/devlog.md), under "AI 協作紀錄".

Where I said no to the AI's design (each one has an ADR):

- It wanted to reserve the type rows up front so the list wouldn't jump. That can't work, because the types aren't known until the details are fetched. It also assumed 18 types, but Gen 1 only uses 17 ([0002](docs/design/0002-show-data-as-it-arrives.md)).
- It put retries inside the sync coroutine. Images need retries too, so I moved retry into an OkHttp interceptor that both use ([0004](docs/design/0004-retry-in-application-interceptor.md)).
- After an interruption, it planned to restart the whole sync and count on the HTTP cache to make that cheap. There is no cache on a first launch. Sync now skips whatever is already stored ([0003](docs/design/0003-sync-fill-missing-and-resume.md)).
- A sync result could be lost if it finished before the ViewModel existed. Its first fix was `replay = 1`, which replays old results. Its second was to track "message shown" in the repository, which pulls a screen concern into the domain. I went with exposing sync as state with a round number and letting the ViewModel decide what to show ([0006](docs/design/0006-failure-classification-and-user-messages.md)).
- It suggested Robolectric and MockWebServer. I left them out; fakes behind a `SyncStore` interface cover the same cases ([0007](docs/design/0007-tests-without-extra-libraries.md)).

The AI also got its own work wrong at times. These are the ones review caught:

- It trusted library behavior it hadn't checked. It expected Dagger's `fullBindingGraphValidation` to catch a missing provider, but a mutation showed it only catches duplicates. It also wrote a test assuming OkHttp's `Cache.urls()` throws after `delete()`. It just comes back empty, so the test never reached the code it was meant to cover.
- To fix line breaks in descriptions, it looked only at `RemoteMappers` and missed that `DomainMappers` already replaced `\n`. I caught that one.
- `TileWidthTest` calculated its expected value with the same formula as the code under test, so it could never fail. It now uses hard-coded values.
- In a manual check it took one screenshot per second, didn't see the offline Snackbar, and reported a bug. A screen recording, checked frame by frame, showed the Snackbar was on screen for about 2 seconds. The AI then said the screenshots "just skipped it". That doesn't hold up: something visible for 2 seconds can't fall between samples taken every second, so I didn't accept it (more in Q5).

## 2. Data model

One table per API resource, plus one for captures. The diagram, with notes on each column, is in [ADR 0005](docs/design/0005-table-split-and-write-semantics.md).

- `pokemon` comes from the list call. `/pokemon/{id}` fills `pokemon_detail` and `pokemon_type` in one transaction. Types get their own table because a Pokémon has one or two of them and the home screen groups by type. `/pokemon-species/{id}` fills `pokemon_species`, and `capture` rows come from the user.
- A capture has a UUID key, so the same species can be captured any number of times. Captures are ordered by `captured_at DESC, rowid DESC`.
- If a row exists, that resource has been fetched. `pendingIds()` just queries for missing rows, and nothing else decides what sync fetches.
- Every write is an upsert, never `INSERT OR REPLACE`. REPLACE deletes the row and inserts it again: with `CASCADE` that would silently delete captures, and with `RESTRICT` the write would fail. Test B3 guards this. Getting here took some back and forth, but once "upsert only" was the rule there was nothing left to weigh.

The decision that took longest was keeping `pokemon_detail` and `pokemon_species` as separate tables. I went over it twice, once while designing the schema and again when freezing the contracts, and kept them apart both times. Merging them would cause four problems:

- Most Pokémon have no pre-evolution, so `evolves_from_id = null` is normal. In a merged row, null could mean "not fetched yet" or "has none", and I'd need an extra flag per resource to tell them apart.
- Detail and species are fetched at the same time. Two upserts on the same row would each write their own columns and reset the other's to null. That only happens with certain timing, so it would be hard to reproduce.
- "Row exists = fetched" would break. If species arrived first, the row would exist and sync would treat the detail as done too. Resume depends on that rule (Q3).
- In PokéAPI one species can have several Pokémon. They are different things.

The cost is one more table, one more join on read, and `pendingIds()` checking two tables. Details are in [ADR 0005](docs/design/0005-table-split-and-write-semantics.md).

## 3. Which requirement were you least confident you had met? How did you convince yourself?

"Minimize duplicate requests, and continue after an unexpected interruption." When this breaks, nothing on screen shows it. The app would just send requests it didn't need, or keep a half-written Pokémon that never gets fetched again, and the list would look the same either way. It also depends on three things holding together across sync, the DAO and the SQL: `pendingIds()` alone decides what to fetch, each write is one transaction, and upserts never delete rows. The JVM sync tests use a fake `SyncStore`, so they can prove the logic but can't kill a real process in the middle of a sync.

So I tested the real thing on an emulator, using the OkHttp log and, later, a debug-only `PokedexSync` log of each sync round as evidence:

- Killing the app mid-sync. After ids 1–6 were stored, I killed the process and reopened the app. The first requests were 7, 8, 9, 11, 10: no list call and no repeat of 1–6. `adb shell am kill` turned out to do nothing to an app that had just gone to the background (the pid was the same afterwards), so I used `kill -9`. Without checking the pid, the test would have "passed" without testing anything.
- Reopening after sync had finished: the new process made zero requests.
- Making sure a bad response doesn't stick. A debug-only interceptor replaced the `/pokemon/25` response with `{}`. The log showed a permanent failure, the OkHttp cache journal showed that entry removed, and Pikachu was missing from Electric. After I removed the fault and went back to the app, it requested only `/pokemon/25` and its image, and Pikachu was back under Electric.
- A temporary failure that never recovers. With the debug interceptor returning 503 for `/pokemon/25`, the log showed three retries, then `retry exhausted`, and the round ended as `PartialFailure` with 302 of 303 items stored. After I removed the fault and went back to the app, the next round found exactly one detail missing, requested only `/pokemon/25`, and ended as `Success` with one item stored.
- Instrumented Room tests (B1–B5) check `pendingIds()` and that a write failing halfway leaves no row behind.
- From the log of one first launch: at most 5 requests were in flight, the same as the worker count. There were 315 responses, all 200, with no 429 or 5xx. Median latency was 260 ms, p90 800 ms, and the slowest was 9.2 s (the list call). That run also went to the background and had faults injected, so it doesn't give a clean total time.

What I didn't verify:

- I never killed the process exactly inside a transaction. A write takes milliseconds, so hitting it by hand isn't realistic, and forcing it would mostly test SQLite's own atomicity. That case relies on Room's transactions and on B2, which makes a write fail halfway by throwing an exception and checks that no row is left.
- A few seconds after the app went to the background, every request failed with `UnknownHostException`. I think API 37 restricts network access in the background, but I haven't confirmed the cause. The behavior is right either way: sync treats these failures as temporary and fills in the gaps the next time the app comes to the foreground.

## 4. What did you decide not to build? Why?

- Daily refresh. I assumed Pokémon data doesn't change. I asked in my email before the interview, but it didn't come up in the meeting and I forgot to raise it. So I designed refresh but didn't build it ([spec, round 4a](docs/spec.md)). Building it would also be mostly a Room migration rather than the request scheduling this assignment is about, and it would reopen a frozen contract. If the data does change, it would go in like this:
  - `pendingIds()` stays the only thing that decides what to fetch. After the missing rows, it would also return detail and species rows whose `fetched_at` is 24 hours old or more.
  - 24 hours matches PokéAPI's `max-age=86400`. Anything shorter would just be answered from the OkHttp cache. After that, OkHttp revalidates with the ETag, so unchanged data comes back as a cheap 304.
  - A failed refresh isn't reported to the user. The old data stays on screen and the row stays stale until the next foreground, so `SyncResult` doesn't change.
  - The schema goes from version 1 to 2 with an `AutoMigration`. Destructive migration is out because it would wipe the user's captures.
- A manual retry button. Coming back to the foreground already retries.
- Bundled seed data. When I asked, you said the point was to see how I work with the API alone. Shipping the data inside the app would skip the part being assessed.
- A mock server (MockWebServer). It would add a real HTTP round trip to the tests. Retries, `Retry-After`, 429 and 5xx are covered by JVM tests against fakes, JSON parsing is tested against saved responses, and Retrofit, OkHttp and JSON working together I checked by hand in the OkHttp log. On a device, a debug-only interceptor can force a failure for a given URL: it either replaces the response with an empty body or returns a status such as 503 or 429 without touching the network ([0007](docs/design/0007-tests-without-extra-libraries.md)).
- Robolectric, Hilt and navigation testing libraries. The only extra test library is Compose UI test, for screen behavior JVM tests can't see ([0008](docs/design/0008-compose-ui-tests.md)).
- A spacing token object. Colors, typography and corner shapes come from `MaterialTheme`, but spacing stays as inline `dp` values. Material 3 has no spacing tokens, and moving a dozen `8.dp`/`16.dp` literals into a `Dimens` object would add a lookup without making the layout easier to read.
- A circuit breaker or a global pause on 429. Retries are per request with backoff, and a full sync is about 300 requests, at most 5 at a time.

Another assumption I made without an answer: I couldn't find the unit of PokéAPI's rate limit. I capped concurrency at 5 and honor `Retry-After` up to 5 seconds.

## 5. What do you like least about what you shipped? If you had one more day, what would you change?

- Cold start is slow, and rotating shows a brief black screen on the emulator. A release build does it too. Median of 3 runs, debug vs release: cold start 10.9 s vs 8.5 s, black screen on rotation 1.75 s vs 0.75 s. The host was saturated (load 5–13.5 on 8 cores) and system processes were dropping frames as well, so I think most of it is my laptop, not the app. A later run with the load at 3–5 got the debug cold start down to 1.9–2.1 s, which backs that up. The release build had no R8, and I haven't tried a real device.
- On that slow cold start, the offline Snackbar is visible for only about 2 of its 4 seconds. Material3's `SnackbarHost` starts its `delay(4000)` as soon as the data appears, and the delay keeps counting while the main thread is stalled (material3 1.4.0, `SnackbarHost.kt`). I kept `Short` because the stall points at my machine.
- Some UI behavior is only checked by hand: moving between screens and animations. Compose UI tests (U1–U6) cover what JVM tests can't see: the Snackbars, the detail screen while species is loading, with no pre-evolution, or with an empty description, a tap on the Poké Ball capturing without opening the detail screen, and the Pocket scrolling back to a new capture but not moving when one is released. Testing the real navigation graph would need the Hilt and navigation testing libraries I chose not to add. The UI tests are also slow on this emulator (20–30 seconds per detail test), and one failed in teardown once and passed on rerun.
- Small known issues:
  - Lists keep their scroll position by item key, so rows don't jump while data arrives. The cost: when a Pokémon fetched on a later retry belongs first in its type row, it lands just off the left edge, and you have to scroll left to see it. In 3 fresh first syncs it never happened. The fix would be to keep a row pinned to its start when it was already there. I left it because it only showed up after a retry.
  - If two captures land at exactly the wrong moment, the Pocket might not scroll back to the newest card (I couldn't reproduce it at 0.2–0.7 s apart).
  - Description cleanup ignores Unicode spaces such as NBSP (I found none in the data I checked).

With one more day, I'd measure an R8 release build on a real device, add a baseline profile if the stall turns out to be the app's, and then add navigation tests.

## 6. How long did it actually take vs. the estimate from our discussion? Where did the time go?

Estimate: about 18.5 hours in our discussion, about 17 after we cut scope. That assumed someone working on it with full attention.

Actual: I can't give an honest number for my own hours. I built this with AI agents: three Claude Code sessions in parallel (a PO session and two developer sessions in separate git worktrees), each handing work to sub-agents. I checked in between other things to read reports and make decisions. For much of the elapsed time the agents were either running or waiting for me, so a stopwatch or the calendar would overstate my effort, and counting only my focused minutes would leave out the reading I did away from the keyboard. Here is what the session logs can measure:

| Measure (26–30 Nov, implementation) | Value |
| --- | --- |
| Time with at least one session working (overlaps counted once) | ~9.9 h |
| Messages I typed | about 320 |
| Messages the agent sessions sent each other (reports, queueing the emulator and Gradle) | about 430 |

The 9.9 hours already include all three sessions. Adding up each session's time on its own gives about 12.4 hours, because hours when two sessions ran at once count twice. That is roughly what the same work would have taken one session working alone, so running in parallel saved about 2.5 hours.

Before the interview there was one design discussion session: 211 messages from me and about 1.4 hours of agent time. Most of that time was me reading and thinking, which the logs can't capture.

How I counted: using the timestamps in the session logs, each agent turn runs from the message that started it to its last action. Time spent waiting for my answers is left out, and a gap of more than 30 minutes splits a turn. Time spent waiting for me to approve a command couldn't be separated out. Many of my messages are one-word replies like "ok" or "committed", so the message count isn't the number of decisions.

Where the time went:

- Less than half went into writing code. The rest was design before any code, freezing contracts, verification and docs. The contracts went quickly because the schema, write rules and module split were settled before the interview.
- Seeing the app on a device added work: matching the mock, pocket scroll and image sizing, logging write failures instead of crashing, the "Evolves from" Snackbar, an accessibility fix, and Compose UI tests, including two test-dependency conflicts on API 37 (`concurrent-futures`, `espresso-core`).
- My laptop slowed verification down. It has 8 GB of RAM, and running the emulator and Gradle together pushed it into heavy swap. So the parallel sessions had to take turns, one emulator and one Gradle build at a time, coordinated by messages between them. Under that load a debug cold start took 10–12 s instead of about 2 s, a single UI test took 20–30 s, and the emulator died twice in the middle of a check (once out of memory, once stuck behind a crash-report dialog until I restarted the machine). Several checks had to be rerun, or read frame by frame from screen recordings because screenshots missed UI that was only on screen briefly.
- Work added near the end, after the main features were done: the app now resyncs when the network comes back while it is open, the offline Snackbar waits until the list is on screen, the Pocket scroll got a UI test (U6), and I measured a release build. Two more were planned and then dropped: daily refresh (Q4) and handling Unicode spaces in descriptions (Q5).
