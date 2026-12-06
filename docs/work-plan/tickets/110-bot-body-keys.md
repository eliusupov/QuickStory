# 110 - Bot: body driven by key presses, client-like movement packets

## Goal

The bot plays like a client: each tick his brain decides which keys are held (left, right, up,
down, jump, attack), the physics from 109 moves him, and he sends movement packets the way the
real client does. No more hand-built moves or position snapping.

## Scope

- Replace the move execution in `Bot`/`BotNav` with key presses: `BotNav` keeps planning the
  route (platform graph, BFS) and turns each step into keys (walk to the edge, jump, hold up at a
  rope, down+jump to drop).
- Movement packets: fragments recorded from the physics state changes and sent in batches with
  the same cadence and fragment types as the client (take both from HeavenClient's movement
  sending code and the server's own movement parser).
- Round-trip test: the bot's movement packet parsed by the server's own movement parser gives the
  same positions/stances.
- Follow (replay) stays as is when the bot just follows the owner.

## Acceptance

- Compiles; `Bot*` tests pass incl. the round-trip test.
- Owner check in game: walking, jumping, dropping, climbing look like a real player.

## Edge cases (must handle)

- Moving between platforms only with keys the client allows: no air-steering beyond what physics
  allows, no climbing without "up" at a rope, down-jump only on non-bottom platforms.
- Portals inside a map (hidden/teleport portals) can be part of a route: press "up" on them.
- Stuck detection uses physics truth (no progress), then re-plan; never snap position.
- Packet cadence identical to the client so other clients interpolate smoothly; nothing sent while
  standing still beyond what the client sends.
- Several bots on one map: each has its own body; no shared mutable state.
