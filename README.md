# xCORE

**xCORE 1.1.0** · **Starsector 0.98.5a-RC10** · [Download ZIP](https://github.com/mordzerat/xCORE/releases/download/v1.1.0/xCORE-1.1.0.zip) · [Release notes](https://github.com/mordzerat/xCORE/releases/tag/v1.1.0)

Smoother large battles in [Starsector](https://fractalsoftworks.com/). xCORE runs ship and fighter AI, and automatic weapon targeting, on several CPU cores. The unmodified game does all of this on one. It needs no other mods and no changes to the launcher.

[Install](#install) · [Recommended](#recommended-with-xcore) · [Threads](#threads) · [Mod API](#background-jobs-for-other-mods) · [Speed](#speed) · [Questions](#questions)

## Install

You need [Starsector](https://fractalsoftworks.com/) **0.98.5a-RC10**. The launcher shows your version. xCORE changes the code of this exact version and is meant to stay off on any other.

1. With Starsector closed, extract the ZIP into the game's `mods` folder. Check that `mods/xCORE/mod_info.json` exists.
2. Enable **xCORE** in the launcher and start the game.

When upgrading, back up your settings, replace the old `xCORE` folder and reapply any custom values to the new settings file. Keep a backup of your `saves` folder.

## Recommended with xCORE

xCORE works on its own. These speed up other parts of the game, and it has been tested together with all three:

| | What it helps with |
| --- | --- |
| [Mikohime](https://github.com/GaiusCassiusL/Starsector_Mikohime-Unofficial-Java28-Configurator) | Runs the game on a newer Java with tuned settings |
| [Fast Rendering (FR)](https://github.com/cyrrp/starsector-render) | Drawing, which xCORE leaves alone |
| [VRAM Optimizer](https://github.com/DeCEll-1/VramOptimizer) | Uses less graphics memory, which matters with many mods |

They are made by other people. Follow the install steps on their own pages, and pick downloads for your Starsector version.

## Threads

**You don't need to set anything.** In your first large battle xCORE times 1, 2, 3, 4, 6 and 8 threads, as many as suit your CPU, and keeps the smallest number that is close to the fastest. It checks again now and then. A short message in battle shows the result, for example:

`xCORE on: 6 threads (chosen automatically, ship AI 2.6 ms instead of 10.4 ms per frame)`

To choose yourself, change `xcoreThreads` in `mods/xCORE/data/config/settings.json` and restart the game:

| Your CPU | Try |
| --- | --- |
| 2 cores | 2 |
| 4 cores | 3 or 4 |
| 6 cores | 4 to 6 |
| 8 cores or more | 6 to 8 |

Count cores, not threads. Windows shows both in Task Manager under Performance > CPU. `0` is automatic and `1` turns xCORE off. Set `xcoreShowStatus` to `false` to hide the message.

## Background jobs for other mods

**xCORE 1.1.0 includes Jobs API 1.** Players only need to install and enable xCORE. Each mod chooses which calculations to send to it.

Mods can opt in to share a pool of background workers separate from xCORE's ship AI threads. xCORE takes turns between mods so each gets a chance to run, with up to eight outstanding jobs per mod and 64 in total.

1. On the game thread, copy the data the calculation needs and call `XCoreJobs.trySubmit(modId, task, success, failure)`. It returns an `Optional<Job>`. Keep the handle if present. If empty, calculate locally or defer the work.
2. A worker runs the task on the immutable copy. Keep access to Starsector objects, the UI and rendering on the game thread.
3. On a later frame, xCORE calls `success` or `failure` on the game thread. Check that the result still applies. Call `job.cancel()` to suppress pending callbacks when the view closes or the input changes. Never wait for a worker.

### Example from Exiled Sector

[Exiled Sector](https://github.com/mordzerat/ExiledSector) uses the 250 ms pause after you type to [search stashes with 256 or more rows](https://github.com/mordzerat/ExiledSector/blob/8155031a6e8191e8a609a8aba1fcd3f75485aa19/exiledsector-core/src/main/java/exiledsector/ui/socket/ItemStorageQuery.java). A worker searches copied text and returns matching row numbers. When the pause ends, the game thread applies the current filters and sort order. If xCORE is missing, busy or late, Exiled Sector runs the search locally.

It also [calculates Atlas territory and biome borders](https://github.com/mordzerat/ExiledSector/blob/8155031a6e8191e8a609a8aba1fcd3f75485aa19/exiledsector-star-charts/src/main/java/exiledsector/ui/atlas/AtlasTerritoryBorders.java) from copied map cells. The game thread draws the finished borders.

### Job settings

Edit `mods/xCORE/data/config/settings.json` and restart the game.

| Setting | What it controls |
| --- | --- |
| `xcoreJobThreads` | `0` uses up to two workers. Use `-1` to disable jobs or a positive number to request up to eight. xCORE reserves one logical processor from the configured thread count for the game. |
| `xcoreCombatJobs` | `true` runs one combat job at a time. Set it to `false` to disable new jobs in combat. Campaign calculations already running can finish in the background. |

Setting `xcoreThreads` to `1` disables both features. On RC10 the jobs API can still work if the AI patch cannot load. The limits apply to participating mods. They do not restrict threads created by other mods.

## Speed

Time for one simulation step in heavy fighting, on an Intel i7-8700 with 6 threads:

| Battle | Without xCORE | With xCORE |
| --- | ---: | ---: |
| 76 vanilla ships plus fighters | 30 to 39 ms | 14 to 18 ms |
| About 90 modded ships plus fighters, 34 mods, Java 28 | 49 to 50 ms | 30 to 31 ms |

Drawing comes on top of that. Small battles barely change.

## Questions

**What stays on one core?**
Movement, collisions, damage, missiles, drawing, AI added by other mods, and ships whose ship system or phase cloak comes from a mod.

**Does it work with Fast Rendering, Mikohime's Java 28, AFAP, PatchLib and VRAM Optimizer?**
It has been tested together with all of them. None of them is required.

**Can I add or remove it during a campaign?**
It stores nothing in saves.

**Do battles play out the same?**
Not exactly. Ships decide at the same time instead of one after another. The AI itself is unchanged.

**What if something goes wrong?**
If one AI step fails, xCORE skips it. If that keeps happening, it switches itself off and the game carries on with its normal AI until you restart. Look for `xCORE` in `starsector-core/starsector.log`. On a game version it does not know, it is meant to stay off and say so.

**Does it run on Linux and Mac?**
Nothing in it is made for Windows only, but it has only been tested there.

## More

| Document | What is in it |
| --- | --- |
| [Development](docs/DEVELOPMENT.md) | Building, testing and how it works |
| [Jobs API guide](docs/JOBS.md) · [Java example](docs/examples/RoutePicker.java) | How to use xCORE as an optional dependency, cancel jobs and handle unavailable workers |
| [Contributing](CONTRIBUTING.md) | How to help, and the agreement that goes with it |
| [Notice](NOTICE.md) | Copyright and the additional license terms |

## License

Copyright (C) 2026 mordzerat. xCORE is free software under the [GNU Affero General Public License, version 3](LICENSE), with an exception that allows combining it with Starsector. You may use, change and pass it on. If you give a changed version to others, you must offer them its source under the same license. [NOTICE.md](NOTICE.md) has the details.

xCORE is an unofficial mod. Starsector and its assets belong to Fractal Softworks.
