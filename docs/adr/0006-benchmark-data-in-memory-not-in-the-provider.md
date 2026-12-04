# 0006. The benchmark's 10,000 messages are built in memory, not seeded into the provider
Date: 2026-12-04 · Status: Accepted

## Context
`06-implementation-plan.md` §1.2 states the frame budget as "10,000 seeded
messages scroll at 60 fps (Macrobenchmark)", and §1.2 as written describes the
inbox of an *emulator*, "seeded via test fixtures". Step 1.2d has to make that
measurable.

ADR-0002 settled that the Telephony provider is this app's only source of
messages. So "seeded" means one of two things: write 10,000 fabricated messages
into the system SMS store on the device the benchmark runs on, or give the app
its messages from somewhere else for the duration.

Writing them into the provider has three costs that are easy to underestimate.

The device this app is actually developed against is the maintainer's own phone,
not a lab device — step 1.1's TC-ROLE-02/03 were executed there, and 1.5's MMS
tests are marked for a real phone too. Seeding the provider there mixes 10,000
fabrications into a real inbox, where every other SMS app on the phone can see
them, and removing them again means deleting rows by a marker that has to be
exactly right. A mistake deletes real messages, and there is no undo.

Writing to the provider also needs the app to hold the SMS role, because only
the default SMS app may write there. A build full of fabricated data would have
to become the phone's real SMS app to seed itself — and would then also receive
the user's real messages.

And an emulator, which has none of those problems, cannot answer the question:
Macrobenchmark frame timings on an emulator measure the host machine's
scheduler. A 60 fps claim taken from one would not be true of a phone.

## Decision
The app gains a **`benchmark` build type** whose `AppContainer` is handed
in-memory repositories: 10,000 messages and 10,000 conversations generated from
a fixed seed. Nothing is read from or written to the Telephony provider, and the
benchmark build never asks for the SMS role.

Three things keep it out of the shipping app:

- The generator is compiled **only** into the `benchmark` variant. `src/main`
  holds a holder type (`RepositoryOverrides`) that names interfaces and nothing
  else; the function that supplies one is declared once in
  `src/noBenchmarkData/` for debug and release, where it returns null, and once
  in `src/benchmark/`, which is the only place the fabricating code exists.
- The benchmark build carries its own `applicationId`
  (`app.smsorganizer.benchmark`), so it can never be mistaken for the real app
  or be installed over it.
- It is release-like otherwise — R8, resource shrinking, non-debuggable but
  profileable — so the numbers are not a debug build's numbers.

This is checked, not assumed: a distinctive string from the generator is present
in the benchmark APK's dex and absent from both the release and the debug APK's.

## Consequences
- **These benchmarks measure the UI, not the data layer.** Compose layout,
  recomposition and scrolling under 10,000 items — not the cost of querying the
  provider or resolving 10,000 canonical addresses. Nobody should read a green
  scroll benchmark as evidence that reading the provider is fast.
- The provider read path keeps the coverage it already has: TC-READ-01..04
  against a seeded fake provider on Robolectric (docs/07 §3.6). A measurement of
  the real provider *under load* does not exist, and this ADR does not pretend
  otherwise; whoever wants that number should read §3.23 first and decide
  knowingly.
- **Cold start is not measured here**, although `08-debugging.md` previously
  implied this module would. A cold start of the benchmark build would skip the
  first provider query, which is a real part of the app's startup — so the
  number would be flattering and wrong. docs/08 now says so, and cold start
  waits for a build that reads real data.
- `MainActivity` gains one extra condition on the inbox gate
  (`|| container.showsInboxWithoutRole`), which is false in every build that
  ships. That is a line of production code existing for a benchmark, which is a
  real cost and the reason it is one line and not a mechanism.
- The benchmark module requires API 29 (the app requires 26), because
  `FrameTimingMetric` reads frame durations the platform does not report before
  that.

## Alternatives considered
- **Seed the device's provider.** The literal reading of docs/06, and the only
  option that measures the real read path under load. Rejected for v1 on the
  risk to real messages described above, not on principle: a lab device changes
  that calculation, and this ADR should be revisited if one appears.
- **Seed an emulator.** Safe and useless for a frame-rate claim.
- **Pass the fake data in through the launch intent**, guarded on the build
  being debuggable. Keeps the build config simpler, but puts the generator in
  the shipping APK and adds an input path to an exported activity — exactly the
  kind of reachable debug surface a security review should flag.
- **A product flavour instead of a build type.** Same mechanism, and it would
  multiply every other variant by two for one benchmark.
