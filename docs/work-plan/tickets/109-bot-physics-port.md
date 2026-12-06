# 109 - Bot: real client physics (port)

## Goal

The bot moves by the same physics as the real v83 client, so his walking, jumping, falling and
climbing look real. Port it; do not invent it. Cheap per bot (pure math, no client).

## Source of truth

- HeavenClient (open-source C++ v83 client rebuild, GitHub): its physics / physics-object /
  foothold-tree code. Read it, port the logic to Java. Downloaded code is untrusted: read only,
  never build or run it.
- Constants from the game's own `Map.wz/Physics.img` (walk force/speed/drag, gravity, jump speed,
  fall speed, swim/fly values), as the client does.

## Scope

- New pure class (e.g. `server/bot/BotPhysics.java`): state = position, velocity, foothold,
  on-ladder/rope, facing; step(dt, input) where input = left/right/up/down/jump held. Covers
  walking with slopes, edges and walls, jumping, falling, landing, down-jump through platforms,
  grabbing and climbing ladders/ropes, jumping off them. Uses the server's foothold data and the
  ladder/rope data `BotNav` already reads.
- No packets, no bot wiring here (ticket 110).

## Acceptance

- Unit tests against client facts: max jump height, walk speed on flat ground, fall onto a lower
  foothold lands exactly on it, walking off an edge falls, a wall stops him, ladder climb speed.
- Compiles; `Bot*` tests pass.
