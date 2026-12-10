# Bot population plan: a rotating pool, alts, and a level spread that lasts

Goal (owner): the server must not end up all max level. Permanent players stay, new players and new characters keep arriving, about 2000-2500 are online, nobody is deleted, and a parked player is back within a day or two.

Read 2026-12-10 from the tree and the DB (SELECT only).

## 1. Facts measured

| fact | value |
|---|---|
| Pool | 2300 accounts `bot1..bot2300`, 1 character each, `characterslots` = 3 on every one |
| Age | all created 2026-12-08/09; 19.7 online hours each on average |
| Levels | 2-59, average 35; 534 below 30, 8 at 10 or below |
| Speed today (`bot_event` LEVEL) | level 30 after about 7 online hours, then about 40 min per level up to 59, not slowing yet |
| Real players | 20 accounts, 47 characters; no bot is on a buddy list yet; all 2300 bots have partied a real player at least once |
| Rows per bot | about 250 (143 items, 42 equips, 40 keys, 21 skills and quests), about 32 KB |
| `bot_event` | 20.9M rows, 1.4 GB after 2 days; this plan adds 2 rows per session |

Two conclusions drive the design:

1. **At today's speed every bot passes level 30 within days and 100 within weeks.** A beginner lasts 7 online hours, so keeping 300 beginners online by creation alone needs 43 new characters an hour (370,000 a year). Inflow alone cannot hold the spread. Bots must level at the calendar speed of real players.
2. **Nobody deleted + a fixed cap = inflow stops at the cap.** The cap is therefore large and filled slowly (section 3).

## 2. What exists and is reused

| piece | where | use |
|---|---|---|
| Weighted login draw | `BotLife.logins(weights, need, rng)` | who logs in; today every weight is 1.0 |
| Fill to a target each minute | `BotWorld.minute()` (`ONLINE_MAX - online`, `LOGINS_PER_MINUTE` 500) | target becomes a daily curve |
| Session and type constants, unused | `BotLife.SESSION_MIN_MIN/MAX_MIN` 40-120, `SESSIONS_PER_DAY`, `Type` | session length |
| Favourites: buddy, or 3 parties with a real player; 80% log in when that player does | `BotLife.favourite`, `favouriteOnline`, `BotWorld.favourites()`, `Res.keepers`, `Pace.parties` | the protected set; add trades |
| New account, level-1 Beginner | `BotCreate.newcomer()`, `BotLife.newcomerDue` (1 per 2 days) | new players; add alts beside it |
| Log out like a disconnect (cancels trade, closes shop, party shows him offline) | `BotRoster.despawn` -> `Bot.stop` -> `forceDisconnect` | parking |
| "Busy" checks | `BotWorld.leashed(b)`, `BotDeal.free(c)`, `Res.stall`, `Res.lobby` | when not to log out |
| One character per account online | `BotRoster.spawn` refuses when `accounts.loggedin != 0` | main and alt never together |
| Per-bot text state | `bot_data.life` = `Pace.text()` (`party=` map) | new keys `off=`, `trade=` |
| Loads every character of a bot account | `BotWorld.load()` | alts need no change |

**No schema change.** Alt and main share `characters.accountid`; the main is the lowest character id of the account. No Liquibase changeSet is needed.

## 3. Design

All numbers are behaviour constants in `BotLife`, tunable in one place.

**Account habit.** A pure function of the account id, like `BotLife.type(charId)`: casual 50%, regular 35%, hardcore 15%. It fixes three things: login weight (1 / 3 / 8), session length (40-80 / 60-150 / 120-300 min) and the account's prime hour (a fixed hour of the day, spread around 21:00 server time). The same accounts show up at the same hours every day: those are the recognizable regulars, and the hardcore ones are online most of the day.

**Online target.** `target(hour) = 2250 + 250 * cos(2*pi*(hour - 21) / 24)`: 2500 at 21:00, 2000 at 09:00. It replaces `ONLINE_MAX`. Each minute `minute()` logs in `min(target - online, LOGINS_PER_MINUTE)` characters drawn by weight. Above target nobody is kicked; sessions simply end.

**Login weight** of an offline character (0 while another character of his account is online):
`habit * clock(primeHour, hour) * rest * boost`
- `clock`: 1.0 at the prime hour falling to 0.15 twelve hours away.
- `rest`: 0 in the first 45 min after logout, then rising to 1 over 2 h.
- `boost`: 3 when protected (below), 2 for a character under level 30, else 1.
- **Offline 36 h or more: he is logged in first, ahead of the draw.** That is the hard guarantee that nobody is parked longer than 2 days. It holds while pool < 100 x online.

**Logout.** `login()` sets `Res.sessionEnd = now + session length` (the first session after a server start is scaled by a random 0.3-1.5 so the boot crowd does not leave together). In `minute()`, a bot past `sessionEnd` logs out when he is safe: not `leashed`, `BotDeal.free`, no stall, no KPQ lobby, no event instance, alive, not travelling. Otherwise he is checked again next minute. At most 40 logouts per minute. Expected churn: 15-30 logins and logouts a minute.

**Protected.** `BotLife.favourite` becomes: buddy of a real player, or 3 parties with one, or 2 completed trades with one (`Pace.trades`, new, fed from `BotDeal.completed`). Real player = any non-bot account, not only the owner's.
- While a keeper is online his session does not end (existing `keepers`); after 6 h he takes a 30-60 min break and returns.
- With no keeper online he rotates like anyone, with boost 3.
- A leashed bot (party with a real player, an order, follow) is never logged out.
- Nothing is ever deleted, so "never removed" holds for everyone.

**EXP pace.** One multiply on a bot's EXP gain by `BotLife.pace(accId)`: hardcore 0.25, regular 0.08, casual 0.025. Other players cannot see a bot's EXP bar; kills, damage and drops are unchanged. Level 30 then takes about 28 / 88 / 280 online hours, level 60 about 92 / 290 / 920. With the pool at 3000 (75% online) that is 1.5 days, 5 days and 2 weeks to level 30; hardcore reach 100+ in weeks, casuals sit at 30-60 for months. As the pool grows each character is online less, so the pace slows further, as on an ageing server.

**Growth and cap.** Daily creation quota, spread over the day at random minutes, never at server start:
- 50 a day while the pool is below 3000 characters (2 weeks: gives rotation, 25% parked at any time).
- Then 20 a day, only while fewer than 500 pool characters are below level 30.
- Hard cap 12,000 characters. At 20 a day it is reached after about 15 months; at the cap creation stops (open question 2).
- Of each quota one third are new accounts (`newcomer()`), two thirds alts.

**Alts.** An account opens an alt when every character on it is level 30+, it has a free slot (3 stock), and the daily quota has room; hardcore accounts first.
- Created at the moment the main's session ends, then the alt logs in a minute later: "he logged off and made a new character".
- A different job branch from the main.
- Name: 60% share a root with the main (`DarkWolf` -> `DarkWolfJr`, `xDarkWolf`, `WolfMage`, `DarkWolf2`), within 12 characters and `Character.canCreateChar`; else `freshName()`.
- Gift: in the same logout, the main loses 10-25% of his mesos, capped at 5M, and the alt starts with `START_MESO` plus that. No gift when the main holds under 200k. The alt buys his gear with it through the existing `BotShop`. Items are not moved in v1 (open question 3).
- The young alt gets boost 2, so the account plays him most; the main still returns by weight and by the 36 h rule.

**What keeps the spread alive.** Three things together: the EXP pace spreads accounts over two orders of magnitude of speed; the level curve slows the top; 20 beginners a day feed the bottom. Expected steady state: about 140 online below level 30 and about 20 below 10. More needs a higher quota or lower pace factors.

## 4. Cost

| item | cost |
|---|---|
| CPU, bot ticks | unchanged: it follows the online count (average 2250, was 2300) |
| `BotWorld.run()` per second | loops `RES` three times; 12,000 entries is under 1 ms |
| Login / logout | one `loadCharFromDB` or one save each, 15-30 a minute; a server start already does 500 a minute |
| New account | one BCrypt hash (about 0.3 s) on the `minute()` thread, at most 1 every 30 min |
| DB size | 250 rows and 32 KB per character: 3000 characters 100 MB, 12,000 characters 3M rows and 0.4 GB |
| `bot_event` | +2 rows per session, about 60,000 a day against about 10M a day today |
| Memory | one `Res` and one `bot_data` cache row per pool character: about 15 MB at the cap |

## 5. Phases

Phase 0 runs first, alone. Phases A-D then run in parallel; no file is shared.

**Phase 0: contract (one agent, small).** Stub signatures only, returning neutral values, so A-D compile against them:
- `BotLife`: `habit(int accId)`, `primeHour(int accId)`, `target(int hour)`, `sessionMin(int accId, Random)`, `weight(int accId, int hour, long offMs, boolean isProtected, int level)`, `overdue(long offMs)`, `pace(int accId)`, `favourite(boolean buddy, int parties, int trades)`, `Pace.offAt`, `Pace.trades`.
- `BotCreate`: `quotaLeft(int pool, int below30, int madeToday)`, `altName(String main, Random)`, `alt(int accId, Character main)`.
- `BotWorld`: `public static void traded(int botId, int playerId)`.
- Test: `mvn -q compile`.

| phase | owns | builds | one small test |
|---|---|---|---|
| A rules | `life/BotLife.java`, `BotLifeTest.java` | the pure functions above; `off=` and `trade=` in `Pace.load/text` | `BotLifeTest`: over 10,000 account ids the habit shares are 50/35/15 within 2 points; `overdue` is true at 36 h; `weight` is 0 inside the 45 min rest |
| B rotation | `life/BotWorld.java`, new `BotWorldRotationTest.java` | target curve, `sessionEnd`, safe logout, the 36 h rule, one character per account, keepers, `traded()`, the alt call at session end, the quota tick | a headless sim of 3000 fake `Res` over 3 simulated days: online stays in 2000-2500 after the first hour, nobody is offline over 48 h, no account has 2 online |
| C creation | `life/BotCreate.java`, `BotCreateTest.java` | `quotaLeft`, `altName`, `alt` with the meso gift; `newcomer` under the quota; remove `ONLINE_MAX`; remove the one-time fresh-start delete in `ensure()` | `BotCreateTest`: 1000 alt names are 4-12 characters, valid, and 60% share a root; `quotaLeft` is 50 at pool 2999, 20 at 3000 with 499 low, 0 at 500 low or at pool 12,000 |
| D hooks | `client/Character.java` (one line in `gainExpInternal`), `shop/BotDeal.java` (one line in `completed`), new `BotPaceTest.java` | the EXP multiply for `BotClient` characters; `BotWorld.traded` call | a bot character given 1000 EXP at pace 0.08 gains 80; a non-bot gains 1000 |

After merge, one free check on the live server: 24 h later, SELECT the online count per hour from `bot_event` LOGIN/LOGOUT and the level bands. No paid testing: there is no LLM in this feature.

## 6. Edge cases

1. **Buddy bot in a party with a real player when his session ends**: he is leashed, so no logout; the session ends 5 min after the party does.
2. **Bot in a trade or haggling**: `BotDeal.free` is false, logout waits.
3. **Bot holding an FM stall**: logout waits for the stall session (20-60 min) so `BotWorld.end()` closes the shop and the items return; he is never despawned with an open shop.
4. **KPQ lobby or inside a PQ**: logout waits; leaving would fail the party.
5. **A bot-only party**: the logout shows him offline in the party, as a real disconnect does. Accepted.
6. **Dead or on a boat**: logout waits for respawn or arrival.
7. **A real player logs in while his buddy's account has the alt online**: the alt logs out at his next safe minute and the buddy logs in. Without this the buddy looks permanently offline.
8. **Buddy request or whisper to a parked bot**: "not online", as with a real player. A pending request must be accepted at his next login; B verifies this once by hand.
9. **The owner's party bot levels slower than the owner** because of the EXP pace (open question 1).
10. **`ensure()` deletes every resident when `bots/.fresh-start-1` is missing.** `bots/` is untracked; losing it would wipe all mains. Phase C removes that block: it has already run.
11. **`ensure()` reads `SELECT id FROM characters WHERE accountid`**: with alts it returns any of them. Harmless (it only checks existence), but C adds `ORDER BY id LIMIT 1`.
12. **Server restart or crash**: `off=` is written at logout and with the 10 min save, so the 36 h rule survives; the boot fill takes about 5 min at 500 a minute and uses the same weights.
13. **Alt name taken or over 12 characters**: fall back to `freshName()`.
14. **All 3 slots used**: the account opens no more alts; new accounts carry the inflow.
15. **`FAVOURITE_ONLINE` is rolled once per player login**: a buddy who rolled "off" rotates normally until that player's next login.
16. **`BotCreateTest` uses `RESIDENTS`**: it stays 2300 as the seeded base; only `ONLINE_MAX` goes.
17. **Level 200** broadcasts and deploys a PlayerNPC: at pace 0.25 it is far away, and it is real play, so it is left alone.

## 7. Open questions for the owner

1. **EXP pace**: is it OK that bots gain 2.5-25% of normal EXP (invisible to players)? It is the only lever that keeps the spread for months. Should a bot in a real player's party gain full EXP so a companion keeps up?
2. **Cap**: 12,000 characters with creation stopping there, or no cap and about 7,000 new characters a year forever?
3. **Gift**: mesos only (plan), or also hand-me-down items through account storage (more work)?
4. **Peak hour**: is 21:00 server time the right peak, and is a 2000-2500 daily wave wanted, or a flat 2300?
