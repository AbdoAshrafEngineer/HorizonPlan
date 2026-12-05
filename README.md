# HorizonPlan

Offline-first Android planner that optimises your **week** and your **day** with a native C++
Operations Research engine (simulated annealing + greedy constraint repair) called through one
flat JNI boundary. Kotlin · Jetpack Compose · Material 3 · Room · DataStore · Hilt · NDK/CMake.
No network permission, no backend, works in airplane mode. English + Arabic (full RTL).

---

## 1. Build & run (Android Studio)

1. **Android Studio**: the latest stable release that supports **AGP 9.5** (it bundles a JDK 17+).
2. **SDK Manager → SDK Platforms**: Android API **37**.
3. **SDK Manager → SDK Tools** (tick *Show Package Details*):
   - **NDK (Side by side) 29.0.14206865**
   - **CMake 3.22.1**
4. `File → Open…` the `HorizonPlan` folder and let Gradle sync (Gradle **9.6.0** via the wrapper).
5. Pick an **arm64** device or an **x86_64** emulator (API 26+) and press **Run**.

On first launch the app seeds realistic demo data (anchors, 11 tasks, 3 learning goals) and runs
"Plan my week" automatically, so the Today screen is populated immediately.

Command line:

```bash
./gradlew :app:assembleDebug          # APK with libhorizon_solver.so for arm64-v8a + x86_64
./gradlew :app:testDebugUnitTest      # JVM tests (planning logic, wire contract, ViewModels)
./gradlew :app:connectedDebugAndroidTest   # Room, real JNI solver, Compose UI (device needed)

# Native solver tests on your PC (no Android needed; fetches GoogleTest)
cmake -S native-tests -B build/native-tests && cmake --build build/native-tests -j
ctest --test-dir build/native-tests --output-on-failure
```

> Versions were checked on 5 Dec 2026 and live in `gradle/libs.versions.toml`
> (AGP 9.5.1, Kotlin 2.4.21, KSP 2.3.13, Compose BOM 2026.11.01, Room 2.8.5, Hilt 2.60.1,
> compileSdk/targetSdk 37, minSdk 26). If Studio suggests newer patch versions, accept them.
> AGP 9 has built-in Kotlin, so the `org.jetbrains.kotlin.android` plugin is intentionally absent.

---

## 2. Architecture

```
ui/            Compose screens (stateless) + @HiltViewModel (StateFlow<UiState>, UDF)
  today/ week/ backlog/ settings/ navigation/ theme/ common/
domain/        Pure Kotlin – no Android imports
  model/       Task, Anchor, LearningGoal/Module, ScheduledBlock, UserSettings, diagnostics
  planning/    PlanItemFactory (chunking, learning sessions), AnchorExpander, PlanningCoordinator
  engine/      SchedulerEngine interface + request/response types
  repository/  Repository + TimeProvider interfaces
data/          Room (entities, DAOs, converters), DataStore settings, repositories,
               NativeSchedulerBridge (JNI) + NativeContract (flat wire format), seed data
app/src/main/cpp/
  solver.h/.cpp      pure C++17 OR engine (host-testable)
  flat_codec.h/.cpp  flat int-array encode/decode (host-testable)
  jni_bridge.cpp     thin JNI layer -> libhorizon_solver.so
native-tests/  GoogleTest suite for the solver and the codec
```

- **Single source of truth**: Room. The schedule is derived data: every optimisation reads a
  consistent snapshot (IO dispatcher), solves on `Dispatchers.Default`, and writes the result
  in **one transaction**. A mutex serialises planning so rapid taps cannot interleave.
- **One JNI crossing per solve**: `IntArray` in, `IntArray` out (see `NativeContract.kt` ↔
  `flat_codec.h`; a version handshake fails fast if they ever diverge).

---

## 3. The optimisation model

### Tier 1 – `solveWeek` (macro allocation, 7 days)
Decision: day `d(i) ∈ {−1 (deferred)} ∪ [earliest_i, deadline_i]` for each task chunk / learning session.

Hard constraints: Σ minutes per day ≤ free capacity (after anchors, done and pinned work, the past,
and a 10 % buffer for breaks); Σ high-load minutes per day ≤ burnout cap; no item after its
deadline; prerequisite order `d(A) ≤ d(B)` (and B cannot be scheduled if A is deferred).

Objective (maximise):
`Σ value_i − urgency_i·d(i)/7 − stability_i·[d(i) ≠ prev_i] − λ·Σ_d (u_d − ū)²`,
with `value_i = w · priorityWeight(p) · minutes/30` (priority weights 1, 2, 4, 7, 11; learning has its
own weight), and `u_d` the utilisation of day `d`.

Search: greedy construction (warm start from the previous plan) → simulated annealing
(relocate/defer and swap moves, geometric cooling) → **greedy repair with eviction** (a deferred
high-value item may displace lower-value items, which are re-inserted elsewhere).

Diagnostics per deferred item: status (`1 = deferred`, `2 = will miss its deadline`) and a reason
(over capacity, burnout cap, prerequisite, empty window, too large, no gap), plus demand vs capacity.

### Tier 2 – `solveDay` (exact start minutes, 5-minute grid)
Hard constraints: no overlap with anchors, done work, pinned blocks or each other; nothing
before "now" (re-optimise); pinned blocks are fixed; **break rule** – a run of medium/high-load
work with gaps < 10 min may not exceed 90 min, and after a 90-min run the next 10 min must be free
(an anchor counts as rest). Break blocks are emitted into the plan.

Objective: `Σ w_E · load_i · energy-hours(slot_i)` (deep work in peak energy) + value of placed
items − context-switch penalty per category change − warm-start movement penalty
`w_S·|start − prevStart|/15` − small lateness term.

Items a fragmented day cannot hold **cascade** to the next feasible day; if a piece misses out, its
same-day successors move with it.

### Determinism & speed
Fixed seed + platform-independent xorshift RNG + fixed iteration budget (12 000) ⇒ identical plans
on every device. A 15 ms wall-clock cap is only a safety net. Host timings: ~2 ms per tier for
80-item weeks / 14-item days.

---

## 4. Behaviour decisions (from the clarification round)

| Topic | Decision |
|---|---|
| Break rule | 10 min after 90 **continuous** min of load ≥ 2; any gap ≥ 10 min (incl. anchors) resets |
| Grid | 5-minute slots |
| Long tasks | Split into chained chunks of 30–90 min |
| Learning | Module has total minutes; sessions = weekly target ÷ session length; next module unlocks when done |
| Deadlines | Deadline day is usable; overdue items scheduled first and flagged red |
| Missed blocks | Auto roll-over: marked MISSED, remaining minutes kept, replanned on next run / new day |
| Horizon | Rolling 7 days; learning progress per calendar week (start day configurable, default Saturday) |
| Anchors | Overnight anchors split at midnight; dated one-off anchors supported |
| Day overflow | Pushed to the next feasible day, otherwise reported in the banner |
| Quick window | Top 3 suggestions; tapping pins it now and re-optimises the rest of today |

---

## 5. Tests

| Suite | Where | What |
|---|---|---|
| GoogleTest (26) | `native-tests/` | capacity, deadlines, prerequisites, burnout cap, eviction repair, warm start, determinism, break rule, energy alignment, batching, now-cutoff, codec layout, quick window, < 20 ms |
| JVM unit | `app/src/test` | chunking, learning sessions & week segments, anchor expansion, PlanningCoordinator (with a fake engine), NativeContract layout, Today/Week/Backlog ViewModels (Turbine) |
| Instrumented | `app/src/androidTest` | Room DAOs & converters, real JNI solver on device, Compose Today screen |

What was verified while building this project: the C++ suite (also under ASan/UBSan), the pure
Kotlin domain + contract compiled with Kotlin 2.4.21 and its JVM tests, and an end-to-end run of
`PlanningCoordinator` against the real solver loaded through JNI on a desktop JVM. The Android
module itself (Compose/Room/Hilt) has not been compiled yet. If the first Gradle sync reports
a small API mismatch, fix it as the IDE suggests.

---

## 6. Release notes

- Release builds use R8 (minify + resource shrinking); JNI and serialization keep rules are in
  `app/proguard-rules.pro`. Replace the debug signing config before publishing.
- The native library is linked with 16 KB page alignment for current Play requirements.
- `targetSdk 37` is above Play's current minimum (API 36 since 31 Aug 2026).
