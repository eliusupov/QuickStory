# Bot companions — how we build them (read first in a new session)

Owner's goal: AI companions nobody can tell from real players, several at once, cheap. They live
inside this server (no client), follow/fight/traverse/buff/potion like a real player of their
class, and take plain-language instructions in any chat. First: one perfect Fighter (Basher,
char 53, account `eliusupov5` id 18). Then the same recipe for one character per class.

## Working rules (owner)

- Branch `bot-companion`, never master. Tickets 101-111 in `TICKET-LEDGER.tsv` / `tickets/`.
- Claude plans, writes tickets, reviews against MapleStory knowledge; Sonnet agents do all work
  (`gp-sonnet-high` for judgment, `gp-sonnet-medium` for mechanical). Parallel agents in
  worktrees (they start from master: first `git reset --hard bot-companion`), touching separate
  files; Claude merges.
- Minimal work that is still faithful. Reuse server code and game data; never invent values.
- Restart the server without asking once reviewed and the full offline suite is green (agent:
  stop java, `./mvnw -o -q package -Dtest='Bot*'`, `launch.bat`). Never launch a game client.
- Owner wants short answers.

## Architecture (`src/main/java/server/bot/`)

| file | role |
|---|---|
| `Bot` | lifecycle (`!bot on|off`), tick (50 ms), modes FOLLOW (replay owner moves) / FIGHT / farm |
| `BotClient` | fake client: no socket, packets dropped |
| `BotPhysics` | client physics ported from HeavenClient (AGPL, same as repo), constants from Physics.img |
| `BotBody` | key presses -> physics -> client-like movement packets |
| `BotNav` | platform graph (footholds, ropes, in-map portals), BFS route -> keys |
| `BotFight` | target choice, accuracy/avoid, skill choice by expected value, ranges from Skill.wz |
| `BotTiming` | attack/cast timing from Character.wz / Skill.wz / weapon speed |
| `BotPackets` | incoming-packet builders (close/ranged/magic attack, hits), round-trip tested |
| `BotHit` | client-like hit detection (mob body/attack boxes from Mob.wz) |
| `BotBuild` | AP/SP on level up (classic guide order, per job) |
| `BotShop` | potion run: announce, safe platform, buy from return-town potion shop |
| `BotBrain` | LLM (LM Studio `qwen3-8b`, :1234): any chat -> one action from a fixed list; notes file `bots/<name>.md` |

Principles: the bot "acts" by feeding synthetic client packets into the REAL handlers, so damage,
EXP, buffs, saves work as for players. Every packet type has a round-trip test through the
server's own parser. LLM only for judgment (chat, notes); everything else is plain code.
Debug: `[bot]` INFO lines in `logs/cosmic-log.log` explain decisions.

## Recipe: adding a class

1. Pick one character of the class (owner names the account).
2. Build (`BotBuild`): AP rule + SP order from a classic (pre-Big Bang) guide; cite the URL.
3. Attacks: skills come from Skill.wz automatically; check the attack family (close-range,
   ranged = arrows/stars/bullets consumption, magic) is wired in `Bot.attack` -> `BotPackets`.
4. Buffs: data-driven from learned skills (self + party; party buffs are map-wide on this server).
5. Potions: class profile thresholds (below).
6. Class specifics only where data can't decide (e.g. mage Teleport for movement, thief Haste,
   archer keeping distance). Keep them in one place per class.
7. Tests: round-trip for its attack packets, build choice, skill choice; then owner playtest.

## Potions (smart, class-free formula + class profile)

Thresholds are player behavior, not game formulas; each is derived from data or stated here. Potion
effects go through the real `UseItemHandler`. Implemented in `BotPotion`.

- HP line = max(class floor, 2 x hardest hit) of the mobs on his platform (the ones he fights), never above his max. Floor: warriors 40%, other classes 55% (smaller pools). 2 x = the hit in flight plus the next one before a drink lands. Hit = mob PAD/MAD from Mob.wz after his worn WDEF/MDEF (`BotHit`).
- MP line = MP cost of the next attack/cast he plans (from Skill.wz); 0 when basic attack.
- Fighting stops (potion run) when HP is under the class floor and no HP potion is left; buffs keep MP at the MP line.
- Prefer the potion that fits the missing amount; reaction cooldown 0.5-1 s between drinks.
- Out of potions -> potion run (`BotShop`).

## Formulas (sources; one-line each)

### Recovery / potions / chat
- Natural recovery (`BotRegen`): client sends HEAL_OVER_TIME every 10 s through `HealOvertimeHandler`. HP 10 base + Improved HP Recovery (`hp` in Skill.wz 1000000), only while standing still, x map recovery rate (the handler's own check scales by it). MP 3 base + magician Improved MP Recovery (level x skill level / 10). Base values: ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation (HP 10 / MP 3 per 10 s). UNVERIFIED against the real v83 client: calibrate from the recorder.
- Death: after 2 s (no source for the timing) he "presses OK": CHANGE_MAP with the dying flag to the return map through `ChangeMapHandler`; the server does EXP loss (`Character.playerDead`: 10% / 5% at LUK>=50 of the level's EXP, 1% in towns), buff cancel, HP 50 at respawn.
- Debuffs (`BotGate`, one gate): STUN = no move/attack/skill/jump; SEAL = no skills; WEAKEN = no jump; CONFUSE = left/right swapped; SLOW = speed capped at MobSkill.img `x` percent (80 for mob skill 126). Poison/curse are server-side.
- Chat: the prompt carries a FACTS block (real level, job, map, HP/MP, mode, potions) and tells the model to state nothing outside it; empty model output sends no message.

## Client parity checklist (client -> server packets a player sends in normal play)

Skipped: login, char select, cash shop, MTS, family/guild/alliance/wedding/messenger/duey/hired merchant/pets/maker/quests/NPC scripts (not part of the farming loop).

| opcode | a player sends when | bot | status |
|---|---|---|---|
| MOVE_PLAYER | walking, jumping, climbing | `BotBody` builds the same movement bytes, sets position and broadcasts directly (not via the handler) | equivalent |
| CLOSE_RANGE_ATTACK | each melee swing | real handler, WZ timing | done |
| RANGED_ATTACK / MAGIC_ATTACK | bow/gun/claw, mage skills | `BotPackets` builders round-trip tested; not wired in `Bot.attack` | missing (per-class recipe step 3) |
| TAKE_DAMAGE | mob touch / mob attack | real handler (-1 touch, attack index) | done |
| TAKE_DAMAGE damagefrom -3/-4 | fall damage, map obstacles | none | missing: no numbers in any source on disk (Map.wz has obstacle `damage`/`lt`/`rb` on some Obj, no fall rule); wait for the packet recorder |
| HEAL_OVER_TIME | every 10 s | real handler | done |
| USE_ITEM | drinking a potion | real handler | done |
| SPECIAL_MOVE | buff skills | real handler | done |
| DISTRIBUTE_AP / DISTRIBUTE_SP | level up | `BotBuild` calls the same processors the handlers call | done |
| CHANGE_MAP (dying flag) | OK on the death dialog | real handler | done |
| CHANGE_MAP / USE_INNER_PORTAL / CHANGE_MAP_SPECIAL | portals | in-map hops teleport the body; map changes call `changeMap` | equivalent, no packet |
| ITEM_PICKUP | loot | `pickupItem` directly (same call the handler makes) | equivalent |
| NPC_TALK / NPC_SHOP | buying potions | `Shop.buy` (same call the handler makes) | equivalent |
| GENERAL_CHAT / MULTI_CHAT / WHISPER | talking | reply broadcast directly | equivalent, bypasses chat log |
| PARTY_OPERATION | accept invite | coordinator calls directly | equivalent |
| USE_CHAIR / CANCEL_CHAIR | resting on a chair | none | missing (optional believability; server chair heal exists) |
| ITEM_MOVE / equip | wearing better gear, selling junk | none | missing: needs a gear-compare rule from item requirements |
| CANCEL_BUFF | cancelling a buff | none | n/a for Fighter |
| FACE_EXPRESSION | emotes | none | missing, cosmetic |
| MOVE_LIFE / AUTO_AGGRO | client runs mob AI | none; `Monster` never picks a bot as controller | by design |
| level-up, buff expiry | server-driven | AP/SP on level; `buff()` re-casts when the buff is gone | done |
| alert stance after attack/hit | client animation stance in the next move packet | `BotBody.stance()` | check against recorder |
| debuffs | server applies | `BotGate` | done (darkness accuracy: left to the combat-formula work) |
| mob skill hits | `MoveLifeHandler` -> `Monster` skill use applies debuffs and damage server-side to everyone in range, bot included | reaches him; attack hits via `onMobAttack` | done |

## Status / next

See ledger rows `101`-`111` (`bot-companion`). Parked: 107 multi-bot (last, after one class is
perfect), 108 learn/decide via LLM.
