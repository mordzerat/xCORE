# Development

To send a change, read [CONTRIBUTING.md](../CONTRIBUTING.md) first.

## Build

Use PowerShell 7 on Windows. Set `STARSECTOR_HOME` to the Starsector 0.98.5a-RC10 folder containing `starsector-core` and `JAVA_HOME` to the JDK folder containing `bin`. Pass `-Game` or `-Jdk` to override either path for one build. JDK 17 and newer compilers such as JDK 28 can target the game's Java 17 runtime with `--release 17`.

Run from the repository root.

```powershell
./build.ps1 -Test
./build.ps1 -Test -Package
```

Both commands replace the three built JARs in this checkout. `JobQueueTest` and `JobsLifecycleTest` run with normal bytecode verification. Only `JobQueueTest` runs without the game JARs. `-Package` also writes the installable ZIP and its checksum to `release/`.

On Java 28, `PatchTest` can fail with `ClassFormatError` on RC10's obfuscated field names. If your launcher uses Fast Rendering, run `./build.ps1 -Test -FastRendering` to load the installed `starsector-core/fr.jar` agent for that test only.

## How it works

| Part | Job |
| --- | --- |
| `src/plugin` | The mod itself. Loads the agent into the running game and shows the status message. |
| `src/agent` | Runs the AI on several threads. `AiPass` splits the work, `Tuner` picks the thread count, `View` keeps what an AI sees of other ships consistent during its turn, `NearbySet` speeds up lookups. |
| `src/patcher` | Changes the game's classes in memory. Runs in its own class loader together with ASM. |

The game has already loaded its classes by then, so Java only allows changes inside method bodies. The patcher checks every patch before it applies any, and applies all or none. The class names it looks for are obfuscated and change between game versions.

Ships are handed out one at a time, but a fighter wing or the parts of a station stay together and in order. AI from other mods, and ships with a ship system or phase cloak from a mod, run on the main thread afterwards.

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
