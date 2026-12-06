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

- HP: drink when HP < max(class floor, 2 x strongest hit he can take from mobs near him — from
  Mob.wz damage via `BotHit`). Warriors floor ~40%, mages/thieves/archers ~55% (smaller pools).
- MP: drink when MP < cost of his next few planned casts (skill MP from data); warriors barely
  need MP, mages live on it.
- Prefer the potion that fits the missing amount (don't waste Elixirs on small gaps); cooldown
  like a player's reaction time. Out of potions -> potion run (`BotShop`).
- Status today: fixed HP < 50% / MP < 30%; the formula above is the next step.

## Parity loop (how we stay faithful to the client)

Memory is not evidence (we once claimed v83 has no fall damage; it does). The owner's real
client is the reference:
1. Owner plays; the server logs his client's packets (`logs/client-truth.log`, `logs/combat-truth.log`).
2. `BotTruthCompareTest` prints truth vs bot (damage, misses, regen, opcodes the bot never sends).
3. Every mismatch or owner report becomes one row below: what differs, evidence, fix commit.
4. Fix from the data, add a test that pins it, playtest again.

| # | mismatch | evidence | status / commit |
|---|---|---|---|
| 1 | fall damage missing | owner report | in progress |

## Status / next

See ledger rows `101`-`111` (`bot-companion`). Parked: 107 multi-bot (last, after one class is
perfect), 108 learn/decide via LLM.
