# xCORE 2.4.0-rc.1 mod coverage

The new adapters cover 226 places in 150 classes across 18 projects. Each entry counts a call or selection step that can use xCORE when the class version, input and available workers match. The counts exclude the six LazyLib and 15 mod range methods added in 2.1.0. They measure coverage only. They do not predict frame rate or GPU utilization.

| Project | Classes | Places in code |
| --- | ---: | ---: |
| Industrial Evolution | 54 | 79 |
| MagicLib | 8 | 26 |
| Random Assortment of Things | 15 | 22 |
| Nexerelin | 19 | 20 |
| Appro-Light | 12 | 16 |
| Terraforming & Station Construction | 1 | 12 |
| Exiled Sector | 10 | 11 |
| Underworld | 3 | 7 |
| Ashes of the Domain, Vaults of Knowledge | 6 | 6 |
| Jaydee Piracy | 4 | 6 |
| GraphicsLib | 2 | 3 |
| Ashes of the Domain, Theory of Toolbox | 2 | 2 |
| Ashes of the Domain, Dreams of Past | 1 | 1 |
| Ashes of the Domain, Seats of Power | 1 | 1 |
| AshLib | 1 | 1 |
| Jaydee Proficiencies | 1 | 1 |
| NEON's Ship Pack | 1 | 1 |
| Ship/Weapon Pack | 9 | 11 |

All adapters are optional. The tested AoTD projects and AshLib are unofficial forks of Kaysaar's work. [ModTargets.java](../src/patcher/xcore/patch/ModTargets.java) lists the exact class resources and checksums.

## What moves to workers

- In recognized loops, xCORE copies locations once it identifies the query centre. It can split distance and squared distance calculations from 128 remaining entries. Adaptive routing times these operations separately. Fixed routing allows CUDA from 512 entries. The game still runs its filters, checks both live positions and takes the original path for changed coordinates. Nested queries invalidate earlier predictions.
- LazyLib uses double-precision `Math.hypot` for some distances. CPU workers keep that arithmetic, including the neural shard selection in Random Assortment of Things. The ship on the first equal distance still wins.
- AoTD internal trade starts batching at eight commodity groups and 256 active offers. Adaptive routing learns from the number of active offers in the second half. Fixed routing requires at least 128 groups and 2,048 active offers in that half. The original caller records each transfer in order and runs the save checkpoints. Unsupported shapes and exceptionally large buffers keep the original loop.

## What stays on the original thread

Live positions, owner and visibility checks, random selections, market writes, contracts, mine spawning, collision responses and drawing remain under the original code's control. No list is shared across ticks. Small inputs, a busy GPU or a missing driver have a CPU path.

The headless checks exercise actual trade records, system radius, anomaly placement and mine clearance. They also verify the transformed classes and compare CPU and device results. A loaded class can contain paths that never run during a particular campaign.
