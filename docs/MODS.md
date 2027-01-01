# xCORE 2.10.0-rc.1 mod coverage

The adapter tests with the GPU enabled and with two CPU threads and the GPU disabled each verified 226 hooks in 150 classes across 18 projects, with zero classes skipped. Each entry counts a call or selection step that can use xCORE when the class version, input and available workers match. The counts exclude the six LazyLib and 15 mod range methods added in 2.1.0. They measure coverage only. They do not predict frame rate or GPU utilization.

See [tested versions](../README.md#tested-versions) for Java, Mikohime, FR, LunaLib, LazyLib and startup tools. **All adapters are optional.** xCORE compares compiled classes with [known checksums](../src/patcher/xcore/patch/ModTargets.java). A build with the same version label can still differ. When a class fails the check, its original implementation stays in place.

## Versions checked

Links to mordzerat projects point to the specific releases used. The AoTD projects, AshLib and Building Menu Overhaul are **unofficial forks of Kaysaar's work**. The tests do not establish support for every upstream build. Nexerelin was installed for automated checks and disabled in the 37-mod title test.

| Project | Version | Classes | Places in code |
| --- | --- | ---: | ---: |
| [Industrial Evolution](https://fractalsoftworks.com/forum/index.php?topic=18011.0) | 5.1.d | 54 | 79 |
| [MagicLib](https://github.com/MagicLibStarsector/MagicLib/releases/tag/1.6.4) | 1.6.4 | 8 | 26 |
| [Random Assortment of Things](https://fractalsoftworks.com/forum/index.php?topic=26260.0) | 3.5.0 | 15 | 22 |
| [Nexerelin](https://fractalsoftworks.com/forum/index.php?topic=9175.0) | 0.12.3d | 19 | 20 |
| [Appro-Light](https://fractalsoftworks.com/forum/index.php?topic=9688.0) | 1.3.3 | 12 | 16 |
| [Terraforming & Station Construction](https://fractalsoftworks.com/forum/index.php?topic=17094.0) | 11.0.0 | 1 | 12 |
| [Exiled Sector](https://github.com/mordzerat/ExiledSector/releases/tag/0.15.8-RC1) | 0.15.8-RC1 | 10 | 11 |
| [Underworld](https://fractalsoftworks.com/forum/index.php?topic=11002.0) | 1.9.0b | 3 | 7 |
| [Ashes of the Domain, Vaults of Knowledge](https://github.com/mordzerat/AoTD-VaultsOfKnowledge/releases/tag/v6.0.3) | 6.0.3 | 6 | 6 |
| [Jaydee Piracy](https://fractalsoftworks.com/forum/index.php?topic=31076.0) | 6.1.0 | 4 | 6 |
| [GraphicsLib](https://fractalsoftworks.com/forum/index.php?topic=10982.0) | 1.12.4 | 2 | 3 |
| [Ashes of the Domain, Theory of Toolbox](https://github.com/mordzerat/AoTD-ToolboxTheory/releases/tag/v2.0.5) | 2.0.5 | 2 | 2 |
| [Ashes of the Domain, Dreams of Past](https://github.com/mordzerat/AoTD-DreamsOfPast/releases/tag/v3.1.2) | 3.1.2 | 1 | 1 |
| [Ashes of the Domain, Seats of Power](https://github.com/mordzerat/AoTD-SeatsOfPower/releases/tag/v3.3.3) | 3.3.3 | 1 | 1 |
| [AshLib](https://github.com/mordzerat/Kaysaar-AshLib/releases/tag/v2.3.4) | 2.3.4 | 1 | 1 |
| [Jaydee Proficiencies](https://fractalsoftworks.com/forum/index.php?topic=36201.0) | 2.1.0 | 1 | 1 |
| NEON's Ship Pack | 3.0.5.8 | 1 | 1 |
| [Ship/Weapon Pack](https://fractalsoftworks.com/forum/index.php?topic=11018.0) | 1.17.0 | 9 | 11 |

## Other projects in the title test

These releases loaded alongside xCORE. Inclusion here confirms startup only. It does not imply that xCORE patches the mod or that every feature was tested.

- [Building Menu Overhaul 2.2.3](https://github.com/mordzerat/Building-Menu-Overhaul/releases/tag/v2.2.3)
- [Against the Threat 1.2.0](https://github.com/mordzerat/Against-the-Threat/releases/tag/v1.2.0)
- [Dropamarine 0.3.16](https://github.com/mordzerat/Dropamarine/releases/tag/v0.3.16)
- [Navies of the Persean League 1.0.0](https://github.com/mordzerat/Navies-of-the-Persean-League/releases/tag/v1.0.0)
- [Persean League Additions 0.10.0](https://github.com/mordzerat/Persean-League-Additions/releases/tag/v0.10.0)
- [Quality Captains 1.7.2](https://github.com/mordzerat/QualityCaptains/releases/tag/v1.7.2)
- [SpeedPlus 1.3.0](https://github.com/mordzerat/SpeedPlus/releases/tag/v1.3.0)
- [The Nomads 1.4.11-rc7](https://github.com/mordzerat/ss-nom/releases/tag/v1.4.11-rc7)

The same test included Console Commands 4.0.9, Elite Ships and Variants 1.6.2, Junk Yard Dogs 3.7.2, Tri-Tac Expansion 0.9.9, Unknown Skies 3.0.3 and Wondrous Weapons 0.6.1.

## Mods that support split AI

These mods let xCORE run the game's AI inside their ships on workers. xCORE does not patch them. See [split AI](DEVELOPMENT.md#split-ai-for-other-mods).

- Divisions: Command and Control, in the [mordzerat fork](https://github.com/mordzerat/Divisions-Command-and-Control-Mod-for-Starsector). Covered by automated tests. A full battle has not been tested.

## What moves to workers

- In recognized loops, xCORE copies locations once it identifies the query centre. It can split distance and squared distance calculations from 128 remaining entries. Adaptive routing times these operations separately. Fixed routing allows the GPU from 512 entries. The game still runs its filters, checks both live positions and takes the original path for changed coordinates. Nested queries invalidate earlier predictions.
- LazyLib uses double-precision `Math.hypot` for some distances. CPU workers keep that arithmetic, including the neural shard selection in Random Assortment of Things. The ship on the first equal distance still wins.
- AoTD internal trade starts batching at eight commodity groups and 256 active offers. Adaptive routing learns from the number of active offers in the second half. Fixed routing requires at least 128 groups and 2,048 active offers in that half. The original caller records each transfer in order and runs the save checkpoints. Unsupported shapes and exceptionally large buffers keep the original loop.

## What stays on the original thread

Live positions, owner and visibility checks, random selections, market writes, contracts, mine spawning, collision responses and drawing remain under the original code's control. No list is shared across ticks. Small inputs, a busy GPU or a missing driver have a CPU path.

The headless checks exercise actual trade records, system radius, anomaly placement and mine clearance. They also verify the transformed classes and compare CPU and device results. A loaded class can contain paths that never run during a particular campaign.
