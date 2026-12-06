# 104 - Bot companion: move around a map on his own

## Goal

The bot can get from where he stands to any reachable point on the same map by himself, so he can
chase mobs on other platforms and come back to the owner without replaying him. Minimal.

## Scope

- Platforms = connected foothold chains (from the map's foothold tree). Ropes/ladders from the map
  data the server already loads.
- Moves between platforms: walk off an edge (fall), drop down through a platform (down+jump), jump
  up to a platform within normal jump reach, climb a rope/ladder. Simple graph of platforms, BFS for
  a route. No new physics engine: jump/fall arcs only as precise as the client needs to animate.
- Movement packets with real velocity, foothold id, stance and duration, so the owner sees normal
  walking, jumping, falling, climbing. Never teleport (except map change).
- Used by FIGHT (reach mobs on other platforms) and by returning to the owner.
- Map analysis on entering a map: the platform graph plus where the mobs are (mob count per
  platform, refreshed as they spawn/die).
- Own farming route: a loop over the platforms with the most mobs, kill on the way. This becomes
  his default on a map with mobs. An owner instruction (103: follow, stay, farm here, ...) overrides
  it until the owner releases him.

## Out of scope

Portals inside a map, swimming, flying maps, other maps.

## Acceptance

- Compiles; one small pure test for the route search on a tiny made-up platform graph.
- Owner check in game: bot walks, jumps, drops and climbs to a mob or to the owner, nothing floats.

## Follow-up (final pass)

- Wire the chat flags from 103 (`stay`, `farmHere`): `farm_here` = farm his own route around the
  spot where he was told, `stay` = no autonomy, `follow` = release back to default.
- Block a real login on the bot's account (id 18) while the bot is online (one guard in the login
  path), so the character can never be in the game twice.

## Edge cases (final pass, owner-requested)

- Instance maps (PQs, events): on the owner's map change, move the bot into the owner's actual map
  instance (`owner.getMap()`), not `getMap(id)` from the map factory, so KPQ etc. work.
- Too strong: skip mobs far above his level (e.g. > level + 10) and bosses.
- Friendly/untargetable mobs: skip mobs that are friendly, invincible or give no EXP.
- Anti-stuck: no progress toward his target for ~5 s -> pick another target; ~20 s -> go back to
  follow (replay) for a while.
- Low and dry: HP < 30% and no HP potions -> stop fighting, follow the owner until restocked.
- Full inventory: skip drops he cannot take instead of standing on them.
- Swim/fly maps or maps BotNav cannot read: no own walking, follow by replay only.
- Party invites: accept only the owner's.
- Chat: if the LLM is still busy, drop older pending owner messages and answer the latest.
- Server shutdown while the bot is out: make sure he is saved like a normal player (check the
  shutdown save path covers him).
