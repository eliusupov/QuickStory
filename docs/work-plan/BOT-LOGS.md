# Bot interaction log (bot_talk)

Every interaction of a real player with a bot, and of bots with bots, is a row in `bot_talk`. `bot_event` still holds what a bot does alone (farm, level, perf). Rows are queued by the tick and written once a second in multi-row inserts (`BotTalk`, same path as `BotEvents`); kept 14 days.

Row = what `char_id` (the actor) did to or with `partner` (0 = everyone in earshot), on `chan`, on `map`, game channel `gch`.

| column | meaning |
|---|---|
| at | epoch ms |
| kind | see below |
| chan | `map` `whisper` `trade` `party` `buddy` `guild` `shop` `world` |
| a, b, c | ints, per kind (below) |
| txt | the exact text for `SAY`; a readable description for every other kind |
| note | why / who answered: `llm intent=give`, `template ACCEPT`, `pool: model down or unusable`, `rules`, `scam check: ...`, `idle 60s`, ... |

Who answered a bot line (note on `SAY`): `llm intent=<action>` the LLM chose the action and wording; `llm <Out>` the LLM worded a trade move; `template <Out>` a canned line for the trade move (also `(llm unusable)` when the model's line was refused); `rules` code decided; `pool` a canned fallback; `template` a canned ambient line.

| kind | a / b / c | txt, note |
|---|---|---|
| SAY | | the line; note = who answered |
| TRADE_INVITE | | note = why (`player asked to trade`, `his own offer`, `agreed: he sells 1x 2340000 for 80000`) |
| TRADE_ANSWER | a 1 accepted / 0 declined | note = why (`scam check: known scammer`, `busy: ...`, `mobs near him...`) |
| TRADE_ITEM | a item, b qty | `put 1x Name (id) str+5 watk+3 slots 2 scrolled 1` |
| TRADE_MESO | a mesos now in the window | |
| TRADE_CONFIRM | | |
| TRADE_DONE | a mesos the actor gave, b mesos the partner gave | `A gave ... \| B gave ...` (one row per trade, also bot to bot) |
| TRADE_CANCEL | a client result code | note = reason, always set (`idle 60s`, `cannot: cant afford`, `scam check: window changed after he confirmed`, `changed map`, `inventory full`, `closed the window (...)`, `no window opened`, bot to bot `no deal in 8 rounds: <role> <phase>/<fails>, <role> <phase>/<fails>`, `deal ended at <PHASE>/<FAIL>`, `left the map or logged out`) |
| SHOP_VISIT | a 1 in / 0 refused | note = why refused |
| SHOP_BUY | a item, b qty, c price | `bought 1x Name (id) for N mesos`; partner = stall owner |
| SHOP_FAIL | a item | note = `sold out`, `not enough mesos`, `his inventory is full`, `closed on him`, `nothing he wanted`, ... |
| PARTY_INVITE / PARTY_ANSWER / PARTY_LEAVE | answer a 1/0; leave a 0 left, 1 kicked, 2 leader left | note = why (`bots accept every invite`, `he is already in a party`, `told to go away by X`) |
| BUDDY_INVITE / BUDDY_ANSWER / BUDDY_REMOVE | | |
| GIFT | a item, b qty | a bot dropped it for the partner |
| KS | a mob | damage shares of a stolen kill |
| REACT | a reaction kind (BotReact.Kind ordinal), b chance %, c 1 said / 0 rolled no / 2 cooldown / 3 voices cap | why a bot did or did not answer a player's action |
| RELATION | a score change, b new score | `fair_deal: score 2 -> 3, friend` |

Volume rules: player involved = every row. Bot to bot = only `SAY`, `TRADE_DONE`, `TRADE_CANCEL`, `SHOP_BUY`, `GIFT` (one row each, no per-step rows). A player's map line is kept even when nobody answers (a bot may have heard it); his whispers and party/buddy/guild lines only when a bot is the target or hears them. Player to player chat is never logged.

Indexes: `(partner, at)`, `(char_id, at)`. Always filter by character ids and a time window, never scan the table.

## Shop log (`[shop]`, server log, not a table)

For each bot that looks at a real player's shop (not bot stalls), logger `shop` writes one line with his view of every listing: `[shop] Name lv30 bowman 120k mesos at Owner's shop | Item @price: buys / waits (just listed) / worth N to him / <reason>`. A second line `[shop] Name offers N for Item (ask P)` marks each offer he makes. Source: `life/BotBrowse.java`.

## Monitoring the live DB

Never `SET @t = (SELECT MAX(at) FROM bot_event) ...`: a SET with a subquery takes shared locks, deadlocked the `bot_event` inserts and rows were dropped (`BotEvents` now retries a deadlock 3 times, but do not rely on it). Take the cutoff with `SELECT at FROM bot_event ORDER BY id DESC LIMIT 1`, keep it in a shell variable and put it in the next query as a literal.

## Transcript

One conversation or trade between a player and a bot, in time order. Set the two names and the window, run all lines. The last statement prints the transcript.

```sql
-- transcript
SELECT id INTO @pid FROM characters WHERE name = 'LongBoi';
SELECT id INTO @bid FROM characters WHERE name = 'bSenpai';
SET @from_ms = UNIX_TIMESTAMP('2026-12-10 00:40:00') * 1000, @to_ms = UNIX_TIMESTAMP('2026-12-10 01:10:00') * 1000;
SELECT CONCAT(DATE_FORMAT(FROM_UNIXTIME(x.at / 1000), '%H:%i:%s'), ' [', x.chan, '] ', f.name, ' -> ', IFNULL(o.name, 'all'), ': ',
              IF(x.kind = 'SAY', x.txt, CONCAT('* ', LOWER(REPLACE(x.kind, '_', ' ')), ' ', IFNULL(x.txt, ''))),
              IF(IFNULL(x.note, '') = '', '', CONCAT('   {', x.note, '}'))) AS line
FROM (SELECT * FROM bot_talk WHERE char_id = @pid AND partner IN (@bid, 0) AND at BETWEEN @from_ms AND @to_ms
      UNION ALL
      SELECT * FROM bot_talk WHERE char_id = @bid AND partner = @pid AND at BETWEEN @from_ms AND @to_ms) x
JOIN characters f ON f.id = x.char_id
LEFT JOIN characters o ON o.id = x.partner
ORDER BY x.at, x.id;
```

Output:

```
01:49:36 [whisper] LongBoi -> bSenpai: wts white scroll
01:49:50 [whisper] bSenpai -> LongBoi: white scroll? how about 4,500,000 mesos   {template}
01:49:50 [trade] LongBoi -> bSenpai: * trade invite wants to trade
01:49:50 [trade] bSenpai -> LongBoi: * trade answer accepted
01:49:50 [trade] LongBoi -> bSenpai: * trade item put 1x White Scroll (2340000)
01:49:50 [trade] bSenpai -> LongBoi: deal, 4,500,000 mesos   {template ACCEPT}
01:49:50 [trade] bSenpai -> LongBoi: * trade meso mesos in window: 4,500,000
01:49:50 [trade] LongBoi -> bSenpai: * trade confirm locked the window
01:49:50 [trade] LongBoi -> bSenpai: * trade done LongBoi gave 1x White Scroll (2340000) | bSenpai gave 4,500,000 mesos
01:49:50 [world] bSenpai -> LongBoi: * relation fair_deal: score 0 -> 1
```

Lines with `-> all` are the player's map, party or buddy lines in the window. Narrow to one channel by adding `AND x.chan = 'trade'`.

## Find the interaction first

```sql
-- the last trades of a player, outcome first
SELECT FROM_UNIXTIME(t.at / 1000) AS at, a.name AS actor, p.name AS partner, t.kind, t.txt, t.note
FROM bot_talk t JOIN characters a ON a.id = t.char_id LEFT JOIN characters p ON p.id = t.partner
WHERE t.kind IN ('TRADE_DONE', 'TRADE_CANCEL') AND (t.char_id = @pid OR t.partner = @pid)
ORDER BY t.at DESC LIMIT 20;
```

Then set `@from_ms` a minute before the row's `at` and `@to_ms` a minute after it, and run the transcript.
