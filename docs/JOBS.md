# Background jobs for mods

**xCORE 2.10.0-rc.1 keeps Jobs API 1.** Use `jars/xCORE.jar` from the xCORE ZIP as a compile-only dependency. Do not bundle the JAR or its classes with your mod. Players can leave xCORE uninstalled or [disable jobs](../README.md#background-jobs-for-other-mods). Keep a fallback for older versions that lack the API.

## Example

[RoutePicker.java](examples/RoutePicker.java) scores routes by reward minus fuel cost. Compile it from the repository root with JDK 28. Both runs print `Near`. The first simulates a disabled mod. The second tries the API with no xCORE classes on the runtime classpath, as when an older install lacks the API.

```sh
javac --release 28 -cp jars/xCORE.jar -d build/examples docs/examples/RoutePicker.java
java -cp build/examples RoutePicker
java -cp build/examples RoutePicker true
```

The command-line example uses the default package. In your mod, put both `RoutePicker` and `JobsBridge` in a package unique to your mod so other copies cannot collide. Replace `my_mod` with your mod ID.

Create one picker per panel. On the game thread, call `refresh` when the options change and `picker.close()` when the panel closes.

```java
boolean enabled = Global.getSettings().getModManager().isModEnabled("xcore");
boolean queued = picker.refresh(enabled, routes, this::showRoute);
```

Only `JobsBridge` references xCORE types. If xCORE is absent, too old or busy, `refresh` scores these few routes immediately and returns `false`. The same fallback applies when `xcoreThreads` is `1`, `xcoreJobThreads` is `-1`, or combat jobs are disabled during a battle. For expensive jobs, keep the previous result or split the fallback across frames.

Each refresh or close cancels the previous job and advances the panel's revision. Both success and failure check that revision before changing the display. The worker captures only immutable route records. Copying a list of game objects would still share those objects.

## Submission and completion

Since xCORE 2.0, mods can submit batches with `XCoreJobs.trySubmitDistances(modId, x, y, cx, cy, units, success, failure)`. Supply two equal-length float arrays and a positive, finite divisor. Use `1f` for world units. The success callback receives a float array in the same order. The method copies the coordinates before returning, so the caller can immediately reuse its arrays.

The batch uses available CPU workers and can share large inputs with the GPU if the player turns it on. Generic Java callables continue to use CPU workers. Check for this method separately if supporting older versions of Jobs API 1.

- Call `XCoreJobs.trySubmit(modId, task, success, failure)` on the game thread after the first campaign or combat frame. It returns `Optional<Job>`. An empty result means jobs are unavailable, the context is wrong, or the queue is full (eight outstanding jobs per mod, 64 total).
- xCORE takes turns dispatching jobs across mods. Each mod's jobs are dispatched in submission order (FIFO), but results can arrive out of order. Combine repeated requests and avoid retrying every frame.
- Keep calculations short and use only copied, immutable data. Avoid blocking I/O and nested thread pools. Keep game objects, `Global`, rendering and UI access on the game thread. Never wait for a worker.
- xCORE delivers results and errors on the game thread once per campaign or combat frame, including paused frames. It processes up to eight callbacks or about 1 ms of work per frame. Keep callbacks short. Check the current panel, selection and revision before applying a result. There is no delivery deadline.
- Keep the returned `Job` to call `cancel()`, `isCancelled()` or `isDone()`. Switching between campaign, combat and title, replacing the engine or reloading cancels outstanding jobs. Request fresh results when the view reopens.
- Cancellation suppresses pending callbacks. A running task still occupies its worker until it returns. In combat, a single blocked task can stall background jobs for every mod.
