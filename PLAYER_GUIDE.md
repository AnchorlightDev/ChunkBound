# ChunkBound - Player Guide

You start in one chunk. Sixteen blocks by sixteen blocks, and a wall you cannot cross.

Everything past that wall has to be earned, and it has to be earned *together*. There is no way to
buy your way out, no way to sneak past, and nothing one person can do alone that opens it. The
border is the whole game.

---

## The short version

1. Go and get materials.
2. Hand them in at the **contribution post** at spawn.
3. When the bar fills, something happens - a boss, a challenge, or a shard is demanded.
4. Survive that, and the wall moves.
5. Repeat, all the way out to the dragon.

That is it. Everything below is detail.

---

## You start with a little

One chunk might not have a tree in it, and without wood there is no pickaxe and no way to dig. So
everyone gets a few logs, a crafting table and a couple of saplings on their first join. Plant the
saplings - that is how you get more wood before the border opens.

---

## Handing things in

There is a barrel at spawn. That is the contribution post.

**Right-click it holding something** and it takes what the current tier wants from that stack.
**Right-click it empty-handed** and it takes everything useful you are carrying, all at once.

If you would rather not walk back:

```
/contribute            what this tier wants, and how far along it is
/contribute all        hand in everything useful from your inventory
/contribute hand       hand in the stack you are holding
/contribute oak_log    hand in a specific material
/contribute oak_log 64 hand in a specific amount
```

Four things worth knowing:

- **It only takes what is still needed.** If the tier wants twelve more cobblestone and you hand
  over a stack of sixty-four, it takes twelve and gives you back the rest. You cannot waste
  materials by over-delivering.
- **It only takes plain items.** Anything renamed, enchanted or otherwise special is left in your
  inventory and does not count.
- **It tells you where the tier is now.** Every hand-in confirms what was taken and how full the
  bar is. The border does not move until the tier finishes, so this message is how you know your
  trip mattered.
- **It is tracked per person.** When the tier completes, the reward pool is split between everyone
  who contributed, in proportion to how much they gave. Everyone online also gets a smaller flat
  bonus, because it was a server-wide effort.

You also earn a small trickle of points per unit handed in, so a long grind tier is not dead time
for you personally.

---

## What each tier wants

It changes every tier, and it is always a mix.

Most of it - around two thirds - is **Overworld** material. Stone, logs, iron, the things everybody
has access to. That is deliberate: you should never *have* to go to the Nether to be useful.

The rest is **Nether**, and late on, a little **End**. Those are accelerants for people who have
pushed ahead. If nobody has lit a Nether portal yet, tiers simply will not ask for netherrack, and
they will not ask for End stone until somebody has stepped into the End -
the requirement is decided when the tier starts and it only ever includes places the server has
actually been.

**Once a tier starts, its requirement is fixed.** It will not grow because more people logged in,
and it will not change shape halfway through. What you see when the tier opens is what it will
take.

`/contribute` lists every line with its own little progress bar, so you can see what is lagging and
go get that.

---

## When the bar fills

Stage one is the grind. Stage two is the part that actually opens the wall, and it is one of three
things. Which one is set per tier in advance - it is not random, and you can see which is coming
with `/contribute` or on the sidebar.

### A gate boss

Something turns up. It is not a normal mob: it has far more health, it hits harder, and it has
abilities on a timer - summoning guards, dragging you in, blinding you, throwing you off it.

**It hunts.** If nobody is fighting it, it comes looking, and over a long enough distance it
teleports (telegraphed, with smoke and a sound, so you get a moment). It picks whoever looks best
equipped rather than whoever is nearest, so being the person in diamond makes you the target.

While a gate boss is alive your action bar shows how far away it is and which direction - you
should never be wandering around looking for it.

**You cannot cheese it.** Pillaring up pulls you back down. Boxing it in makes it teleport out or
eat the walls. Hiding where it cannot path makes it start throwing fireballs. You cannot place
blocks near it at all.

If a fight drags on far past where it should, the boss quietly starts giving ground. Nothing is
announced. You will just notice it is going better.

### A challenge

A community goal or a timed challenge starts, and completing it opens the wall. Things like getting
everyone online into full iron at once, or hitting a mob-kill target during a blood moon, or a
blocks-placed target against a clock.

If a timed one fails, it restarts. The only way past is through.

### A Border Shard

The wall wants a key.

A **Border Shard** is a named amethyst shard. It is not currency and there is no exchange rate -
one or two open a tier, and that is the entire mechanic. You get one three ways:

- **Vault Crates** can contain one. It is the main route.
- **The shop** sells them, at a steep price, and only while one is actually wanted.
- **Village quests** occasionally pay one out.

To hand it over, take it to the contribution post and right-click, or use `/contribute shard`. You
get paid for it - giving up a shard is a real cost to you for everyone's benefit.

**If nobody has one**, the server does not just stop. After a while shards get noticeably cheaper
in the shop and start turning up more often in crates. You will get a message when that happens.

---

## The wall moving

When stage two resolves, the border opens - smoothly, over about forty-five seconds, with a title
and a sound. If two tiers finish close together they queue up and glide one after the other rather
than snapping.

New ground means new biomes, new structures, and new things worth walking to. That is most of the
reward: the ring opening up is not a number going up, it is somewhere new to go.

---

## Points

Points are yours, personally. You earn them from:

- contributing materials (a small trickle per unit)
- your share when a tier completes
- solo challenges - mostly ordinary advancements, plus a few custom ones
- community goals completing
- killing bosses
- timed challenges

Spend them on:

**`/crate <tier>`** - `common` (Common), `mid` (Reinforced) or `rare` (Vault). Vault Crates are expensive on purpose; they are
the thing worth banking for, and they are where Border Shards come from.

**`/shop`** - the deterministic option. Supplies, crates, shards when one is wanted, and a supply
drop you can call in. Late in the event a category called **The Frontier** opens up with expensive,
genuinely limited gear. Three War Axes exist for the whole server, and when they are gone they are
gone. It also sells single-use gadgets, fired with a right-click from your main hand.

Check your balance with `/points`.

### Dying

For the first third of the event, dying is free.

After that it costs points. Not a lot, and your balance can never go below zero, but it adds up if
you are careless. You will get a message when the penalty arms.

---

## Things that happen on their own

Every so often, without warning:

- **A blood moon.** Night falls and holds. Good for mob-kill challenges.
- **A mob wave.** Things spawn in a ring around wherever people are, and they are looking for you.
- **A supply drop.** A crate lands somewhere inside the border with a beacon beam over it. First
  there gets it.
- **A meteor.** You get about ten seconds of warning and a column of flame at the impact point -
  move. It leaves a small crater, still burning, with a barrel of what it brought down sitting in
  the bottom of it. Climb in and open it. It will not break bedrock, chests, or portals.
- **The fog.** The light goes out and holds. Nothing new spawns - but everything already out there
  starts actively hunting, and you cannot see it coming. Short, on purpose.
- **A tower.** One rises somewhere visible, pouring mobs out of its base. The objective is the
  spawner at the top, and the fight is the climb - the archers up there carry Punch bows, so every
  hit is a fall. Break the spawner and the whole thing comes down, on a countdown. When it goes,
  the ground underneath goes back exactly as it was.
- **A Nether breach.** A lit Overworld portal starts spilling mobs, in waves.
- **The Reflection.** Not announced. You will simply notice someone behind you wearing your face
  and red armour. It is yours: nobody else can hurt it and it will not touch anyone else. Kill it
  for loot, or lose it by climbing something it cannot follow.

None of these fire while a gate boss is out or a gate challenge is running, and only one runs at a
time. That fight is the important thing.

---

## Villages

The world generates villages on its own, and as the border opens, real ones come into reach. When
one does, it gets adopted: it takes a name, and somebody in it becomes a **questgiver** with a name
over their head.

Right-click them. They will want one of three things:

- **Fetch** - bring back a quantity of something. Deliberately *not* the materials the border tier
  wants, so you are never doing the same job twice.
- **Kill** - deal with a number of a named mob, anywhere. Progress counts wherever you are.
- **Delivery** - carry a parcel to another village. They will tell you the name of the place but
  not where it is. Finding it is the job.

Two things worth knowing:

- **Quests are a race.** The first person to finish one takes the reward and it closes for
  everyone. Nobody else can hand it in after that.
- **They never expire.** A village found on the first evening still has its quests on the last.

Rewards are points, and occasionally a **Border Shard** - which makes questing a third way to get
one, alongside Vault Crates and the shop.

That is really why expanding is worth it. A new ring is not just a bigger number; it is villages
you have never seen, with work in them.

---

## The last hour

The border stops expanding and starts **closing**, smoothly, all the way down to a ring around
spawn. You get a countdown well before it starts.

Being caught outside is not instant death - you take the normal border damage and you have time to
move - but do not leave it late.

---

## The End

The dragon is the end-of-event objective, so the End is reachable. Either there is a real
stronghold inside the final border, or one has been built for you out in a late-tier ring.

Either way it works exactly like vanilla: find it, fill twelve frames with eyes of ender, and go.
Filling the frames is also a community goal, so it pays.

---

## Commands

| Command | What it does |
|---|---|
| `/contribute` | What this tier wants and how far along it is |
| `/contribute all` | Hand in everything useful you are carrying |
| `/contribute hand` | Hand in the stack you are holding |
| `/contribute <item> [n]` | Hand in a specific material |
| `/contribute shard` | Hand over a Border Shard |
| `/points` | Your balance, rank, deaths, and total contributed |
| `/shop` | Spend points |
| `/crate [tier]` | List the crates, or buy and open one: `common`, `mid` or `rare` |
| `/challenges` | Community goals, solo challenges, anything running now |

---

## Nothing carries over

This world is temporary. Your points, your gear, your builds and the border itself all die with it.
Nothing goes back to the main server.

Spend it. There is no reason to hoard anything, and a Vault Crate you never opened is worth exactly
nothing on Monday.
