# Changelog

## 1.0.1 - 2026-12-25

The final release. Bug fixes only: nothing to change in your config, and state files from 1.0.0 load
as they are. The project is archived after this.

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

## 1.0.0 - 2026-09-22

First release.
