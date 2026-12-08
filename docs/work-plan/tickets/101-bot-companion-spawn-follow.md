# 101 - Bot companion: spawn, party, follow

## Goal

The owner types `!bot on` and a server-side bot appears next to him: character **Basher**
(char id `53`, account `eliusupov5` id `18`, lvl 33 Fighter). It joins his party and follows him,
across maps too. `!bot off` saves and removes it. No real client, no network socket.

Keep it minimal. Phase 1 of a companion bot; fighting is ticket 102, LLM chat comes later.

## Scope

- `BotClient extends Client`: no socket. `sendPacket` and anything else that touches `ioChannel`
  become no-ops. Base it on `Client.createMock()` if that fits.
- Companion: load char 53 with `Character.loadCharFromDB(53, botClient, true)`, wire the client
  (player, account, world, channel) the same way `PlayerLoggedinHandler` does, but only what is
  needed for the bot to be visible in a map, in a party, and saved on despawn.
- Spawn on the owner's map at the owner's position via the normal map entry path so other players
  see it. Join the owner's party; create one with the owner as leader if he has none.
- One timer tick (~200 ms, `TimerManager`): owner on another map -> change map to his map at his
  position. Same map and more than ~80 px away -> step toward him and broadcast a `movePlayer`
  packet (one absolute-movement fragment is enough) so the client animates it. Vertical gap the bot
  cannot walk -> snap to the owner's position. No pathfinding.
- `!bot on|off`: new GM level 2 command, registered like `autoloot` in `CommandsExecutor`. One bot
  per server. Refuse `on` if account 18 is logged in for real or the bot already runs.
- Despawn (save + leave party + leave map + cancel timer) on `!bot off` and when the owner logs out.
- `BOT_CHAR_ID = 53` is a constant. No config.

## Out of scope

Fighting, looting, potions (102). LLM, chat, trading, selling, skills, notes (later).

## Acceptance

- `./mvnw -o package` passes (full offline suite).
- One small test for any non-trivial pure logic (e.g. the follow step decision).
- Owner check in game: `!bot on` -> Basher appears, is in party, follows on same map and through a
  portal; `!bot off` -> gone, no errors in server log, owner can still play normally.
