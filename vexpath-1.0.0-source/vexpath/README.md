# VexPath 1.0.0 — per-bot movement addon for VexBot 3.2.5 (Minecraft 1.21.11, Fabric)

**Status: source, NOT yet built against real Minecraft, NOT yet run in a game.** Read "What is and is not verified" before you
trust anything below.

## What was actually wrong (found by reading the VexBot 3.2.5 source, not assumed)

VexBot already gives every bot its own `SwordPvpController`, `PathFollower`, `LocalPlanner`, `StrafeController` and
`ApproachStyle`. So "one global brain" is **not** true in general. The coupling lives in five specific places:

| # | Where (VexBot class) | What it does | Effect |
|---|---|---|---|
| 1 | `nav/VexNav.waypoint` | Builds one 81×H×81 Dijkstra flow field per goal and returns **the same `next[]` pointer to every bot** | Whole army walks one identical line |
| 2 | `bot/ai/ChaseSpread` | One plan per target, ranks every chaser against every other each tick | Each bot's offset depends on all the others |
| 3 | `bot/ai/SpreadOut.ENGAGED` | One timestamp **per team**: any bot hurt / within 5 blocks releases the whole 100+ team's standoff for 100 ticks | One bot's combat flips the whole army |
| 4 | `PathFollower.steerStrafe` | Turns the **body** toward the target (50°/tick) and expresses the walk as forward/strafe relative to it | Any detour = strafing or walking backward while staring at the enemy (very likely the "walks backward" bug) |
| 5 | `SwordPvpController.lookAtTarget` | Called every chase tick | Head never leaves the enemy |

## What VexPath changes (all by Mixin on VexBot's own classes, targeted by name; no VexBot jar needed to compile)

| Hook | Change |
|---|---|
| `VexNav.waypoint` (RETURN) | Each bot picks among **all strictly-downhill neighbours** of the shared field using its own personality, remembered failed cells, wall clearance and local crowding. Strictly downhill ⇒ cannot loop. Only plain flat steps are touched; jumps/climbs/doors/water/drops keep VexNav's answer. The field, its background build and caching are untouched. |
| `ChaseSpread.offsetFor` (HEAD) | Per-bot approach lane from the bot's own personality, nudged only by *local* neighbours. |
| `SpreadOut` `ENGAGED` field reads | Redirected to a per-bot facade: a bot is released only by its own contact, or by a fight it **observed** nearby plus its own reaction delay (bold bots first). |
| `PathFollower.steerStrafe` (wrap) | While the target is farther than `faceTargetWithin` (default 9) the body faces its direction of travel. Closer in, VexBot's own facing is untouched. |
| `SwordPvpController.lookAtTarget` (HEAD) | Beyond `attentionBeyond` (default 12) the head follows travel with personal-interval glances at the target and short scans; closer in (or during a glance) VexBot's own look runs. |

Personality (9 archetypes, 10 traits) is a pure function of the bot's UUID: stable for its lifetime and restarts, zero storage.
Per-bot state is fixed-size and removed on entity unload, plus a stale sweep and a hard cap (`maxBrains`).
Every hook is wrapped in a per-feature kill-switch: if VexPath throws, that one feature turns itself off and VexBot's stock
behaviour takes over; the exception never reaches VexBot's tick. All injectors use `require = 0` and the mixin config is
`required: false`, so a target that does not match is skipped with a log line rather than crashing startup.

## What is and is not verified

**Verified here (run `sim/run-all.sh`, needs JDK 21):**
- Core compiles with `-Xlint:all`, zero warnings.
- 15 property checks pass (persistence of personality, one engaged bot does not release others, staggered personal release
  times, bounded memory, spatial grid equals brute force on 1000 queries, 100k brains created/removed retain no memory, …).
  Writing them found and fixed three real bugs (a `Long.MIN_VALUE` sentinel overflow that would have *re-created the team-wide
  release*, a failure window that never opened, and an uninitialised lane).
- Route-diversity simulation of VexNav's *semantics* (not its code), 300 bots, same start cluster: distinct routes
  134 → 247 (open), 49 → 257 (wall), 49 → 241 (two-door building); army footprint ~2–5× wider; peak bots in one cell ~2× lower; everyone still arrives;
  ~1–14 µs per decision on this sandbox CPU.
- `RouteAdapter` end-to-end against a fake VexNav field in the real 81×H×81 layout: ~5,100 overrides, 0 invalid waypoints, all 300 bots
  cross a wall including through a field rebuild with a shifted origin, no leaked brains (exact counts vary a little per run: UUIDs are random).
- The Minecraft-facing code type-checks against **hand-written stubs of the APIs it uses**. That proves internal consistency only.

**NOT verified (be honest with yourself about these):**
1. It has **never been compiled against real Minecraft/Fabric**. Mojang-mapping names I used from memory (`setYHeadRot`,
   `setYRot`, `getYHeadRot`, `onGround`, `BlockPos.containing`, `distSqr`, `level()`) may need a one-line fix. CI will tell you.
2. The mixins have **never been applied to the real VexBot 3.2.5 jar.** Check `latest.log`: you want
   `VexPath found VexBot 3.2.5` and no `Mixin apply failed` lines for `vexpath.mixins.json`. The riskiest one is the `@Local long now`
   capture in `SpreadOutMixin`; if it fails only that hook is skipped.
3. **No in-game TPS/MSPT/CPU/memory numbers exist.** The 500/1000-bot stress matrix from your spec has only been done as the
   algorithm simulation above, which has no collisions, no real VexBot combat, and a baseline that models only the shared pointer.
   Do not read "2× less stacking" as a measurement of real VexBot.
4. The simulation's path-length numbers are not a claim of shorter paths: the real VexNav string-pulls and my baseline replica doesn't.
   The honest claim is "no meaningful path-length penalty".
5. In the wall and door scenarios the left/right split was already ~45/55 in the baseline (bots start at different x), so that is
   **not** evidence of improvement; the width/route-count/stacking numbers are.

## Spec chapters: honest status

| Chapters | Status |
|---|---|
| 2, 3, 4, 6, 15 (independent decisions, spreading, crowd flow) | Addressed at the 3 real coupling points above. Not re-implemented where VexBot was already per-bot. |
| 5 (curved wall avoidance) | Partly. The field already routes around walls; VexPath adds wall-clearance and look-ahead. VexBot's fallback "bump, wait 6 ticks, sidestep" in `PathFollower.reactiveChase` (used when no field exists) is **unchanged**. |
| 9 (head/body rotation) | Done for the far-chase phase only. |
| 10, 11 (personalities, imperfections) | Drive route choice, lane, engagement delay, attention, turn speed, reaction delay. They do **not** drive sprint/jump/strafe: `ApproachStyle` has no reference to its bot, so there is no clean hook; I did not fake one. |
| 7, 8 (combat movement, sprint-jump) | Untouched. VexBot has `StrafeController`, `BunnyHopController`, w-tapping. |
| 12, 13 (bridging, environment) | Untouched. VexBot has `ScaffoldController`, `TunnelController`, `WaterExit`, door/ladder/lava/web handling. Re-implementing would add a second controller, which your spec forbids. |
| 14 (memory) | Done: 8 cells, 200-tick expiry, world-coordinate keys. |
| 16 (performance) | Designed in (double-buffered grid, cached/staggered decisions, per-tick decision budget, no steady-state allocation in the core). **Unmeasured in game.** |
| 19 (config) | `config/vexpath.json`, hot-reloaded every ~5 s, no commands. |
| 20, 22 (stress tests, acceptance) | Not claimable until it has been built and run with real bots. |

## Build

`gradle.properties` pins Minecraft 1.21.11, Loader 0.18.4, Fabric API 0.141.1+1.21.11, Loom `1.14-SNAPSHOT`, Gradle 9.2.1 (what your CI used).
I could not resolve these offline; if one does not resolve, bump it to the current 1.21.11 release. Push to GitHub: the workflow first
runs the no-Minecraft checks, then `gradle build`, and uploads `build/libs/vexpath-1.0.0.jar`. Put it next to the VexBot jar.

## Config (`config/vexpath.json`)

`enabled`, `independentRoutes`, `routeSlackScale` (0 = never leave the field's optimal step), `lookAheadCells`, `routeRecheckTicks`,
`navMemory`, `spreadLanes`, `spreadRadius`, `independentEngagement`, `faceMovementWhenFar`, `faceTargetWithin`, `attention`,
`attentionBeyond`, `maxRouteDecisionsPerTick`, `maxBrains`. Each feature has its own switch so you can bisect a problem in game.

## Known limitations

- Per-bot lanes shift goals, and VexNav builds one field per distinct goal (cap 48, built off-thread). If fields churn, lower `spreadRadius`.
- The spatial grid is shared across dimensions (neighbours in other dimensions are counted).
- `lookAtTarget` is also called right after a pearl throw (12–36 blocks); the attention model can replace that frame's look. If pearl aim looks off, set `attention` to `false`.
- Only VexBot **3.2.5** was read. Other versions log a warning and unmatched hooks are skipped.
