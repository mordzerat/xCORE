# Development

To send a change, read [CONTRIBUTING.md](../CONTRIBUTING.md) first.

## Build

Use PowerShell 7 on Windows. Set `STARSECTOR_HOME` to the Starsector 0.98.5a-RC10 folder containing `starsector-core` and `JAVA_HOME` to the JDK folder containing `bin`. Pass `-Game` or `-Jdk` to override either path for one build. Use JDK 28. The build produces Java 28 class files.

The plugin compiles against LunaLib 2.1.0 in `mods/LunaLib/jars/LunaLib.jar`. Use `-LunaLib` to point to another copy. The integration tests use LazyLib 3.0 and its Kotlin runtime in `mods/LazyLib/jars/`. Neither library is bundled or required to play.

Run from the repository root.

```powershell
./build.ps1 -Test -FastRendering
./build.ps1 -Test -FastRendering -Package
```

Both commands replace the three built JARs in this checkout. `JobQueueTest`, `JobsLifecycleTest` and `LunaConfigTest` run with normal bytecode verification. Only `JobQueueTest` runs without the game JARs. `-Package` also writes the installable ZIP and its checksum to `release/`.

`JobsLifecycleTest` runs without LunaLib or LazyLib. `LunaConfigTest` loads both libraries against an in-memory common folder and checks load order, saved overrides, restart behavior, live status messages, HUD switches and combat visuals. `LunaConfig` registers fields through `SettingsCreator` using the existing JSON defaults. Interface and visual changes apply on save. FR controls are available only when a compatible agent advertises support.

`LunaMenu` reads the active xCORE panel in LunaLib 2.1.0 to dim and disable inactive controls. It uses unsaved edits from other tabs and the visible controls without changing the startup configuration. If the panel API changes, xCORE logs a warning and skips dimming.

Run `./build.ps1 -Test` without FR to check the xCORE startup agent on RC10. The startup transformer runs before the engine loads and normalizes illegal member names for Java 28. The mod still activates its normal patches dynamically. With `-FastRendering`, FR handles these names and engine tests use the installed `starsector-core/fr.jar` instead. Add `-TestGpu` on a machine with an OpenCL graphics card to compare device output with Java and exercise the combined CPU and GPU path.

`CampaignTest` compares deterministic RC10 fixtures before and after agent attachment. The suite uses the host's actual processor count and simulates 1, 2, 16 and 24 available processors. An intentional worker exception checks serial recovery.

The build compiles the five benchmark mission scripts for testing. `CarrierBenchmarkTest` runs each definition against simulated RC10 fleets and a deterministic clock. It checks fleet balance, warm-up, suspended time, frame statistics, saved CSV rows and the pause before mission exit. Benchmark code runs only in these missions.

## How it works

| Part | Job |
| --- | --- |
| `src/plugin` | The mod itself. Loads the agent into the running game and shows the status message. |
| `src/agent` | Runs the AI on several threads. `AiPass` splits the work, `Tuner` optionally picks the combat thread count, `View` keeps what an AI sees of other ships consistent during its turn, `NearbySet` speeds up lookups. |
| `src/patcher` | Changes the game's classes in memory. Runs in its own class loader together with ASM. |

The game has already loaded its classes by then, so Java only allows changes inside method bodies. Combat and campaign transformations are separate groups. Each group checks its targets before applying changes and rolls back independently on failure. The class names it looks for are obfuscated and change between game versions.

Ships run in groups. If any wing member or station module needs the game thread, the group stays there in its original order. Custom AI, modded systems, weapon range listeners and nonstandard autofire plugins all require the game thread.

AI can inspect an opponent's weapons. Before a parallel pass the game thread snapshots range modifiers for each affected weapon. Clear these answers before serial AI runs. Leave targeting on the engine's original path for weapons with range listeners. A worker encountering a newly created weapon can request a live answer on the game thread. The game thread services requests between groups and while joining workers. An unsafe request under the combat lock, an exception or a 100 ms timeout takes the existing AI error path and keeps further AI in that battle serial. A failed snapshot falls back before dispatch. Never replay an AI that has already started.

The combat transformer checks its loader and scratch field references. A late failure disables AI workers and restores combat AI classes in one operation. Queued work drains on the game thread and battle state is released even when the cleanup hook has been removed. Independent campaign and grid patches remain installed.

Adaptive AI timing starts after 300 large passes. Each candidate gets 24 trials and needs 12 matching thread counts to qualify. If the median ratio of upper to lower quartile exceeds two, retry up to four times. Recheck after 900 passes for the first two choices, then after 3,000. Keep the current choice within 7% of the fastest. Numeric batches retain their own processor budget under the shared limit.

`Stagger` gives each AI module one turn in every 3 to 6 combat updates when at least 16 groups are active. `CombatHooks.evaluation` leaves `AttackAIModule` in its evaluation state until that turn. `CombatHooks.timer` lengthens the intervals of the threat (`ai.D`) and response (`ai.Object`) modules until theirs. Per-update commands are never skipped. The plugin publishes the choice as the `xcore.stagger` system property, so menu changes apply at once. The carrier benchmark deploys each stage over the same number of updates.

## Split AI for other mods

A mod that wraps the game's ship AI normally keeps the whole ship on the game thread. It can offer its step in two halves instead. xCORE finds them by name, so the mod needs no dependency on xCORE and keeps working without it.

```java
public ShipAIPlugin xcoreBeginAdvance(float dt) // returns the AI to advance, or null for no step
public void xcoreEndAdvance(float dt)           // follows every non-null result, even if that AI failed
```

1. Make the class and both methods public. Let the mod's own `advance` call the first half, the returned AI and the second half, so both paths stay the same.
2. In the first half, put the wrapped AI on the ship with `setShipAI`. Restore the wrapper in the second half. `BasicShipAI` refuses to run on a ship controlled by another AI.
3. Keep all mod code in the two halves. xCORE calls every first half in ship order on the game thread, runs the game's AI on the workers, then calls every second half in the same order. Other ships may therefore still have their wrapped AI installed during a half.

Only `BasicShipAI` and `FighterAI` go to workers. Any other returned AI runs on the game thread between the halves. Modded systems, range listeners and custom autofire plugins still keep the whole ship there, through the normal `advance`.

[Divisions: Command and Control](https://github.com/mordzerat/Divisions-Command-and-Control-Mod-for-Starsector) uses this. `SplitAiTest` covers the order, failures and restored wrappers, and runs the installed Divisions JAR when there is one. Use `-Dxcore.testDivisions` to point the test at another JAR.

## Combat batches

Combat grids and range searches are calculated on the CPU. `CombatBatch` uses one thread below 32,768 grid objects or 65,536 range candidates, where handing work to other threads costs more than it saves.

The optional GPU handles distances and trade. `GpuRouter` keeps two size bands per doubling for each GPU operation. The size is the number of items, or active offers in the second half for trade. Five CPU samples and five split samples are collected across calls, without repeating game work. Timing starts on packed input and ends when the caller has its result. The comparison covers the device snapshot, submission, CPU prefix, readback and validation. It excludes shared input gathering and later engine work.

The GPU needs a median saving above 10% and 1 microsecond to win a band. An existing win needs more than 4% and 1 microsecond to stay active. Each band samples again after 256 eligible calls on the GPU or 1,024 on CPU. Late results immediately trigger CPU routing. Missing capacity contributes no timing. `GpuRouter.summary()` reports each observed band's lower bound, medians in nanoseconds, completed comparisons and misses.

`GpuProfile` loads a matching profile after the GPU self-tests and before accepting work. When `com.fs.starfarer.settings.paths.saves` is set, writes go to `common/xCORE/` under that directory. A missing profile can be imported from the mod's `profiles/` directory, which remains the fallback for launchers without the saves property. The file name uses a digest of the card's name, vendor, memory, OpenCL version and driver version, the platform, JVM feature version, available processors, CPU settings and profile format version. The raw device ID stays in memory. The profile includes the last CPU or GPU decision, medians, comparison and miss counts, unfinished samples and the remaining calls until the next probe. No game state is stored.

The background writer checks for changes every 30 seconds and flushes at normal shutdown. It snapshots each band under its own lock, then writes a temporary file and atomically replaces the previous file. Reads check the size, checksum, version, device key and band data before installing any state. Bump `GpuProfile.VERSION` when changing how timings or bands are interpreted. Keep profiles out of release archives.

`GridPatcher` checks RC10's grid coordinate arithmetic before installing its hooks. `GridWork` predicts the four cell indices from copies of plain position and radius fields. Grid construction invalidates earlier predictions. A changed position, radius or grid geometry sends that insertion through the original arithmetic.

`RangePatcher` checks the loader, class file checksums, method signatures and range calls for each supported utility. `RangeWork` keeps candidates in order and uses the radius rules of the original overload. Unknown entity types use the original list. None of these utilities is a runtime dependency.

`BattleTest` compares grid cells and list order before and after agent attachment. When the supported mod JARs are present, it loads the range methods in a separate class loader. The device test checks the distance and trade kernels against Java, including batches that end partway through a work group.

## Mod integration checks

`-TestMods` adds a full compatibility test for the specific mod builds listed in [Mod coverage](MODS.md). Use this switch only with that set of installed JARs. It reads installed JARs including disabled mods through a separate class loader and leaves launcher settings unchanged. Combine it with `-FastRendering -TestGpu` to exercise the GPU on the host and the CPU path with two logical processors.

`ModTest` verifies transformed bytecode with the JDK class file verifier and compares live fixtures before and after agent attachment. It also checks changed coordinates, nested traversal, unsupported object types and stable ties. To support a new version, review the affected arithmetic and traversal, update the class checksum only after confirming the semantics and rerun these checks.

## Shared workers

The game thread snapshots inputs and keeps all engine references. `CampaignWork` splits numerical work into disjoint ranges. xCORE reserves one thread for the caller and shares the remaining slots with Jobs API clients, combat helpers and the GPU submission thread. Jobs never wait for the game thread.

`CursorWork` validates both endpoints when consuming a predicted distance. `OrbitWork` keys directions by exact float radians. `MarketWork` retains insertion order for equal remainders and defers changes until both distributions finish. `StockWork` gives `Market.advance` only the commodities with a temporary modifier, a trade quantity or an unknown stat class. Every commodity is updated again after a temporary modifier is added anywhere and about every 0.05 days. AoTD's commodity stat receives the skipped days in one call, before any new modifier is added.

`MarketTurns` replaces the iterator of the market loop in `Economy.advance`. Markets outside the player's location that the player does not own get a turn every six steps, with the time owed since their last one. No market waits more than 0.5 campaign seconds, apart from one longer step. Time owed follows each market when the list changes. The plugin publishes the choice as the `xcore.marketTurns` system property on load and on each menu save.

`FleetWork.next` moves the fleet pair loop in `BaseLocation.advance` to the next pair with an interaction target or a station that can join a battle. It reads current state each time, because the previous pair may have started a battle. `FleetWork.far` applies the distance limits of `TacticalModule.hasEnoughStuffAround` before its other checks. Fleet data that needs a sync is then synced by the next caller, such as the fleet's own update. `HullWork` returns only hull mods whose effect overrides `BaseHullMod.advanceInCampaign`. Unsupported inputs take the original engine path.

`GpuDriver` uses the Java foreign function API and the OpenCL library installed with the graphics driver. Its private context lives on one daemon, and the kernels are OpenCL C source at the end of the file. They must give Java's single precision results bit for bit. `FP_CONTRACT OFF` keeps the compiler from fusing a multiply and an add, which would round once instead of twice. Division and square roots use OpenCL's correctly rounded option. Cards without that option do those two steps in double precision, and cards with neither are refused. Test that second path on any card with `-Dxcore.opencl.wide=true`. Results below about 1e-38 may become zero on cards that flush them. Trade matching uses integer quantities.

At startup `GpuWork` compares thousands of uneven values with Java and tries the next card if one differs. A separate snapshot protects the next frame from late results. Readback errors or a failed sample check disable the GPU for the session. A missed deadline recomputes that batch on the CPU.

## Try it in the game

The tests cannot play a battle. Before a release, fight large battles in the campaign, with and without other mods. These Java options help. Add them to `vmparams`:

| Option | Effect |
| --- | --- |
| `-Dxcore.threads=6` | Overrides the thread setting |
| `-Dxcore.bench=true` | Switches between the original and the split versions every frame and prints the time of each |
| `-Dxcore.stress=true` | Reports every failed AI step and never switches off |
| `-Dxcore.delay=true` | Adds short waits between threads, which makes rare timing errors far more likely |
| `-Dxcore.checkgrid=true` | Compares every nearby-object lookup with the original |
| `-Dxcore.failtest=600` | Makes AI steps fail from that pass on, to test the switch-off |

Use `xcore.stress` and `xcore.delay` together with more threads than cores to look for AI timing errors. The output goes to the Java console.

## Stress test background jobs

Mods opt in through [XCoreJobs](JOBS.md). The game thread queues immutable snapshots and dispatches one job per mod in rotation. A separate pool runs the calculations. Completion order can vary. The game thread checks its delivery budget after each callback, so one slow callback can exceed the 1 ms budget.

1. With many mods enabled, have several submit jobs every frame. Fill the eight slots per mod and 64 total. Check that callers handle refusals without blocking and that each mod gets turns as workers free up.
2. Pause, enter combat, return to the campaign and reload while jobs run. Check that cancelled work never calls back and that fresh jobs still complete.
3. For timing, turn off the AI diagnostic flags. With one client, repeat the same workload and mod list using `xcoreJobThreads` set to `-1` and then `0`, restarting between runs. Compare median, p95 and p99 frame times alongside submission-to-callback latency and refusal counts.

## Further reading

[Starsector Wiki](https://starsector.wiki.gg/) · [Modding guide](https://starsector.wiki.gg/wiki/Modding)
