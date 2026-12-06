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

## Out of scope

Portals inside a map, swimming, flying maps, other maps.

## Acceptance

- Compiles; one small pure test for the route search on a tiny made-up platform graph.
- Owner check in game: bot walks, jumps, drops and climbs to a mob or to the owner, nothing floats.
