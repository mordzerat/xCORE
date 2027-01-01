# Performance notes for Starsector's developer

Found while building [xCORE](README.md) against Starsector **0.98.5a-RC10**. Class and method names are the obfuscated ones in that build.

**How this was measured.** A 2,000 DP title-screen battle: 200 Condors and about 1,150 live fighters, on an i7-8700 (6 cores, 12 threads) and an RTX 3090. Java 28, xCORE 2.6.0-rc.1 and a Fast Rendering fork were active, so shares differ from the unmodified game. Percentages are sampled CPU time. "Worker" means xCORE's AI threads, which run code the stock game runs on its main thread. Byte counts come straight from the class files.

## Worth a look first

### 1. The line-of-fire check turns the same ship outlines thousands of times

`combat.ai.N`, the method labelled "Checking if ship hulks are in the way", calls `rotateAndTranslate` on the bounds of the blocking ship and of the target for each pair it examines. Nothing moves during the AI step, so the result is nearly always the same.

- Measured: about **27,700 requests per combat update for 228 different outlines**.
- `E.String.rotateAndTranslate` was 13.6% of worker time and 3.2% of main-thread time. With a cache it fell to 0.4% and below.
- Suggestion: store the facing and position used last on the bounds object, and return early when they match.

### 2. The same check visits every large ship for every attacker and target

After the outlines were cached, this loop was the largest remaining AI cost: 14% of worker time in the loop itself, plus 10% reading whether each ship's shield is on.

- The order of the tests matters. Parent station, station slot and shield are read before the distance to the line of fire, and that distance test rejects most ships.
- The shield can only keep the radius or shrink it (×1 or ×0.8). A distance test against the full collision radius can therefore go first without changing any result.
- `com.fs.util.oOOO.super` (point to line distance) creates three `Vector2f` objects per call and takes a square root, then squares it again. Plain floats would do.

### 3. Six methods are too long for Java to compile by default

HotSpot doesn't compile methods above 8,000 bytes of bytecode unless `-XX:-DontCompileHugeMethods` is set. **The stock `vmparams` and `starsector.bat` already set it, so the standard install is covered.** Setups with their own launch options can lose it, including the Java 28 one used here.

| Method | Bytes |
| --- | --- |
| `CoreLifecyclePluginImpl.configureXStream` | 11,647 |
| `CampaignGameManager.new` | 10,741 |
| `CodexDetailPanel.showDetail` | 9,870 |
| `MarkovNames.createNames` | 8,380 |
| `CombatState.traverse` | 8,358 |
| `AttackAIModule.super` (target evaluation) | 8,146 |

Only the last one showed up as a hot spot in battle. Interpreted code was 17–21% of worker samples here.

The switch doesn't fully solve it on Java 28. The quick compiler (C1) gives up on `AttackAIModule.super` with "out of virtual registers in linear scan". The optimizing compiler (C2) needs 2–6 seconds, and its result was thrown away and rebuilt several times in a 45-second battle. Each time, the method is interpreted again until the rebuild ends. Shortening it below 8,000 bytes let it compile without the switch, but **gave no measurable FPS gain**. Splitting the method into several smaller ones should help more. That is untested.

`BasicShipAI.pickManeuver` (7,795) and `SDResolution.endStandoffInAskonia` (7,987) are close to the limit.

## Smaller items

### 4. `CombatEngine.isShipAlive` scans lists it doesn't need

For a ship that was never removed, both possible outcomes of the `List.contains` scans end in "alive". The method could return true once the hulk, hit point and `wasRemoved()` checks pass. About 0.5–0.7% of main-thread time.

### 5. `DynamicStats` looks up each key twice

`getValue` calls `containsKey` and then `get` on the same map. One `get` and a null check is enough. Not measured separately.

`getMod` and `getStat` also add missing entries to a plain `HashMap`. That is fine on one thread, but it is a data race for any mod that reads stats from several.

### 6. Engine flames make many small OpenGL calls

`combat.entities.G` was 15% of main-thread time. The cost is spread over `glPushMatrix`, `glRotatef`, `glColor4ub`, `glEnable` and short `glBegin`/`glEnd` blocks for each engine slot. Calculating the corners on the CPU and drawing all flames that share a texture and blend mode in one batch would remove most of those calls. This is an idea from reading the code and has not been tried.

### 7. Collision checks are the largest single simulation cost

`combat.E.A` took 13–16% of main-thread time in this battle. No specific fault was found.

### 8. All ships evaluate targets on the same early update

Ships deployed together also make their first heavy AI decisions together. xCORE spreads target and threat evaluation over 3–6 updates, at most 0.17 seconds late, and the opening stall got shorter. Part of that gain came from spreading the benchmark's own deployment, so the share from AI alone is unknown.

### 9. Markets update every commodity on every campaign step

`Market.advance` calls `advance` on four stats and then `reapplyEventMod` for each commodity. In a campaign with 81 markets this loop was about half of the market update, and nearly all of those stats had no temporary modifier. Checking `tempMods` once per commodity, or keeping a list of commodities with active modifiers, avoids it. xCORE does the second. Market updates went from about 1.1 to 0.55 ms per step.

### 10. The sector map filters with a list

Drawing the map calls `retainAll` with an `ArrayList`, which scans the whole list for every element. It was about 30% of the map's main-thread work with 233 star systems. Passing a `HashSet` instead would avoid the scans.

### 11. Every fleet is compared with every other fleet on every step

The "Checking combat initiation" loop in `BaseLocation.advance` calls `canBeEngaged` on both fleets of every pair, and each call looks up `$canOnlyBeEngagedWhenVisibleToPlayer` in the fleet's memory. When exactly one of the two is in a battle, it also calls `Battle.getClosestInvolvedFleetTo`, which builds a new list, and then uses the answer only if the other fleet is a station.

A pair can only lead to something when one fleet targets the other, or when a station is next to a battle it can join. In a test with 1,744 fleets, 260 to 435 of them in one location, this loop was about 12% of main-thread campaign time. Testing `getInteractionTarget()` and `isStationMode()` first skips nearly all of it.

An earlier version of this note blamed `String.trim` in `Memory.getBoolean`. That was a misreading of the profile.

### 12. The tactical AI checks distance last

`TacticalModule.hasEnoughStuffAround` reads fleet points, memory and visibility for every fleet in the location, and only then drops those that are too far away. `wantsToJoin` calls it twice, on every step, for a fleet whose target is fighting. It was about 6% in the same test. Checking the distance first avoids most of it.

### 13. Empty hull mod updates

`CampaignFleet.advance` looks up every hull mod of every ship on each step to call `advanceInCampaign`, and most hull mods inherit the empty one from `BaseHullMod`. `HullVariantSpec.getAllMods` alone was about 3%.

### 14. Distant markets update on every step

`CampaignEngine.advance` updates star systems away from the player once every 60 steps, with 60 times the time. `Economy.advance` still updates every market in the sector on every step. With 715 markets that was about 17% of main-thread campaign time. Giving distant markets a turn every sixth step, with the time that passed, brought it to about 7%.

## What didn't matter

- The bundled third-party libraries took about 0.2% of main-thread battle time.
- Ship stat values are already cached well behind `needsRecompute`. A second cache on top gained nothing.
- `areFriendly` and `isAlly` are already cheap.
