# ChunkBound

**Your whole server starts in one chunk. Getting out takes everyone.**

ChunkBound is a Minecraft event plugin for [Paper](https://papermc.io/) servers. The world border
starts at 16 by 16 blocks. Players gather materials together, beat a boss or a challenge, and watch
the wall move outward. Then they do it again, through nine tiers, until the border is 1,440 blocks
wide and the Ender Dragon is within reach.

It is made for a weekend event on a fresh world, but the timing stretches to fit a run of any length.

[Download](https://github.com/AnchorlightDev/ChunkBound/releases) |
[Player guide](PLAYER_GUIDE.md) |
[Admin guide](ADMIN_GUIDE.md) |
[Installing and building](DEPLOYMENT.md) |
[Changelog](CHANGELOG.md)

---

## What you get

- **One shared goal.** Every player pushes the same progress bar, whether they bring one stack of
  cobblestone or fifty.
- **Three ways to open a tier.** A gate boss, a community challenge, or a rare Border Shard. Which one
  comes next is planned per tier, so the event has a rhythm.
- **Points and a shop.** Players earn points as they help, then spend them on supplies, loot crates
  and, late in the event, a small stock of powerful gear and gadgets.
- **Eight world events.** Blood moons, meteors, supply drops, mob towers, fog and more, to keep the
  long stretches interesting.
- **Real villages with quests.** When the border reaches a village, one villager becomes a questgiver.
- **A proper ending.** In the last hour the border closes back in on spawn. The dragon is always
  reachable: if there is no stronghold inside the border, the plugin builds a portal room.
- **No database.** Everything is saved in plain files, and progress survives a restart.

---

## Quick start

You need a **Paper 26.2** server, which runs on **Java 25**, and a **new, normal world**.

1. Download `ChunkBound-1.0.1.jar` from the
   [releases page](https://github.com/AnchorlightDev/ChunkBound/releases) and put it in `plugins/`.
2. Start the server once so the config files are created.
3. In `plugins/ChunkBound/config.yml`, set `schedule.start` and `schedule.end`:

   ```yaml
   schedule:
     start: "2027-01-08T18:00:00+11:00"
     end: "2027-01-11T18:00:00+11:00"
     timezone: "Australia/Sydney"
   ```

4. Restart, then run `/chunkbound schedule` to check the dates were understood.

For a quick rehearsal, set `requirement_multiplier: 0.10` in `tiers.yml`. Each tier then asks for a
tenth of the materials. The [Admin Guide](ADMIN_GUIDE.md) has the full checklist to go through before a
real event.

> **Use a world you can throw away.** ChunkBound moves the world spawn, shrinks the border and turns
> off vanilla spawn protection in `bukkit.yml`. It is built for a temporary event world, not for your
> main survival world.

---

## How a tier works

Every tier opens in two stages.

**Stage one: gather.** Players hand materials in at the contribution post, a barrel at spawn, until
the tier has everything it asked for.

**Stage two: one of these three.**

| Type | What happens |
|---|---|
| `BOSS` | A gate boss appears. Killing it opens the border. |
| `CHALLENGE` | A community goal or a timed challenge starts. Completing it opens the border. |
| `SHARD` | Someone has to hand over a **Border Shard**, a rare item from crates, the shop or village quests. |

Stage two never starts before stage one is full. That way the border always opens right after
something dramatic, at a moment when people are watching.

### Rules that keep it fair

- **Nobody is forced into the Nether.** Most of every tier is Overworld material. Nether items are only
  asked for once somebody has lit a portal, and End items once somebody has been there.
- **The target never moves.** What a tier needs is fixed when it starts. It does not grow because more
  people logged in.
- **You cannot get stuck waiting for a shard.** If nobody has one after 15 minutes, shards become
  cheaper and more common.
- **Boss fights end.** If a gate boss fight drags on, the boss slowly gets weaker.
- **You cannot buy your way out.** Points never open the border on their own, so one rich player cannot
  skip the work for everyone else.

---

## Commands

| Player command | What it does |
|---|---|
| `/contribute` | What the current tier wants, and how far along it is |
| `/contribute all` | Hand in everything useful you are carrying |
| `/contribute hand` | Hand in the stack you are holding |
| `/contribute <material> [amount]` | Hand in a specific material |
| `/contribute shard` | Hand over a Border Shard |
| `/points` | Your balance, rank, deaths and total contribution |
| `/shop` | Spend points |
| `/crate [tier]` | List the loot crates, or buy and open one |
| `/challenges` | Community goals, solo challenges, and anything running now |

Staff commands are all under `/chunkbound` (or `/cb`) and need the `chunkbound.admin` permission.
Start with `/chunkbound status`, which shows everything at a glance. The rest are in the
[Admin Guide](ADMIN_GUIDE.md#4-commands).

---

## Making it yours

Every file in `plugins/ChunkBound/` has comments explaining each setting.

| File | What it controls |
|---|---|
| `config.yml` | Event dates, points, starting kit, spawn hub, End portal, on-screen display |
| `border.yml` | Starting size, how fast the border moves, the final collapse |
| `tiers.yml` | The nine tiers: size, materials, and what stage two is |
| `bosses.yml` | Boss health, damage and abilities |
| `challenges.yml` | Solo, community and timed challenges |
| `shop.yml`, `crates.yml` | Prices, stock and loot |
| `events.yml` | Which world events can happen, and how often |
| `villages.yml` | Village names, quests and rewards |
| `messages.yml` | Nearly all of the text players see |

If the event feels too slow or too fast, change `requirement_multiplier` in `tiers.yml` first. It
scales every material in every tier at once.

---

## Before you rely on it

- **Version 1.0.1 has not been run on a live server yet.** It passes 315 automated tests. Version 1.0.0
  was run on a real Paper 26.2 server. Do a short rehearsal before your event. The
  [acceptance checks](DEPLOYMENT.md#acceptance-checks) list what to try.
- **A one-chunk border can look odd.** Minecraft draws very small borders poorly. Look at it in game
  first. The [Admin Guide](ADMIN_GUIDE.md#22-look-at-the-one-chunk-border) shows how to start bigger.
- **Only Paper 26.2 has been tested.** Older versions are not supported.
- **Support is on request.** No new work is planned after 1.0.1, but we will pick it up again if someone
  asks, or if our partner decides to run the event again.

---

## Building from source

You need **JDK 25**, Maven and git. ChunkBound uses
[StoneLib](https://github.com/AnchorlightDev/StoneLib), our shared plugin library, which has to be
installed on your machine first:

```bash
git clone --branch v2.3.0 https://github.com/AnchorlightDev/StoneLib.git
cd StoneLib
mvn install

cd ..
git clone https://github.com/AnchorlightDev/ChunkBound.git
cd ChunkBound
mvn package
```

The finished plugin is `target/ChunkBound-1.0.1.jar`. `mvn package` also runs the tests; use `mvn test`
to run only those.
