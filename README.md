# xCORE

**xCORE 2.10.0-rc.1** · **Starsector 0.98.5a-RC10** · **Java 28**

xCORE shares CPU time between campaign calculations, combat AI, automatic weapon targeting and background jobs from other mods. Large distance calculations and AoTD trade matching can optionally use a graphics card through OpenCL. xCORE works without Prepatcher and needs no save conversion. [Combining the two is not recommended](#prepatcher-conflicts).

[Install](#install) · [Carrier benchmark](#carrier-benchmark) · [Tested versions](#tested-versions) · [Mod and fork list](docs/MODS.md) · [Settings](#settings) · [Divisions](#divisions-command-and-control) · [Campaign](#campaign) · [Threads](#threads) · [Mod API](#background-jobs-for-other-mods) · [Questions](#questions)

## Changes in 2.10.0-rc.1

**Traveling is faster in a large campaign.**

- **Fleets:** the game compares every fleet with every other fleet on each campaign step. xCORE goes straight to the pairs that can affect each other. Fleet AI also checks distance before it looks at a far-away fleet's strength and visibility, and empty hull mod updates are skipped.
- **Markets:** colonies outside your location now update every sixth campaign step, with all the time that passed. Your own colonies and those in your location still update on every step. Turn this off under **CPU → Update distant markets in turns** in the [settings menu](#settings).
- xCORE supports the in-game Version Checker in LunaLib.

The late-game test from 2.9.0-rc.1, with 715 markets and 1,744 fleets:

| Campaign speed | In a star system, 2.9.0 → 2.10.0 | In hyperspace, 2.9.0 → 2.10.0 |
| --- | --- | --- |
| 1× | 24 → 31 FPS | 33 → 45 FPS |
| 2× | 18 → 23 FPS | 17 → 23 FPS |
| 4× | 10 → 13 FPS | 8 → 13 FPS |
| 6× | 6 → 11 FPS | 6 → 9 FPS |

At 6×, one campaign step in a star system went from 26.6 to 15.9 ms. These are single runs, and the world plays out differently each time, so part of the difference is chance. Expect a smaller gain in a normal campaign.

## Changes in 2.9.0-rc.1

**Markets cost about half as much while you travel.** The game updates four values for every commodity in every market on each campaign step, and almost none of them have anything to update. xCORE now passes only the ones that do to the game's own code. On a campaign with 81 markets, the market update went from about 1.1 to 0.55 ms per step. The gain in FPS was too small to separate from normal variation between runs, and it is largest at high campaign speeds. It works with and without Ashes of the Domain.

To see what slows down a late game, a copy of that campaign was filled to 715 markets and 1,744 fleets with about 20 fights going. About 260 fleets shared the player's star system and 430 were in hyperspace, more than a normal campaign would put there:

| Campaign speed | In a star system | In hyperspace |
| --- | --- | --- |
| 1× | 24 FPS | 33 FPS |
| 2× | 18 FPS | 17 FPS |
| 4× | 10 FPS | 8 FPS |
| 6× | 6 FPS | 6 FPS |

Fleets took about 40% of the time at 6×, markets 13% and drawing under 5%. These are single runs on an i7-8700 and an RTX 3090 with 37 mods. Fleet AI is the next target.

## Changes in 2.8.0-rc.1

- **GPU calculations are off by default.** On an RTX 3090 with an i7-8700, the CPU was faster at every batch size tested. You can [turn them on](#campaign) to try another graphics card. If you ran 2.7.0-rc.1 with LunaLib, your saved setting may still be on. Turn off **GPU → Use the GPU** and restart.
- **Combat grids and range searches stay on the CPU**, on one thread unless the batch is very large. In a 50-second title-screen battle, grid calculations took 24 ms in total, down from 203 ms. They are a small part of each frame, so this does not noticeably change FPS.
- Opening the **Combat visuals** tab in the LunaLib menu no longer crashes the game with `UnknownFormatConversionException`. This affected 2.4.0-rc.1 to 2.7.0-rc.1 with a compatible FR build.
- The **Combat GPU threshold** setting (`xcoreCombatGpuThreshold`) is gone.

## Changes in 2.7.0-rc.1

- **OpenCL replaces CUDA.** The GPU calculations no longer need an NVIDIA card. xCORE picks a graphics card with an OpenCL driver, checks its answers against Java's and stays on the CPU if they differ. It has been tested on Windows with an RTX 3090. AMD, Intel and Linux are untested, and [reports are welcome](CONTRIBUTING.md#test-another-graphics-card).
- The GPU settings have new names, so they start at their defaults: `xcoreGpu`, `xcoreAdaptiveGpu` and `xcoreCombatGpuThreshold`. GPU routing is learned again.
- **Switch to PERFORMANCE when slow**, under **Combat visuals**, uses the PERFORMANCE preset in battles that stay below 12 FPS and returns to yours above 16. It is on by default and needs the [Fast Rendering fork](https://github.com/mordzerat/starsector-render) v1.2.0-rc.5 or newer.
- Large battles reuse each ship's rotated outline within an AI update and skip ships far from a line of fire. Short 2,000 DP title-screen battles averaged 9.2 FPS, up from 8.0 in 2.6.0-rc.1 (four and three runs).
- [Performance notes](feedback.md) for the game's developer list what these battles spend their time on.

## Changes in 2.6.0-rc.1

**Stagger heavy AI work** spreads target and threat evaluations over 3 to 6 combat updates when at least 16 AI groups are active. Ships still steer, shield and fire on every update, and an evaluation runs at most 0.17 seconds late. It is on by default at 4. Change it on the **CPU** tab of the [settings menu](#settings), where it applies on save.

The [carrier benchmark](#carrier-benchmark) deploys each stage over the same number of updates and starts its timer once the fleet is complete.

In short 2,000 DP title-screen battles on a 6-core, 12-thread CPU with Fast Rendering:

| | Off, 3 runs | 4 updates, 2 runs | 6 updates, 2 runs |
| --- | --- | --- | --- |
| Slowest opening frame | 611–707 ms | 284–388 ms | 190–198 ms |
| FPS in the first 3 seconds | 7–9 | 10–11 | 10–13 |
| FPS after 10 seconds | 11–13 | 11–12 | 10–13 |

Most of the opening gain comes from spreading the benchmark's own deployment. Fleets you deploy yourself still arrive in one frame.

## Changes in 2.5.0-rc.1

Mods that wrap the game's ship AI can now [split their AI step](docs/DEVELOPMENT.md#split-ai-for-other-mods). The game's own AI runs on the workers and the mod's code stays on the game thread. Before, xCORE kept the whole ship on one core.

[Divisions: Command and Control](#divisions-command-and-control) is the first mod to support it.

## Changes in 2.4.0-rc.1

The [carrier benchmark](#carrier-benchmark) is available under **Missions**. Run one size or an escalating four-stage battle.

The optional LunaLib menu adds separate combat and campaign FPS switches, hardware readings and three visual presets when a compatible Fast Rendering agent is running. The campaign counter starts hidden. For standalone xCORE on Java 28, see the [startup option](#install).

At 128 parallel AI groups, Adaptive switches to the full Java processor budget and compares counts down to half that budget, with a minimum of three when available. At fewer than 96 groups it returns to normal tuning. A fighter wing or a station and its modules can count as one group. These thresholds count AI groups independently of deployment points.

During crowded battles xCORE reuses nearby grid and deployment results within each AI pass. It indexes long entity lists during removal, preserving their order and cleanup callbacks. Fighters and carriers that found no target retry after 0.81–1.19 simulated seconds. Target acquisition timing can change.

## Changes in 2.3.0

All nine xCORE settings are available in the optional [LunaLib menu](#settings). The combat status toggle takes effect when saved. Restart Starsector to apply performance changes.

## Changes in 2.2.6

Combat AI now tunes its thread count by default. On a 6-core, 12-thread CPU it starts with 6 threads, including the game thread, and can try up to 12. Campaign calculations, other numeric work and CUDA can use the full budget from launch.

If you kept your old settings, set `xcoreThreads` to `-1` to enable tuning. The previous default of `0` still uses all available processors from the start.

## Changes in 2.2.5

Thanks to [Oddisz (@andrzejsokolowski)](https://github.com/andrzejsokolowski) for the combat safety and thread tuning contributions in [#1](https://github.com/mordzerat/xCORE/pull/1) and [#2](https://github.com/mordzerat/xCORE/pull/2).

- Combat AI can replace a missing worker, protects more shared data and releases battle references when combat ends.
- Weapon range listeners run on the game thread. Weapons affected by them keep their normal targeting checks after ship AI has run.
- Optional AI tuning retries uneven measurements and checks early choices sooner. A single-thread AI decision leaves independent CPU batches and CUDA available.

## Install

Use [Starsector](https://fractalsoftworks.com/) **0.98.5a-RC10** with **Java 28**. Older Java runtimes cannot load this build. Fast Rendering, LunaLib and LazyLib are optional.

1. Close Starsector. [Download the xCORE install ZIP from the latest release](https://github.com/mordzerat/xCORE/releases/latest) and extract it into the game's `mods` folder. Check for `mods/xCORE/mod_info.json` and `mods/xCORE/jars/xCORE.jar`. The JAR includes all five carrier missions. If upgrading from an earlier benchmark preview, move the previous folder outside `mods` first and keep your profiles.
2. With Fast Rendering, keep its normal launch options. Without FR on the stock RC10 game JAR, add `-javaagent:../mods/xCORE/agent/xCORE-agent.jar` to the JVM options when launching from `starsector-core`. This optional startup step normalizes invalid RC10 field and method names in memory before Java 28 loads them. Remove the option before deleting the mod or switching to FR.
3. Enable **xCORE** in the launcher and start the game.

When upgrading from 2.3.0, keep `mods/xCORE/profiles/` for the first launch so xCORE can import matching GPU measurements. Back up your saves and reapply custom JSON values before the first launch with LunaLib.

## Carrier benchmark

1. Launch in windowed mode. Open **Missions** and select **xCORE - Carrier benchmark** for all four stages, or choose a single **xCORE** entry by DP. FR, LunaLib and a graphics card with OpenCL are optional.
2. Deploy the Condor and unpause. Both fleets and the camera run automatically. Use normal game speed. Pausing or opening the command map suspends the timer.
3. Read the results when combat pauses. Unpause to end the mission and return to the game.

| Combined DP | Condors per side | Total carriers | Total wings |
| ---: | ---: | ---: | ---: |
| 800 | 40 | 80 | 160 |
| 1,200 | 60 | 120 | 240 |
| 1,600 | 80 | 160 | 320 |
| 2,000 | 100 | 200 | 400 |

Each stage takes 45 seconds of active play, including 10 seconds of warm-up. The full sequence reinforces the same battle over three minutes. Individual tests start fresh. Keep resolution, speed, mods and graphics settings the same when comparing runs. Carrier hulls ignore damage, while fighters can die and respawn. The mission leaves global FPS and graphics settings alone.

Results appear in combat and in `starsector.log`. Starsector saves CSV text under `saves/common/xcore-carriers-<timestamp>.csv.data`. Import it as comma-separated text or remove the final `.data` from a copy. FPS measures active combat frame callbacks. The p95 column shows the frame time that 95% of measured frames completed within. The file also includes mean live fighter count, worst frame time and frames over 200 ms.

## Settings

With [LunaLib 2.1.0](https://github.com/Lukas22041/LunaLib/releases/tag/2.1.0) and its dependency [LazyLib 3.0](https://github.com/LazyWizard/lazylib/releases/tag/3.0) enabled, press **F2** in the campaign or open **Mod Settings** during character creation. Select **xCORE**.

| Tab | Controls | Applies |
| --- | --- | --- |
| CPU | Combat AI mode, total thread limit, campaign threads, staggering of heavy AI work and turns for distant markets | After restart. Staggering and market turns apply on save |
| GPU | OpenCL calculations and adaptive routing | After restart |
| Background jobs | Worker limit and jobs during combat | After restart |
| Interface | Combat status messages and, with compatible FR, FPS / Idle in combat, FPS / Idle in campaign and hardware readings | On save |
| Combat visuals | Full or adaptive cosmetic detail in the [FR fork](https://github.com/mordzerat/starsector-render) v1.2.0-rc.3 or newer. The automatic switch needs v1.2.0-rc.5 | On save |

**ULTRA** keeps full detail and is the default. **PERFORMANCE** targets 26 FPS, reducing new cosmetic particles down to 10%, fading small fighter glows at wide zoom and skipping new engine trails and cosmetic debris under sustained load. Existing particles keep their visibility until they expire. **CUSTOM** lets you adjust the target, minimum particle share and both effect switches. The CUSTOM controls dim for the other presets. **Switch to PERFORMANCE when slow** replaces ULTRA or CUSTOM after about a second below 12 FPS and restores it after about five seconds above 16. If the battle slows down again right away, the next return waits longer. These menu settings require LunaLib and a compatible FR build. They leave simulation settings alone.

Inactive settings are dimmed and keep their values. For example, choose **Limited** under **Background jobs** to edit the worker limit. Switching back to **Automatic** dims that field again.

Leave **Adaptive** selected to let combat AI tune its CPU use. Select **Fixed** to use a specific thread count. Choosing **Off** disables the xCORE agent and jobs. The independent FR display settings still work.

LunaLib starts with your values from `mods/xCORE/data/config/settings.json`. It stores your choices separately in `saves/common/LunaSettings/xcore.json.data` across campaigns and mod updates. **Reset** in the menu restores the current JSON defaults when you save. Without LunaLib, xCORE reads the JSON file directly.

## Tested versions

**Required for xCORE 2.10.0-rc.1** · Starsector **0.98.5a-RC10** and **Java 28**. The Windows tests used [Temurin 28+29 EA](https://github.com/adoptium/temurin28-binaries/releases/tag/jdk-28%2B29-ea-beta) in windowed mode. CPU threading works without a GPU compute driver. Each project below is optional and installed separately.

| Project and build | What it adds | What was checked |
| --- | --- | --- |
| [Mikohime 1.1.0](https://github.com/GaiusCassiusL/Starsector_Mikohime-Unofficial-Java28-Configurator/releases/tag/v1.1.0) | Unofficial Java 28 configurator by GaiusCassiusL | Windows launcher configuration and startup |
| [Fast Rendering 1.2.0-rc.6 · mordzerat fork](https://github.com/mordzerat/starsector-render) | Optional GPU and engine flame batching, atlas, FPS controls and visual presets | Automated tests, windowed startup and short title-screen battles. The [carrier benchmarks](https://github.com/mordzerat/starsector-render/blob/main/tools/benchmark/README.md) used 1.2.0-rc.3 |
| [LunaLib 2.1.0](https://github.com/Lukas22041/LunaLib/releases/tag/2.1.0) + [LazyLib 3.0](https://github.com/LazyWizard/lazylib/releases/tag/3.0) | In-game settings. LazyLib reports 3.0.0 in the launcher | Settings tests and combat presets |
| [AFAP 0.5.1](https://github.com/cyrrp/AFAP/releases/tag/v0.5.1) | Startup cache | See [FR startup notes](https://github.com/mordzerat/starsector-render#tested-versions) |
| [VRAM Optimizer 1.0.51](https://github.com/DeCEll-1/VramOptimizer/releases/tag/v1.0.51) | Texture memory management | Loaded in the 37-mod title test |
| [PatchLib 1.1.2](https://github.com/Lukas22041/PatchLib/releases/tag/1.1.2), [MagicLib 1.6.4](https://github.com/MagicLibStarsector/MagicLib/releases/tag/1.6.4) and [GraphicsLib 1.12.4](https://fractalsoftworks.com/forum/index.php?topic=10982.0) | Libraries for other mods | Loaded in the same title test |

The [cyrrp FR 1.1.1 release](https://github.com/cyrrp/starsector-render/releases/tag/v1.1.1) works with xCORE's CPU features. For **Combat visuals** and the new HUD switches, use the **mordzerat FR fork** above. After changing Mikohime settings, verify the FR version in the startup log. Keep the existing launcher options when updating FR.

See [mod coverage and exact fork links](docs/MODS.md) for the unofficial Kaysaar forks, Exiled Sector and the other projects used during testing. The title test checked startup. It does not establish full campaign compatibility. Prepatcher was absent from these tests.

### Prepatcher conflicts

The potential conflict with [StarsectorPrepatcher](https://github.com/cyrrp/StarsectorPrepatcher) is legitimate. Prepatcher and xCORE both modify fleet sensors, orbital calculations, market calculations, jump point searches and memory updates. The two have not been tested together, so combining them is not recommended for now.

- **Campaign:** If Prepatcher has already changed code that xCORE expects, xCORE can switch off all of its campaign optimizations. Combat is patched separately and may still work.
- **Startup:** On Java 28, Prepatcher must be the last `-javaagent` and can stop the game from launching if it finds an agent setup it does not support. Do not add xCORE's `-javaagent` option alongside it. Prepatcher handles the RC10 names itself.
- **Removing Prepatcher:** By default it compresses saves in a format that needs Prepatcher to load. Follow [its removal steps](https://github.com/cyrrp/StarsectorPrepatcher#saves-and-removal) and resave your campaigns before taking it out.

## Divisions: Command and Control

[Divisions](https://github.com/defarius777/Divisions-Command-and-Control-Mod-for-Starsector) by Defarius groups warships into divisions and adds its own AI around each ship. xCORE and Divisions work alone or together, and there is nothing to configure.

| Divisions build | With this xCORE |
| --- | --- |
| [mordzerat fork](https://github.com/mordzerat/Divisions-Command-and-Control-Mod-for-Starsector) | The game's AI inside Divisions' ships can use several cores |
| Original 1.3 | Works, but ships in divisions keep their AI on one core |

The fork also fixes Divisions' Warroom overlay, deployment screen and fleet size setting when Fast Rendering or xCORE's startup agent is active. Both rename some game members so they load on Java 28.

Automated tests cover the AI order, failures and both Divisions builds, with and without FR. A full battle has not been tested and the speed gain has not been measured.

## Campaign

- xCORE calculates fleet sensor cutoffs, circular orbit directions and producer and consumer shares. Large batches use multiple CPU threads.
- It skips unrelated fleet pairs, unreachable jump points, empty memory updates and commodities with nothing to update. It totals faction trade shares in one pass.
- Map selection, comm-relay system distances and nearby system, market and fleet searches calculate distances in batches, which can use the GPU if you turn it on. The game still decides visibility, selection, range and ties.
- Mod callbacks, battle initiation, economic changes and fast-forward ticks stay in game order. Workers receive numbers copied from the game.

GPU calculations are off by default, because the CPU was faster at every batch size tested on an RTX 3090 with an i7-8700. Other hardware may differ. To try them, turn on **GPU → Use the GPU** in the LunaLib menu, or set `"xcoreGpu": true` in `data/config/settings.json`, and restart. They need the OpenCL library that comes with the graphics driver and Java native access. Mikohime can supply `--enable-native-access=ALL-UNNAMED`. Look for `XCORE GPU` in the launcher output, which names the card in use. With the GPU disabled, unavailable or late, the CPU handles the calculation. No OpenCL toolkit is required.

With several graphics cards, xCORE prefers one with its own memory, then the one with the most. Add `-Dxcore.opencl.device=` and part of a card's name to the Java options to choose another.

## Adaptive GPU routing

With the GPU on, xCORE compares CPU-only time with the time to split a real batch between CPU and GPU. This includes queueing, transfers, waiting and copying results. It learns separately for distances, squared distances and AoTD trade matching. Each operation can use the GPU at some sizes and the CPU at others.

xCORE remembers its choices in `saves/common/xCORE/` when the launcher supplies the saves path. This keeps measurement updates out of AFAP's mod fingerprint. Launchers without a saves path still use `mods/xCORE/profiles/`. Changed measurements are saved every 30 seconds and on normal shutdown. A different GPU, driver version or CPU budget starts a separate profile. Switching back restores the earlier one.

During play, xCORE periodically checks its choices as the workload changes. A busy GPU leaves the call on the CPU. A missed deadline puts that size back on the CPU immediately. An unreadable profile or read-only directory still allows learning in memory. To reset learning, close the game and move the `routing-*.bin` files out of both profile folders. Set `xcoreAdaptiveGpu` to `false` and restart to use fixed limits.

## Combat grids and range searches

- Starsector builds grids to find nearby ships, missiles, asteroids and other objects. xCORE calculates the occupied cells in batches. The engine checks the current coordinates and size before using each result. It keeps control of insertion order, collision responses and damage.
- xCORE also filters lists for six LazyLib 3.0.0 range searches and five searches each in compatible builds of Ship and Weapon Pack, Underworld and NSP. The original methods still perform their final checks. Other mods calling these utilities inherit the change automatically.
- Lists below 512 entries use their original iterators. Larger ones are calculated in one batch on the CPU. Grids use extra threads from 32,768 objects and range searches from 65,536, because smaller batches finish sooner on one thread. Neither uses the GPU.
- The adapters work in memory. The mods are optional. Unrecognized utility builds keep their original searches. Look for `XCORE combat grids` and `XCORE batched ranges` in the console to see which hooks loaded.

## Calculations in other mods

These hooks load automatically for recognized builds. They require no changes to mod files. A changed class or an incompatible loader keeps the original method.

- **Ashes of the Domain** uses a separate supply and demand list for each commodity in internal trade. xCORE matches those lists in parallel, then records transfers in the original order. AoTD still sorts markets, handles saves, runs contracts and chooses external trading partners. The supported AoTD builds are unofficial forks of Kaysaar's mods.
- **Industrial Evolution** can batch distances in fleet, artillery, sensor, fog, market and system searches. **Exiled Sector** can use the same path for obstacle clearance, combat effects and fleet searches.
- **Random Assortment of Things** selects the nearest eligible neural shard in a single pass, retaining the first ship on ties. **Underworld** keeps its mine placement randomness and checks clearance against the live positions.
- [Mod coverage](docs/MODS.md) lists the compatible classes by project. The number of calls, list size and available workers determine how much runs in parallel.

## Threads

By default, combat AI starts with half the logical processors Java reports, rounded up. Crowded battles start at the full budget. A machine with 24 available threads normally starts with 12 and can use up to 24. Counts include the game thread. Smaller tasks use fewer threads. With only one processor the game keeps its original calculation paths.

Use the [settings menu](#settings) or, without LunaLib, edit `mods/xCORE/data/config/settings.json` and restart the game.

| Setting | Default | Other choices |
| --- | --- | --- |
| `xcoreThreads` | `-1` tunes combat AI automatically, starting at full capacity in crowded fights | `0` uses all available processors, `1` disables xCORE, `2` or higher selects a fixed thread count |
| `xcoreThreadLimit` | `0` adds no cap | A positive number limits the combined game thread, CPU workers, active mod jobs and GPU submissions |
| `xcoreCampaignThreads` | `0` follows the combat limit or uses available processors with adaptive tuning | `1` disables campaign patches, `2` or higher selects a campaign limit |
| `xcoreGpu` | `false` keeps all calculations on the CPU | `true` lets distance and trade batches try the GPU |
| `xcoreAdaptiveGpu` | `true` learns from timed batches | `false` restores fixed limits, including 512 points for distances |
| `xcoreStagger` | `true` | `false` evaluates every target and threat as soon as it is due |
| `xcoreStaggerFrames` | `4` | `3` to `6` combat updates to spread those evaluations over |
| `xcoreMarketTurns` | `true` updates colonies outside your location every sixth campaign step, with all the time that passed | `false` updates every market on every step |
| `xcoreShowStatus` | `true` | `false` hides the combat message |

## Background jobs for other mods

**xCORE 2.10.0-rc.1 includes Jobs API 1.** Each mod chooses which calculations to send to it.

Mods can opt in to share a pool of background workers separate from xCORE's ship AI threads. xCORE takes turns between mods so each gets a chance to run, with up to eight outstanding jobs per mod and 64 in total.

Use [`XCoreJobs.trySubmitDistances`](docs/JOBS.md#submission-and-completion) to send coordinate batches through the same CPU and GPU path as campaign searches.

1. On the game thread, copy the data the calculation needs and call `XCoreJobs.trySubmit(modId, task, success, failure)`. It returns an `Optional<Job>`. Keep the handle if present. If empty, calculate locally or defer the work.
2. A worker runs the task on the immutable copy. Keep access to Starsector objects, the UI and rendering on the game thread.
3. On a later frame, xCORE calls `success` or `failure` on the game thread. Check that the result still applies. Call `job.cancel()` to suppress pending callbacks when the view closes or the input changes. Never wait for a worker.

### Example from Exiled Sector

[Exiled Sector](https://github.com/mordzerat/ExiledSector) uses the 250 ms pause after you type to [search stashes with 256 or more rows](https://github.com/mordzerat/ExiledSector/blob/8155031a6e8191e8a609a8aba1fcd3f75485aa19/exiledsector-core/src/main/java/exiledsector/ui/socket/ItemStorageQuery.java). A worker searches copied text and returns matching row numbers. When the pause ends, the game thread applies the current filters and sort order. If xCORE is missing, busy or late, Exiled Sector runs the search locally.

It also [calculates Atlas territory and biome borders](https://github.com/mordzerat/ExiledSector/blob/8155031a6e8191e8a609a8aba1fcd3f75485aa19/exiledsector-star-charts/src/main/java/exiledsector/ui/atlas/AtlasTerritoryBorders.java) from copied map cells. The game thread draws the finished borders.

### Job settings

Use **Background jobs** in the [settings menu](#settings) or edit these JSON values without LunaLib. Restart the game after changing either setting.

| Setting | What it controls |
| --- | --- |
| `xcoreJobThreads` | `0` shares available capacity. Use `-1` to disable jobs or a positive number to limit workers. xCORE reserves one logical processor from the configured thread count for the game. |
| `xcoreCombatJobs` | `true` runs one combat job at a time. Set it to `false` to disable new jobs in combat. Campaign calculations already running can finish in the background. |

Setting `xcoreThreads` to `1` disables all three CPU features. On RC10 the jobs API can still work if the AI patch cannot load. The limits apply to participating mods. They do not restrict threads created by other mods.

## Earlier combat results

Earlier builds recorded these times for one simulation step in heavy fighting on an Intel i7-8700 with 6 threads.

| Battle | Without xCORE | With xCORE |
| --- | ---: | ---: |
| 76 vanilla ships plus fighters | 30 to 39 ms | 14 to 18 ms |
| About 90 modded ships plus fighters, 34 mods, Java 28 | 49 to 50 ms | 30 to 31 ms |

Drawing comes on top of that. Small battles barely change.

## Questions

**What stays on one core?**
Movement, collision responses, damage, missile behavior, drawing, AI added by mods (unless the mod offers [split AI](docs/DEVELOPMENT.md#split-ai-for-other-mods)), ships with modded systems, custom autofire plugins or weapon range listeners, and their wing or station groups.

**Why are the visual presets missing?**
Check the [tested versions](#tested-versions). The presets require the FR fork and the LunaLib menu. Without FR, the same xCORE build still handles CPU work and optional GPU calculations.

**Can I add or remove it during a campaign?**
It stores nothing in saves.

**Do battles play out the same?**
Ships can make decisions concurrently. In crowded battles, fighters and carriers can also take longer to retry an unsuccessful target search. With **Stagger heavy AI work** on, a target or threat evaluation in a large battle can run up to five combat updates late, about 0.17 seconds. Steering, shields and firing still run on every update.

**Does the campaign play out the same?**
With **Update distant markets in turns** on, a colony outside your location can react up to five campaign steps late, a fraction of a second. It loses no time. Your own colonies and those in your location update on every step.

**What if something goes wrong?**
If one AI step fails, xCORE skips it. If that keeps happening, it switches itself off and the game carries on with its normal AI until you restart. Look for `xCORE` in `starsector-core/starsector.log`. On a game version it does not know, it is meant to stay off and say so.

**Does it run on Linux and Mac?**
Testing has been on Windows. On Linux the optional GPU calculations look for `libOpenCL.so.1`, then `libOpenCL.so`. Your distribution may offer the OpenCL driver for your card as a separate package. Without one, xCORE uses the CPU. GPU calculations are not set up for macOS.

If you turned on GPU calculations and want to skip the driver check again, turn off **GPU → Use the GPU** in the xCORE LunaLib menu and restart. Without LunaLib, set `"xcoreGpu": false` in `data/config/settings.json`. CPU threading remains available. If errors persist, include the exact error and nearby `XCORE GPU` lines from the launcher output in a report.

## More

| Document | What is in it |
| --- | --- |
| [Development](docs/DEVELOPMENT.md) | Building, testing and how it works |
| [Development workflow](docs/workflow.md) | Planning changes, writing specifications and verifying results |
| [Jobs API guide](docs/JOBS.md) · [Java example](docs/examples/RoutePicker.java) | How to use xCORE as an optional dependency, cancel jobs and handle unavailable workers |
| [Contributing](CONTRIBUTING.md) | How to help, and the agreement that goes with it |
| [Notice](NOTICE.md) | Copyright and the additional license terms |

## License

Copyright (C) 2026 mordzerat. xCORE is free software under the [GNU Affero General Public License, version 3](LICENSE), with an exception that allows combining it with Starsector. You may use, change and pass it on. If you give a changed version to others, you must offer them its source under the same license. [NOTICE.md](NOTICE.md) has the details.

xCORE is an unofficial mod. Starsector and its assets belong to Fractal Softworks.
