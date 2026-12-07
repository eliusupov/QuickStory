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
  stop java, `./mvnw -o -q package -DskipTests` (tests already ran green), `launch.bat`). Never
  launch a game client.
- Fast check: `./mvnw -o test -Dtest='Bot*'` (seconds; `sim`-tagged slow tests excluded). Slow sims
  (real-time sim, nav/route sweeps, live LLM) only when changing movement/fight/chat:
  `./mvnw -o test -Dtest='Bot*' -Dsurefire.excludedGroups= -Dgroups=sim`.
- Owner wants short answers.
- Need something? Go get it, don't ask the owner (e.g. launch the client yourself under a
  registry backup to dump decrypted v84 code). The v84 client is `D:/games/MapleStory/MapleStory.exe`.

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
- Out of potions -> potion run (`BotShop`): per kind buy the shop potion with the most restore per meso (restore capped at his max, from item data, price from shop data); mesos split by HP vs MP potions drunk since the last run (even if none); quantity = mesos and free USE slots, no reserve.

## Formulas (sources; one-line each)

### Recovery / potions / chat
- Natural recovery (`BotRegen`): client sends HEAL_OVER_TIME through `HealOvertimeHandler`, mask 0x1400. HP every 10 s (5 s with Improved HP Recovery 1000000), MP every 10 s; HP = (10 + bonus) x map rate, MP = (3 + bonus) x map rate; HP bonus = `hp` of Improved HP Recovery / Endure 4100002 / 4200001 at the learned level, MP bonus = Improving MP Recovery level x 0.1 x char level + Endure `mp`. Source: bot-client-formulas.md E (v92 client emulated). Open: standing-still gate (action ids mapped, timer behavior not) so he still regens always; chair x1.5 not modelled; Endure `mp` property is the doc's best reading.
- Fall damage (`BotHazard.fall`): terminal-speed fall ms / 30 = client ticks; over `ftol(600000 / fallSpeed / 30)` (29) ticks, damage `max(1, 36 - 336/(ticks-18))`, knockback vx +-270 (facing), vy -270, TAKE_DAMAGE -3 obstacle data 0, 1500 ms invincibility; skipped on maps with `info/damageCheckFree = 1`. Source: bot-client-formulas.md item 1.
- Obstacle damage (`BotHazard.trap`): Map.wz Obj `obstacle` frames with `lt/rb` (alpha >= 126, box >= 5 px) overlapping the player; damage +-10% of `damage` (if > 10), `forceHP` drops HP to it, `disease`/`level` -> obstacle data `(skill << 8) | level`, knockback from `dir` (clock hour: 90 - 30 x dir degrees, x 400 px/s) else +-270, TAKE_DAMAGE -3, 1500 ms invincibility. Source: bot-client-formulas.md item 2.
- Darkness (`Bot.lineChance`): with the DARKNESS disease each attack line hits with 20% chance, else 0, independent of ACC. Source: bot-client-formulas.md item 5.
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
| TAKE_DAMAGE damagefrom -3 | fall damage, map obstacles | `BotHazard` through the real handler | done (v95 formulas, bot-client-formulas.md) |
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
| debuffs | server applies | `BotGate`, darkness in `Bot.lineChance` | done |
| mob skill hits | `MoveLifeHandler` -> `Monster` skill use applies debuffs and damage server-side to everyone in range, bot included | reaches him; attack hits via `onMobAttack` | done |

## Formulas (pre-Big Bang; F = ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation, SouthPerry)

- Hit chance (bot to mob) = acc / ((1.84 + 0.07 D) x avoid) - 1, D = mob level - level (>= 0). F. HeavenClient `Mob.cpp` uses `+1` in the divisor instead; F kept.
- Accuracy (warrior) = DEX x 0.8 + LUK x 0.5 + worn acc + ACC buff + mastery skill `x`. F + Skill.wz.
- Top hit = (STR x weapon mult + DEX) x WATK / 100 (`Character.calculateMaxBaseDamage`). F.
- Lowest hit = (STR x mult x 0.9 x mastery + DEX) x WATK / 100. F.
- Mastery = 10% + 5% x Skill.wz `mastery` of the learned weapon-mastery skill (String.wz: Sword Mastery 15% lv1 .. 60% lv20).
- Skill % multiplies both ends, then defense: top x (1 - 0.01 D) - mob PDD x 0.5, lowest x (1 - 0.01 D) - PDD x 0.6, floor 1, uniform roll, cap 199999. F. No crit (Fighter has none).
- Damage taken (`BotHit.Hit.damage`): v92 client, bot-client-formulas.md A: rand[0.80,0.85] x PAD x PAD / 100 (magic 0.75..0.80 on MAD) minus 0.5 x WDEF (MDEF) minus 0.22 x `Base.wz/StandardPDD.img` [job/100%10][level] (physical only), no level gap, clamp 1..99999. Defense = worn + WDEF/MDEF buff. Power Guard, Magic Guard, Achilles etc. stay in `TakeDamageHandler`. Open: PAD-squared shape flagged uncertain by the RE, stat terms of client defense, magic 0.3 factor, table gap fill (fills forward), below-table branch (taken linear); v92, not proven for v83/v84.
- Bot avoid = DEX x 0.25 + LUK x 0.5 + worn avoid + AVOID buff (F, unverified, bot-client-formulas.md C). Mob hit miss (`BotHit.missPercent`): v92 client, B: clamp(100 x avoid' / (4.5 x mob acc), 2, 80) percent (thieves 5..95), avoid' = avoid - floor((mob level - level) / 2) when the bot is the lower level, avoid and acc capped 999; magic: roll U(0.1 avoid', avoid'), miss when above acc. `cannotEvade` mobs not handled.
- Attack choice (`BotFight.pick`): per option expected damage = sum over mobs in its box of min(hit chance x average line x lines, mob's remaining HP) (no overkill credit), / its `BotTiming` time; MP / HP cost priced in mesos from the best shop potion (`BotShop.mesoPerPoint`; no shop: cheapest potion he carries). Highest damage/s wins; options within the damage roll's relative std dev ((hi-lo)/(hi+lo)/sqrt 3, uniform roll) of it tie and the cheapest in mesos wins. Unaffordable options (MP, HP line) are never candidates. Behavior, not a formula: `BotFight.HUMAN_CHANCE` = 10% per decision he takes another affordable option instead.
- Swing speed = weapon attackSpeed - |Booster x|, min 2 (`BotTiming.speed`, fed the live BOOSTER buff).

## Parity loop (how we stay faithful to the client)

Memory is not evidence (we once claimed v83 has no fall damage; it does). The owner's real
client is the reference:
1. Owner plays; the server logs his client's packets (`logs/client-truth.log`, `logs/combat-truth.log`).
2. `BotTruthCompareTest` prints truth vs bot (damage, misses, regen, opcodes the bot never sends).
3. Every mismatch or owner report becomes one row below: what differs, evidence, fix commit.
4. Fix from the data, add a test that pins it, playtest again.

| # | mismatch | evidence | status / commit |
|---|---|---|---|
| 1 | fall damage missing | owner report | done (`BotHazard`, bot-client-formulas.md item 1) |
| 2 | mob->bot damage | resolved from v92 client (A), `BotHit.Hit.damage`; verify vs combat-truth.log (PAD-squared is suspect) |
| 3 | mob->bot dodge curve | resolved from v92 client (B), `BotHit.missPercent`; avoid total (C) still unverified |

## Status / next

See ledger rows `101`-`111` (`bot-companion`). Parked: 107 multi-bot (last, after one class is
perfect), 108 learn/decide via LLM.
