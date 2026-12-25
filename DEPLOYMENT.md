# Deployment

Written for: whoever is putting ChunkBound on a server.

> **This project is supported on request.** No new work is planned after 1.0.1, but we will pick it up
> again if someone asks, or if our partner decides to run the event again.

## Target

| | |
|---|---|
| Server | Paper **26.2** (what CFC runs) |
| Java to run | **21+** |
| JDK to build | **25** |
| Plugin jar | `target/ChunkBound-1.0.1.jar` (~1.1 MB, shaded) |

## Building

StoneLib is a local Maven dependency, not published anywhere this build can reach, so it has to be
installed before ChunkBound will resolve.

```bash
cd StoneLib
mvn install                    # installs 2.3.0 into ~/.m2

cd ../ChunkBound
mvn package                    # -> target/ChunkBound-1.0.1.jar
```

Both build with JDK 25 and both **emit Java 21 bytecode**, so the jars load on a Java 21
server. `mvn -o` works once the dependencies are cached.

### If the shade step fails

`Unsupported class file major version 69` means the shade plugin's bundled ASM predates Java 25.
The pom pins ASM 9.9.1 into the plugin for this reason. Expect to raise it again at Java 26.

## Deploying

**By hand.** There is no CI in this fleet - no repo has workflows, and the only automation in the
shared `.github` folder is leftover hooks from a Copilot Java-upgrade run.

```bash
# stop the server first: the plugin writes its state files on disable,
# and copying over a running jar loses whatever it was about to save
cp target/ChunkBound-1.0.1.jar /path/to/server/plugins/
```

Then start the server and **read the startup block**. It prints the config summary, the parsed
schedule window, the current phase, the border diameter, which dimensions have been reached and
which End route was chosen. If the schedule could not be parsed it says so in a box of `SEVERE`
lines - that is the one thing worth checking every single deploy, because an invented window makes
every phase boundary wrong with nothing downstream able to tell.

## Before the first real event

1. **Set the schedule.** `config.yml` → `schedule.start` / `schedule.end`, ISO-8601 with an offset.
   Verify with `/chunkbound schedule`.
2. **Look at a one-chunk border in game.** `border.yml` defaults to 16 (one chunk). Below about 48
   the vanilla border overlay renders poorly. The plugin warns rather than clamping, on purpose -
   so look at it before you open. If it reads as broken rather than dramatic, raise
   `minimum_diameter` and `starting_diameter` to 48.
3. **Decide the tier curve.** `tiers.yml` → `requirement_multiplier`. Use `0.10` for a test event
   so the first three tiers cycle in ~10 minutes; the costed curve is `1.0`.
4. **Check the kit is on.** `config.yml` → `starting_kit`. Without it, a treeless starting chunk
   means no pickaxe and the first tier can never be filled.
5. **Check the End route.** `/chunkbound portal info`. The stronghold search runs once, when
   the event opens, and can hang the server for a few seconds.

## State files

All flat files in `plugins/ChunkBound/`. Nothing leaves the world; there is no database.

| File | Holds |
|---|---|
| `state.yml` | Gate state, locked requirement, contributions, portal decision, hub, shop stock, dimensions reached, the event-started marker |
| `points.yml` | Balances, deaths, names |
| `progress.yml` | Challenge progress and per-goal contributions |

Each carries a `store-version`; a file written by an older build is detected and logged rather than
read as if it were current.

**To re-run an event on the same world**, use `/chunkbound reset confirm` and restart. Deleting the
state files by hand also works but leaves the border wherever it was in `level.dat`.

## Already verified on a real server

**This was 1.0.0.** The 1.0.1 fixes are covered by automated tests only and have not been run on a
live server, so go through the acceptance checks below before using it for an event.

The following were run end to end against **Paper 26.2 build 124** on a fresh normal world, over
three boots, with zero exceptions:

| | Result |
|---|---|
| Plugin enable, all 9 configs | clean |
| Hub + contribution post placed, world spawn set | clean |
| Portal room placed and validated, 12 frames | clean |
| Tier 0 `BOSS` - fill, boss spawns, kill, border opens | **48 blocks**, confirmed with `worldborder get` |
| Tier 1 `CHALLENGE` - fill, challenge starts, opens | **80 blocks** |
| Tier 2 `SHARD` - fill, reaches `SHARD_AWAITED` | reached |
| `schedule simulate` 0.0 → 0.99 | all five phases, correct boundaries |
| Restart mid-run | 2 opened tiers, `SHARD_AWAITED`, portal decision and hub all restored - and the shard wait timer **continued across the restart** |
| World events | supply drop placed; second event correctly refused while one ran; tracked blocks restored on disable |
| Endgame collapse | contracts correctly (see note below) |

What is **not** covered, because it needs a game client: contributing at the post, the shop GUI,
right-clicking a questgiver, and how the one-chunk border looks.

## Acceptance checks

Run these before handing the server over.

1. **Full loop, three times** - contribute, stage one fills, stage two fires, border expands. Once
   each for `BOSS`, `CHALLENGE` and `SHARD`. `/chunkbound tier fill` completes stage one exactly as
   players would, so each variant can be reached quickly.
2. **Restart mid-run.** Contribute part of a tier, stop the server, start it again. Banked units,
   contributors, gate state, opened tiers and the portal decision must all survive. Do it again
   with a gate boss out, and again with a challenge running.
3. **`/chunkbound schedule simulate`** across 0.0 → 1.0 with no errors in console.
4. **Portal fallback**, both branches, and confirm a restart does not place a second room.
5. **Shard valve.** Reach a shard tier, leave it, and confirm the valve trips and is logged. Lower
   `shard_valve.after_seconds` to test it quickly.
6. **RuinRun still builds.** `cd ../RuinRun && mvn package`. It stays pinned to StoneLib 1.3 and is
   not touched by any of this.

## A note on StoneLib versions

RuinRun uses StoneLib **1.3** (`dev.anchorlight.StoneLib`). ChunkBound uses **2.3.0**
(`dev.anchorlight.stonelib`). The package was renamed at 1.4, so the two lineages still cannot
meet - but note the *bytecode* barrier is gone: 1.4 through 2.2.0 emitted Java 25, and 2.2.1 went
back to Java 21. Only the package rename separates them now, which is an import change rather than
a platform one.

That is fine, and it is deliberate: RuinRun is frozen on 1.3 and keeps building untouched, which is
what makes "bump the shared library without breaking the other plugin" true here. **Do not try to
move RuinRun onto 2.x as part of a ChunkBound change** - that is a separate piece of work with its
own testing.
