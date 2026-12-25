# ChunkBound - Admin Guide

Written for: whoever is hosting the event and has the console open.

For install and build steps see [DEPLOYMENT.md](DEPLOYMENT.md). This is about running it.

> **This project is supported on request.** No new work is planned after 1.0.1, but we will pick it up
> again if someone asks, or if our partner decides to run the event again.

---

## 1. How progression actually works

Get this straight before anything else, because almost every "the border is stuck" question is
really a question about which of the two stages the server is in.

```
  STAGE ONE                        STAGE TWO                    RESULT
  ─────────                        ─────────                    ──────
  players hand in materials   ->   ONE of:                 ->   border opens
  until the requirement fills        BOSS      kill it
                                     CHALLENGE complete it
                                     SHARD     hand one over
```

**Stage two never starts until stage one is full.** Filling the bar does *not* move the border -
it summons whatever that tier's stage two is. The border moves when stage two resolves.

Which variant a tier uses is fixed in `tiers.yml`, not random. `/chunkbound status` prints every
tier, its variant, and its current state.

The six states a tier can be in:

| State | Meaning |
|---|---|
| `LOCKED` | Not its turn yet |
| `FILLING` | Taking contributions (stage one) |
| `BOSS_LIVE` | Gate boss is out |
| `CHALLENGE_LIVE` | Gate challenge running |
| `SHARD_AWAITED` | Waiting on a Border Shard |
| `OPEN` | Done |

---

## 2. Pre-event checklist

### 2.1 The schedule

`config.yml` → `schedule.start` / `schedule.end`, ISO-8601 with an offset.

```yaml
schedule:
  start: "2026-10-02T18:00:00+11:00"
  end:   "2026-10-05T18:00:00+11:00"
  timezone: "Australia/Sydney"
```

**Check it with `/chunkbound schedule`.** If the plugin could not parse these it invents a window
and shouts about it in a box of `SEVERE` lines on startup. An invented window means the death
penalty, the frontier shop, the countdown and the collapse all fire at the wrong time, and nothing
downstream can tell.

The whole event derives from those two timestamps. Fractions stretch with the run; durations before
the end do not. A three-week event has a week-long grace period but still a one-hour countdown.

### 2.2 Look at the one-chunk border

`border.yml` ships with `starting_diameter: 16` - one chunk, which is the premise of the event.

Below about 48 the vanilla border overlay renders poorly. RuinRun hard-clamps to 48 for exactly
this reason; ChunkBound refuses to clamp silently, because that would make the plugin lie about its
own headline mechanic. It warns in console instead.

**Look at it in game before you open.** If it reads as broken rather than dramatic:

```yaml
minimum_diameter: 48
starting_diameter: 48
```

### 2.3 Pick the tier curve

`tiers.yml` → `requirement_multiplier`.

| Value | Use |
|---|---|
| `1.0` | The costed curve (~8.6 h of gathering over 3 days) |
| `0.10` | **A test event** - the first three tiers inside ~10 minutes |

**Recommended for the first test: `0.10`.** Cycling the full loop three times to prove all three
stage-two variants work matters far more than proving grind length, and a one-hour test cannot tell
you anything useful about grind length anyway.

This one number scales every material amount in every tier. Use it instead of editing forty numbers.

### 2.4 Prices and the curve - costed, not guessed

Both are now derived rather than placeheld, and the working is written into the config files so you
can re-derive rather than poke:

- **`tiers.yml`** carries the gather-rate model (units per active player per minute) and the
  resulting per-tier minutes. The ladder totals ~**8.6 hours of gathering inside a 72-hour event**,
  with the rest going to stage-two fights, travel and sleep.
- **`shop.yml`** carries the earn model. An engaged player takes home roughly **1,100 points** over
  three days, and every price is a stated share of that.

The dimension split is measured by **time, not unit count** - one netherrack is 40/min and one
diamond is 0.3/min, so unit share badly overstates how much Nether work a tier really is. By time
it runs 100% Overworld for the first three tiers, easing to 70%/68% at the end.

It is still a model, and a model meets reality at the test event. Use `requirement_multiplier`
rather than editing forty numbers.

### 2.4a The one-chunk softlock - do not disable the starting kit

The event opens inside a single chunk, and a 16x16 chunk can contain **no trees**. On a normal
world that is not an inconvenience, it is a hard stop:

```
no tree -> no wood -> no crafting table -> no pickaxe -> no cobblestone
```

Every route out of tier 1 runs through a pickaxe. Deserts and badlands guarantee a treeless chunk;
other biomes manage it by chance.

Two things handle this, and both matter:

- **`config.yml` → `starting_kit`** gives every player logs, a crafting table and saplings on their
  first join, once ever. A misconfigured or empty kit falls back to a working minimum rather than
  to nothing.
- **Tier 1 asks for no wood.** Cobblestone and dirt only, both of which come out of the ground.

### 2.5 The End route

`/chunkbound portal info`.

When the event opens, or on the first start after it has, the plugin searches for the nearest stronghold and compares it against the
**final** border radius. If one qualifies it adopts it; otherwise it builds a portal room. The
console says which branch it took.

- The search is a main-thread structure lookup, and it only covers the final border radius. In practice it returned in **10 ms** on a fresh
  world, not the seconds feared.
- **In practice the placed room is what you will get.** The search is capped at the final border
  radius, which the shipped ladder puts at 720 blocks, and strongholds generate well beyond that.
  On the test seed neither ChunkBound nor vanilla `/locate` found one. The stronghold branch is
  still correct and will fire on a ladder configured to reach further - it is just not the normal
  path with these numbers. Nothing to fix; worth knowing so the log does not surprise you.
- The decision is persisted. A restart will not search again and will not place a second room.
- Whatever it decided, that coordinate is the one everything reads. Do not set
  `portal_room.x/y/z` and expect it to matter unless `use_fixed_coordinate: true`.

### 2.6 The contribution post

Placed automatically at the hub on a fresh start. If you want it somewhere else, look at the block
and run `/chunkbound post set`. Players cannot break it.

`/contribute` works with or without a post, so this is not a blocker.

### 2.7 Final checks before opening

- `/chunkbound status` - phase, border, tier states, dimensions reached, End route
- `/chunkbound schedule` - window parsed, next boundary sensible

### 2.8 End materials

A tier only asks for End materials if somebody has already entered the End when that tier starts.
The last two tiers list them. If nobody has been through by then, those tiers drop the End share and
ask for the rest.

---

## 3. Running it

### The beat sheet

| Stretch | What is happening |
|---|---|
| `p` 0 → 0.333 | Opening. Deaths are free. Early tiers are pure Overworld and should fall fast |
| `p` 0.333 | Death penalty arms - announced |
| `p` 0.333 → 0.833 | The long middle. Nether should be open by now; tiers get mixed |
| `p` 0.833 | The Frontier shop opens - announced |
| last hour | Countdown, then the border starts closing |

### Pacing rules

- **Do not force a tier just because it is slow.** Slow is the game. Force it when it is *stuck* -
  nobody online can supply what it wants, or a stage two has genuinely broken.
- **Watch the shard valve.** If it trips on every shard tier, the shard economy is too tight. That
  is a config problem, not a player problem. Raise `shard_chance` in `crates.yml` or lower
  `shard_price` in `shop.yml`.
- **Let world events fire.** They stand down automatically while a gate boss or gate challenge is
  live, so they will not step on the important fight.
- **Leave the boss alone when it looks unkillable.** Past a soft timer it quietly starts giving
  ground on its own, and the kill payout climbs. Forcing it robs the room of the win.

---

## 4. Commands

All under `/chunkbound` (alias `/cb`), permission `chunkbound.admin`.

### `/chunkbound status`
Everything at a glance: phase, `p`, time left, border diameter and whether it is animating, tiers
opened, dimensions reached, End route, reference population, and one line per tier with its state.
**Start every diagnosis here.**

### `/chunkbound schedule [simulate <0.0-1.0> | clear]`
Shows the window, the phase, the next boundary and the interval scale.

`simulate` forces progress for this session only. It is never persisted and it is cleared by a
reload or a restart. Use it to rehearse the late game, the frontier shop opening, the countdown and
the collapse without waiting.

`finished()` deliberately still consults the real clock, so a simulation can rehearse the ending
but can never actually end the event.

### `/chunkbound tier <list | info | force <n> | fill>`
- `list` - every tier and its state
- `info` - the current tier in detail, including every outstanding material
- `fill` - **completes stage one exactly as players would**, so stage two fires normally. This is
  the command you want for testing the three variants
- `force <n>` - opens a tier outright, killing any live gate boss. Broadcasts as if it were earned;
  players cannot tell. The console says it was forced

### `/chunkbound portal <info | decide | place | reset>`
- `info` - the route and a validation report to console
- `decide` - make the decision now (slow, see 2.5)
- `place` - rebuild a placed room at the decided coordinate. Preserves eyes already inserted
- `reset` - clear the decision. **The next decide will search again and can place a second room.**
  Be sure

### `/chunkbound shard <give [player] | valve>`
`give` hands out a real tagged shard. `valve` reports the gate state, the current shard price, how
long a shard tier has been waiting and whether the valve has tripped.

### `/chunkbound post <set | info | clear>`
`set` uses the block you are looking at.

### `/chunkbound boss <list | spawn <id> | kill>`
`kill` prefers the gate boss and resolves it exactly as a real kill would - payout and broadcast
included.

### `/chunkbound event <list | trigger <id>>`
`blood_moon`, `mob_wave`, `supply_drop`, `meteor`, `nether_breach`, `fog`, `spawner_tower`,
`reflection`.

### `/chunkbound villages [discover | adopt]`
- no argument - every adopted village, its questgiver and whether a quest is open
- `discover` - search inside the border now. A structure lookup, so it can take a moment
- `adopt` - adopt a village where you are standing, for a spot the search missed

Villages are **adopted, not built**. RuinRun constructs them because superflat has none; here they
generate naturally, so the plugin finds real ones inside the border, names them and presses a
villager into service as questgiver. Discovery runs automatically when a tier opens, which is what
makes expansion worth something beyond a bigger ring.

A questgiver is claimed lazily, when a player is actually nearby - a villager only exists once its
chunk is loaded, so a village adopted from a structure lookup has no giver until somebody visits.
If the giver dies, the next visitor promotes a replacement.

Quest rewards include a small **Border Shard** chance (`villages.yml` → `reward.shard_chance`).
That is a third shard source beside crates and the shop, and it is the one players can go and *do*
something about - worth raising if the shard valve keeps tripping.

### `/chunkbound border <info | reapply | set <diameter> [seconds]>`
- `info` - the current diameter and whether it is moving
- `reapply` - put the border back to what the opened tiers entitle. During the final collapse this
  undoes the collapse
- `set` - override it by hand, optionally over a number of seconds

### `/chunkbound points <give|set> <player> <amount>`

### `/chunkbound reload`
Reloads config. Does **not** touch persisted state. Also clears any active schedule simulation and
stops whatever world event is running.

### `/chunkbound reset confirm`
Stops any live boss, timed challenge or world event, then wipes points, contributions, gate state,
shop stock, dimensions, villages, the portal decision and the hub, and restarts the ladder from
tier 0. Separate permission (`chunkbound.reset`) because it is
destructive. Restart afterwards to rebuild the hub.

---

## 5. Troubleshooting

### The border is not moving

`/chunkbound status` and read the current tier's state.

- `FILLING` - working as intended. `/chunkbound tier info` shows exactly what is outstanding.
- `BOSS_LIVE` - the boss is alive. Players' action bars show distance and direction. If the boss
  entity has genuinely vanished, `/chunkbound tier force <n>`.
- `CHALLENGE_LIVE` - check `/challenges`. A failed timed challenge restarts itself.
- `SHARD_AWAITED` - nobody has handed a shard over. Check `/chunkbound shard valve`. Either wait
  for the valve, or `/chunkbound shard give <player>`.

### Stage one completed but nothing happened

Check console for `has stage_two ... with no valid reference`. A tier whose `stage_two` names
nothing it can find is opened automatically so the event is not stuck, and the problem is logged.
Fix `tiers.yml`.

### A tier is asking for materials nobody can get

The requirement is locked when the tier starts, using only dimensions the server had reached at
that moment. If it is asking for netherrack, a portal had been lit. If it is asking for something
genuinely unobtainable, that is a `tiers.yml` error - `/chunkbound tier force <n>` and fix the
config.

### "Tier locked to an EMPTY requirement"

Every material that tier asks for is in a dimension nobody has reached. Stage one is skipped and
the tier goes straight to its stage two. Fix the tier to have an Overworld section.

### A tier is only X% Overworld

A startup warning. Most players are in the Overworld, so a tier weighted away from it stalls for
everyone who has not been through a portal. Aim for 60-70%.

### The schedule is wrong / phases fire at odd times

`/chunkbound schedule`. If it says the window is invalid, the plugin invented one. Fix
`schedule.start` / `schedule.end` and `/chunkbound reload`.

Also check nobody left a simulation running - `status` flags it in red.

### A bossbar is stuck on screen

Only happens if the plugin was unloaded uncleanly. A relog clears it. The plugin removes its bars
on disable.

### An event seems stuck, or two fired at once

Only one world event runs at a time - two overlapping are indistinguishable from a bug, and two
that both force the time of day would fight each other. `/chunkbound status` does not show the
active event; the console line `World event: <id>` is the record. A stuck event clears on
`/chunkbound reload`.

### Supply drops / meteors are not appearing

They skip rather than force placement when no standable ground can be found - normal on a
mostly-ocean ring, and logged. If it is every time, the border may be over water; raise
`placement_attempts` or lower `min_distance_from_hub` in `events.yml`.

---

## 6. Mid-event operations

**Restarting is safe.** State is written on disable, on every meaningful change and on a short
timer. A crash loses at most a few seconds of contributions, and up to `autosave_seconds` (five
minutes by default) of point balances. On boot the
plugin fast-forwards silently: the border is restored to what the opened tiers entitle players to,
an owed gate boss is respawned, a gate challenge is re-bound (and a timed one restarted), and no
announcements are replayed. A restart during the final collapse carries on closing.

**Config changes** need `/chunkbound reload`. Changes to a tier's requirement do **not** affect a
tier that is already filling - its requirement was locked when it started. That is deliberate.

**Do not edit state files on a running server.** They are rewritten on autosave and on disable.

---

## 7. What is not in this build

Flagged so nobody goes looking:

- **Village raids** are not ported. Villages and quests are in, but adopted rather than built -
  see `/chunkbound villages` above.
- **The late-game chaos shop is cut on purpose**, not deferred. The conditionally hidden late
  category is kept as The Frontier, but the targeted-griefing purchases are gone - spending a
  hoarded balance *on another player* fights the premise of an event where the whole scoreboard is
  one shared bar.
- **Purchased border expansion is gone on purpose.** The tier pipeline is the game; an entry that
  buys past it is a bypass, not a shortcut.
