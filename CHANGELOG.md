# Changelog

## 1.0.2 - 2026-12-25

Three bug fixes. There is nothing to change in your config, and state files from earlier versions load
as they are.

- **Timed challenges need their full target.** Before, one kill or one placed block was enough to win
  when time ran out, and could open a tier. A gate challenge that falls short now restarts, as the
  guides say.
- **Nether breaches use every mob in `events.yml`.** Before, only zombified piglins came through, so
  breaches will now be harder. Magma cubes from a breach do not split.
- **A bought supply drop that cannot land is refunded.** Before, the buyer lost their points and got
  nothing.

## 1.0.1 - 2026-12-25

Bug fixes only: nothing to change in your config, and state files from 1.0.0 load as they are. No new
work is planned after this, but the project is still supported on request.

### Tiers and contributions

- Contributions are saved every few seconds. Before, a crash lost everything handed in since the last
  save.
- Renamed or otherwise special items are no longer credited without being taken. One renamed stack
  could fill a whole tier.
- End materials now appear in tier requirements once somebody has entered the End. Before, no tier
  ever asked for them.
- A tier whose materials are all out of reach skips stage one instead of getting stuck.
- Forcing one tier open no longer cancels another tier's boss fight.
- A gate challenge stops restarting itself once its tier is open or the event has closed.

### Event start and end

- An event that opens while the server is already running now decides how players reach the End.
- Bringing the start time forward and reloading now starts the event.
- Restarting during the final collapse no longer widens the border again, or shrinks its target.
- Restarting during the countdown no longer reads out every earlier announcement.
- World events stop when the event closes, and on `/chunkbound reload`.

### Shop and crates

- Crates bought in the shop are charged once, not twice.
- `/crate` only works while the event is running, the same as the shop.
- Gadgets work when aimed at open air, and can no longer be placed as blocks from the off hand.
- Limited stock is saved as it sells, so a crash cannot restock it.
- The message listing newly unlocked shop items no longer shows formatting tags.

### World events, bosses and villages

- World events put containers back with their contents. The meteor leaves anything that holds items
  alone.
- A gate boss can hunt far from where it appeared, instead of being pulled back.
- Leftover event mobs are cleared from areas that load after a restart.
- You can shoot your own Reflection.
- The supply drop's marker light is visible.
- Nether breaches only use portals lit in the Overworld.
- Kill quest progress survives a crash, and a village no longer ends up with two questgivers.
- The item above the contribution post no longer doubles up after a crash.

### Goals and staff commands

- The End portal frame goal counts eyes placed in a real stronghold.
- The race to the border measures distance to the wall, not height.
- Structure searches cover the border only. They were reaching 16 times too far.
- `/chunkbound border set` refuses values that are not a sensible size.
- `/chunkbound reset` stops live bosses, timed challenges and world events first.

## 1.0.0 - 2026-09-27

The first full release: a three-day community survival event where everyone starts in a single chunk
and earns the rest of the world together.

### Border and tiers

- **Community border progression.** Gather the materials requested by the current tier and
  contribute them at the spawn contribution post to push the server towards the next expansion.
- **Three stage-two objectives.** Filling the contribution bar can lead into a powerful gate boss, a
  community challenge, or a request for a rare Border Shard before the border will open.
- **Smooth border expansion.** Completed tiers expand the world gradually, revealing fresh terrain,
  structures, resources and villages.
- **Dynamic requirements.** Tier requirements adapt to what the community has actually unlocked.
  Nether and End resources will not be requested before those dimensions are available.
- **Border Shards.** Rare shards can be found through Vault Crates, purchased when required, or
  occasionally earned from village quests. Shards are used to unlock specific border tiers.
- **Anti-stall protection.** If a shard tier becomes stuck for too long, shards become cheaper and
  easier to obtain so the event cannot permanently deadlock.
- **End progression.** ChunkBound ensures the server has a reachable route to the End so the event
  can ultimately progress to the dragon.
- **Final-hour collapse.** Near the end of the event, expansion stops and the world border begins
  closing back towards spawn, turning the final stretch into a fight for survival.

### Contributions

- **Contribution tracking.** Your individual contributions are recorded, with points and completion
  rewards shared based on how much everyone helped.
- **Contribution post.** Hand resources directly into the barrel at spawn, including everything
  useful in your inventory with an empty-handed interaction.
- **Contribution commands.** `/contribute` shows exactly what is still required, while `/contribute
  all` can hand in every useful item you are carrying.
- **Progress displays.** Current tier objectives, contribution progress and active encounters are
  surfaced through progress bars, holograms, action-bar information and event messages.

### Bosses, challenges and world events

- **Gate bosses.** Custom bosses come with significantly increased health, special abilities, player
  targeting and anti-cheese mechanics designed to make them genuine server-wide encounters.
- **Boss tracking.** Active gate bosses can be located through your action bar so the server is not
  left searching for the fight.
- **Community challenges.** Work together on objectives including mob kills, block placement,
  gearing up and other timed or server-wide goals.
- **Solo challenges.** Complete personal milestones throughout the event to earn additional points.
- **World events.** Random events can interrupt normal survival, including Blood Moons, mob waves,
  supply drops, meteors, fog, hostile towers and personal Reflections.
- **Meteor impacts.** Meteors arrive with a warning before striking the world, leaving behind a
  crater and recoverable supplies.
- **Spawner Towers.** Temporary towers can appear with enemies defending a spawner at the top.
  Destroy it and escape before the structure collapses.
- **The Reflection.** Players can encounter a hostile copy of themselves that only they can fight.

### Points, shop and crates

- **Personal points.** Earn points through contributions, challenges, bosses and community
  objectives.
- **Event shop.** Spend points on supplies, crates, progression items and other useful equipment.
- **The Frontier.** A late-event shop category unlocks with expensive, genuinely limited-stock
  equipment available across the entire server.
- **Three crate tiers.** Common, Reinforced and Vault Crates provide increasingly valuable rewards,
  with Vault Crates offering a chance of finding Border Shards.
- **Death penalties.** Death is free during the opening portion of the event, with a small point
  penalty introduced later as the stakes increase.

### Villages

- **Village quests.** Villages discovered as the border expands are adopted into the event and gain
  questgivers offering fetch, kill and delivery quests.
- **Competitive village objectives.** Village quests remain available until someone completes them,
  with the first player to finish claiming the reward.

### Setup and saving

- **Starting supplies.** First-time players receive enough basic materials to get started even if
  the initial chunk generates without essential resources.
- **Persistent event progress.** Tier progression, contributions, villages, points and other
  important event state survive server restarts.
