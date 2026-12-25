# ChunkBound

A border-expansion event for the CFC Minecraft server, run during the map-reset window.

The server begins confined to a single 16x16 chunk. The world border is the spine of all
progression: everything the community does is in service of pushing it outward. The event ends with
a dragon fight.

> **This project is supported on request.** No new work is planned after 1.0.1, but we will pick it up
> again if someone asks, or if our partner decides to run the event again.
>
> What changed in each release is in [CHANGELOG.md](CHANGELOG.md).

---

## The tier pipeline

Every tier of the border is opened the same way, in two stages.

**Stage one - resources.** The community hands materials in at the contribution post until the
tier's requirement is full. This is the slow collective grind, and it is constant across every
tier.

**Stage two - one of three, authored per tier.** When stage one fills, exactly one of these fires:

| Variant | Behaviour |
|---|---|
| `BOSS` | The tier's gate boss spawns. Killing it opens the border. |
| `CHALLENGE` | A server goal or timed challenge starts. Completing it opens the border. |
| `SHARD` | Someone must hand over a **Border Shard**. |

**Stage two never begins until stage one completes.** That ordering is the design, not an
implementation detail: it means the border always opens immediately after something dramatic rather
than after a bar quietly filling, and it means a gate boss turns up at a moment the server is
watching instead of while half of it is down a mine.

Stage two is authored per tier rather than randomised, so the event has a composed rhythm. The
shipped ladder alternates boss / challenge / shard and ends on a fight.

### Anti-deadlock

A `SHARD` tier can stall - resources are in, and nobody is holding a shard. After a configurable
wait the valve trips: shards get cheaper in the shop and drop more often from crates. The trip is
logged loudly, because if it fires on every shard tier the shard economy is too tight and the
config is wrong, not the players.

Gate bosses have their own valve. Past a soft timer the fight quietly turns - the boss deals a
little less and takes a little more, capped so it never becomes trivial. Nothing is announced.

---

## Requirements and the resource mix

A tier's requirement is a weighted mix across dimensions, roughly 60-70% Overworld with the
remainder Nether and, late, a small End slice. The Overworld share is the backbone because that is
where most players are; Nether and End entries are accelerants for players who have pushed ahead.
**Nobody is ever forced through a portal to contribute meaningfully.**

Two rules make that work:

- **Dimension gating.** Nether materials only enter a requirement once a portal has actually been
  lit; End materials only once a player has set foot in the End. Tracked in one place (`DimensionState`) so the
  ladder and the goals cannot disagree about it.
- **The requirement is locked.** It is resolved exactly once, when the tier becomes active -
  unreachable dimensions dropped, population scaling applied - and then persisted and never
  recomputed. A requirement that mutated while people were contributing would read as a bug.

---

## Balance

The tier curve and the shop prices are **costed, not placeheld**, and the working is written into
the config files so it can be re-derived rather than poked at.

`tiers.yml` carries a gather-rate model - units per active player per minute - which yields ~8.6
hours of gathering inside a 72-hour event. `shop.yml` carries the earn model: roughly 1,100 points
for an engaged player over three days, with every price stated as a share of it.

The dimension split is measured by **time, not unit count**, because one netherrack is 40/min and
one diamond is 0.3/min. By time it runs 100% Overworld for three tiers and eases to 70%/68%.

It is still a model, and a model meets reality at the test event. Do not tune it by editing forty
numbers. Use the one lever:

```yaml
# tiers.yml
requirement_multiplier: 1.0    # 0.10 for a test event
```

It scales every material amount in every tier. Halve it if the grind drags; double it if tiers fall
in minutes.

---

## Commands

| Command | What it does |
|---|---|
| `/contribute` | What the current tier wants, and how far along it is |
| `/contribute all` | Hand in everything useful you are carrying |
| `/contribute <material> [amount]` | Hand in a specific material |
| `/contribute shard` | Hand over a Border Shard |
| `/points` | Your balance, deaths and total contribution |
| `/shop` | Spend points |
| `/crate [tier]` | Buy and open a loot crate |
| `/challenges` | Community goals, solo challenges, anything running now |

Staff, all under `/chunkbound` (alias `/cb`):

| Command | What it does |
|---|---|
| `status` | Everything at a glance, including every tier's state |
| `schedule` | The event window and the next phase boundary |
| `schedule simulate <0.0-1.0>` | **Force progress for testing.** Session only, never persisted |
| `tier list \| info \| force <n> \| fill` | Inspect and drive the ladder. `fill` completes stage one exactly as players would |
| `portal info \| decide \| place \| reset` | The End route |
| `shard give [player] \| valve` | Shards and the anti-deadlock valve |
| `post set \| info \| clear` | The contribution post |
| `boss list \| spawn <id> \| kill` | Bosses |
| `event list \| trigger <id>` | World events |
| `villages [discover \| adopt]` | Adopted villages and their questgivers |
| `border info \| reapply \| set <diameter> [seconds]` | Inspect, repair or override the world border |
| `points give\|set <player> <n>` | Adjust a balance |
| `reload` | Reload config and stop any running world event. Does not touch persisted state |
| `reset confirm` | Wipe all event state. Destructive |

---

## The End

The dragon stays as the end-of-event objective, so the End has to be reachable.

When the event opens, the plugin searches for the nearest stronghold and compares its distance against the
**final** border radius. If one qualifies it is adopted; if not, a portal room is placed. Which
branch was taken is logged.

Two things this gets right that are easy to get wrong:

- **Idempotency.** The decision is persisted, so a restart never searches again and never places a
  second portal room.
- **One coordinate.** Whatever is decided, the chosen coordinate is persisted and *everything*
  reads it from there - the frame goal, the validation, the staff commands. Counting eyes at a
  fixed config coordinate would watch an empty patch of ground if a real stronghold were adopted
  instead. In an adopted stronghold, and for frames players place themselves, no coordinate is
  needed: the listener fires wherever a frame is placed or used.

The stronghold search is a main-thread structure lookup and can hang the server for a few seconds
on a fresh world. It runs once, behind the persisted decision.

---

## What this is not

**This is not the ChunkBound prototype.** None of its code is used. The concept and the Border
Shard item design were kept; everything else was built fresh. The prototype had no persistence at
all, a challenge system that only ever counted oak logs regardless of config, an empty listener
class, and a README describing an ability registry that existed nowhere in the source.

**This is not a fork of RuinRun.** RuinRun 1.0.0 is shipped, in use for Three Days of Ruin, and
must keep working. It is a *reference implementation*. Each piece was ported deliberately, and
where a piece turned out to be generic it went into **StoneLib** rather than being copied here.

### What moved to StoneLib

New in StoneLib **2.2.x**, all additive:

| Package | What moved |
|---|---|
| `clock` | `EventClock` - two timestamps in, normalised progress `p` out, plus the simulate hook. `EventWindow` handles the config parsing, including the `Date` that YAML produces for an unquoted timestamp |
| `scaling` | `Scaling` / `ScaledTarget` - population scaling with clamps and a progress floor. `PopulationWindow` supplies the reference count as a trailing **peak**, so logging off does not shrink a shared goal |
| `shop` | `ShopCatalog`, `ShopView`, `ShopStock` - the config-driven GUI engine, pagination, click routing, limited stock and the purchase ordering |
| `yaml` | `YamlStore` - flat-file state with a schema-version guard. Deliberately **not** the `storage` module, which is the SQLite path |
| `world` | `Terrain` - heightmap-aware placement on generated terrain |
| `display` | `Bars` and `ProgressBars` - text bars and radius-scoped bossbars |
| `sound` | `Sounds` |
| *(root)* | `ItemBuilder` gained persistent-data tagging |

The phase *names and thresholds* stayed here, in `EventPhase` and `EventSchedule`. Those encode an
opinion about how this event is paced, and a shared library that shipped them would be shipping
that opinion to every consumer. Likewise `Gear` - its tier weights are a balance decision.

### Deliberate departures from RuinRun

- **No purchased border expansion.** RuinRun sells one. Here the tier pipeline *is* the game, so an
  entry that buys past it is a bypass rather than a shortcut: if one large balance can skip a tier,
  nobody else has a reason to push the shared bar.
- **No targeted-griefing shop.** The conditionally hidden late category is kept - it is a good
  pacing tool - but what sits behind it is expensive limited-stock gear. Spending a hoarded balance
  *on another player* fights the premise of an event where the entire scoreboard is one shared bar.
- **The minimum border diameter is configurable and defaults to 16.** RuinRun hard-clamps to 48
  because the vanilla border overlay renders poorly below it. A silent clamp here would turn the
  premise of the event into a lie, so it warns instead. **Check how a one-chunk border actually
  looks in game before the event** - see `border.yml`.
- **Structures are reported, not pasted.** RuinRun pastes structures into each new ring because a
  superflat map has nothing in it. On a normal world that would put a village inside a village.
- **The superflat check is gone.** Not even a warning - a normal world is the expectation here.
- **Villages are adopted, not built.** Same reasoning as structures: RuinRun constructs villages
  because superflat has none. Here the plugin finds the real ones inside the border, names them and
  gives them a questgiver. Discovery runs when a tier opens, so villages are a concrete reward for
  expanding rather than scenery.

---

## Building

Requires **JDK 25** to build and Maven. StoneLib 2.3.0 must be installed locally first:

```bash
cd ../StoneLib && mvn install
cd ../ChunkBound && mvn package
```

The shaded jar lands at `target/ChunkBound-1.0.1.jar`.

| | |
|---|---|
| Java to **run** | 21+ |
| JDK to **build** | 25 |
| Paper | `26.2.build.123-stable` |
| StoneLib | 2.3.0 |

Those two Java rows are different questions. The jar is compiled with `<release>21</release>`, so
it loads on a Java 21 server; building needs JDK 25 only because `paper-api` 26.2 is itself Java 25
and javac has to be able to read it. Nothing here needs a language feature newer than 21, and
emitting 25 would mean the plugin refused to load on a Java 21 server before a line of it ran.

`sqlite-jdbc` is excluded, and StoneLib's `storage` module is dropped from the jar, so *no
database, nothing leaves this world* is true of the artifact and not merely of the calling code.
Flat-file state goes through StoneLib's `yaml` package, which has no driver behind it.

Guides: [PLAYER_GUIDE.md](PLAYER_GUIDE.md) for players, [ADMIN_GUIDE.md](ADMIN_GUIDE.md) for running the
event, [DEPLOYMENT.md](DEPLOYMENT.md) for building the jar and getting it onto a server.

---

## Testing

```bash
mvn test
```

Run `/chunkbound schedule simulate <p>` to drive the clock. It is session-only and never persisted,
so a simulated server is always one restart away from the truth.
