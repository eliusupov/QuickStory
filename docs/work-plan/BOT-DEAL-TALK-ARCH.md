# Bot deal talk: one state, one voice, follow-through (design, no code yet)

Owner, 2026-12-11 night: "They don't understand shit. Their memory is skewed, they don't know what they offered me even." / "Why are we
using an LLM if they're clueless?"

Scope: how a bot talks and trades with a **real player** (map, whisper, shop chat, trade window). Bot-to-bot stays templates, untouched.
Line numbers are the working tree of 2026-12-12 00:20, which holds the talk agent's uncommitted edits (BotBrain, BotTools, BotVoice,
BotDeal, BotTradeChat, BotSocialLife, BotRecruit, BotChatter). Find by method name if they moved. Transcript: `bot_talk`, ids 80153-82837.

## 1. What is wrong (transcript -> cause)

The design is not missing a state machine. `BotDealFsm.Session` already holds role, lines, standing number, terms. Three things break it:
the state is thrown away, five mouths speak from it, and an agreed deal has nowhere to go outside a trade window.

| # | transcript | cause | where |
|---|---|---|---|
| F1 | 7 bots say "142499" / "94999" on different items | The shop ask is not a limit. `dear` probes from 95% of the listing down and returns the first price the bot would pay, so a bot happy with the full price says exactly 95%. It runs on listings he wants too, because `read` removed them from `buys` for the I2 grace (dc3976061). | `BotPlan.dear` BotPlan.java:212; `BotBrowse.ask` :150; `buys.removeIf(fresh)` :178 |
| F2 | xImBeetlex: 94999 in the shop, then "ill do 72k" by whisper | The shop talk lives in `STALLS` and is deleted when he leaves the stall. The whisper opens a new `Session` that starts a fresh haggle walk from its own opening bid. Nothing carries item, price or channel across. | `STALLS.remove` BotDeal.java:329; `newDeal` :1069; `end` :1240 |
| F3 | "you offered 94999 in my shop" -> "u sure? its 127819 ill do 108468" | The player's line is parsed as a seller's OFFER of 94999; under `fairLow`, so `corrects` tells him it is worth more and bids higher. A third price (fair) from a third rule. | `BotDealFsm.corrects` :867-888 |
| F4 | "120k" -> "deal 110k" + "fm ch1 come here"; "come buy it from my shop" -> "k np ^^", never comes | Agreed + apart only knows MEET_HERE (the player comes to the bot). No intent for "come to my shop", no act that sends the bot anywhere; the line lands in `default -> ignored` and the K pool. | `BotDealFsm` :1004, :1106; no COME intent in `BotDealIntent` |
| F5 | TheTaco: "Typo? 2 vs 1", never pays, "Still a deal" | The owner put Wolbi twice. A second stack of an item already in the deal is dropped as "the deal's own item, not one more" (:1205), so terms price 1 Wolbi + Kumbi. `verify` then counts 2 > 1 = OVER, and `settle` returns on OVER before PUT_MESOS on every pass (:1631). The timers only nudge for missing things, so he sits silent. "ok" -> ACCEPT_AGAIN "still a deal" (:1096-1101). | `BotDealFsm.hePutItem` :1205; `verify` :1537; `settle` :1631 |
| F6 | "Typo? 2 vs 1" and "Ok 114215" in the same millisecond; "Its 114215" template between two llm lines | One FSM step emits several SAY acts and each takes its own road: ACCEPT goes to the model (`word`, async), OVERPUT goes straight to the pool. Lines with qty > 1 skip the model. So one inbound line gets 2 answers in 2 voices. | `BotDeal.speak` :1671-1708; `word` :1715 |
| F7 | "whats the price of kumbi" -> "hm? what do u mean" (llm tool=quote invalid: no_session) | The model picked the right tool; `quote` needs an open session and the brain path has none. | `BotDeal.quote` :533; `BotTools` :201 |
| F8 | tEnYu: "come ch1 fm1", "u there", "wait which!", "leaving pm me!" over the owner's answers | Idle timers speak from `lastHeardAt` without looking at what he said. "i have a shop open there" / "fm 1 ch 1" / "where are you?" are intents the phase ignores (:684), so they get silence and then the idle lines. The first whisper was unprompted (an off-map answer to his map ad). | `BotDealFsm.tick` :1717-1727; `BotTradeChat` board pick :259 |
| F9 | The owner's shop-chat replies reach nobody | `shopHeard` returns unless the stall owner is a bot; a real owner's line is not routed and not logged. | BotDeal.java:309 |
| F10 | 67 of 86 visits "nothing he wanted", 18 "no mesos", silent | `judge` returns SKIP for "no use", "cannot afford" and "no slot" alike, and `dear` only probes 95%..77%. The reason is lost, so nothing can be said. | `BotPlan.judge` :231-243 |
| F11 | The model does not know the deal, the shop offer, or where it is | The brain prompt gets the deal only while a session is open (`chatFacts`), never the past offer; `word` gets the move and a one-line window fact. | `BotBrain` prompt :468-514; `BotDeal.word` :1717 |

Unproven, to check in T1: Wolbi/Kumbi unbought because `fairStar` wants a star better than his best (BotSupply.java:192). Which reader
turned "you sure?" into ACCEPT (rules or `modelRead` BotDeal.java:1370) is not established either; T2's test pins it.

## 2. Target model

### 2.1 `BotThread`: the one record per bot x real player

New file `server/bot/shop/BotThread.java`. In memory, `ConcurrentHashMap<Long, BotThread>` keyed bot<<32|player, created only when the bot
says something to that player about an item or the player addresses the bot about one. Never created for a silent stall visit. Capped
(LRU 2,000) and expired lazily on read: no sweep, no tick.

```
BotThread {
  int bot, player;
  Topic topic;            // the one item under discussion (null = none)
  List<Topic> past;       // up to 4 older topics, so "the sylvia?" still resolves
  Deque<String> said;     // last 8 lines, both sides, "ch|who|text" (replaces BotConvo for this pair's deal talk)
  Promise promise;        // what the bot owes next, null = nothing
}
Topic {
  int itemId, qty; String sig;        // sig = stat signature of a scrolled equip
  Side side;                          // the bot BUYS or SELLS
  Want want;                          // WANT, NOT_WANTED, CANT_AFFORD, NO_SLOT, HOLDING (wants it at his price, I2 grace)
  long limit;                         // from BotPlan, never said, never sent to the model
  long myOffer;  Chan myOfferChan;  long myOfferAt;   // the last number the bot said, where and when
  long hisAsk;   Chan hisAskChan;                      // his last number (listing price or typed)
  boolean myFinal;
  long agreed;                        // 0 until both sides took one number
  Status status;                      // OPEN, AGREED, DONE, DEAD
  long expires;                       // OPEN 24 h after the last line; AGREED 15 min (HOLD_CAP_MS); DONE/DEAD 24 h (so he remembers)
}
Promise { Kind kind;  // PAY_IN_WINDOW, VISIT_SHOP, MEET
          int channel, map, ownerId; long by; String blocker; }   // blocker = why it has not happened, in words a SayKey can carry
```

Who writes (all event-driven, on the `bot-deal` thread):
- `BotDeal.feed` after every `BotDealFsm.step`: copies role, line, standing, final, terms, phase into the topic. One place.
- The stall path (2.3) when a visitor makes his offer or the owner speaks.
- The follow-through executor (section 4) sets and clears `promise` and `blocker`.

Who reads:
- `BotDeal.newDeal` / `stall`: a new `Session` for a pair is **seeded** from the topic (role, line, `myLast = myOffer`, `hisLast = hisAsk`,
  `myFinal`, and the walker starts at `myOffer`, never behind it). This is what makes whisper continue the shop offer.
- `BotReply` (2.2) for the wording context.
- `BotBrain` prompt for a line that is not about the deal ("what was it you wanted?").

Invariants (each is a test):
- I-A A bot's number to one player on one topic only moves toward the player (buyer: up, seller: down), across channels and sessions,
  until the topic expires or the item changes (different `sig`, different listing price resets `hisAsk` only).
- I-B After `agreed`, the only numbers he says are `agreed` or a blocker.
- I-C `limit` comes from `BotPlan`; nothing else computes a price. `corrects` (WORTH_MORE) is skipped when `myOffer > 0` on the topic.

`Session` stays the per-contact machine. `BotThread` is the memory around it. No DB table: deal talk older than a day is covered by the
existing `BotRelation` row (deals, last price). ponytail: in memory only, a restart forgets open offers; add a table if the owner misses it.

### 2.2 `BotReply`: one answer per inbound line

New file `server/bot/shop/BotReply.java`. Every line a bot says to a real player in a deal goes out here and nowhere else.

```
inbound player line (any channel)
  -> BotDealIntent.read (rules; model read only when the rules cannot place it: existing modelRead)
  -> BotDealFsm.step / stall step          = the DECISION: zero or more SAY acts + PUT/CONFIRM/INVITE/VISIT acts
  -> BotReply.answer(thread, acts, heard)  = ONE line
```

- **Merge.** All SAY acts of one step become one `Move {SayKey key; Map vars; List<SayKey> also}`. Priority: blocker (WRONG_ITEM,
  OVERPUT, SHORT_*, BROKE, CAP) > decision (ACCEPT, FINAL, COUNTER, DECLINE, NOT_WANTED) > info (QUOTE, DESCRIBE, MEET, K). `also`
  carries at most one lower key, so "ok 114k, but take one wolbi out" is one line, not two.
- **Word.** If `BotTradeText.model()` and the TRADE budget allow: one model call with the section 5 context; the result must pass the
  existing `numbersOk` (only numbers in `vars`) and `BotVoice.rejects`. Otherwise the pool line `BotDealSay.say(key, ...)` with `also`
  appended from its pool. Same state, same numbers either way. The qty > 1 exclusion in `speak` goes: the model gets unit, qty and total.
- **Order.** The existing `Deal.mouth` future chain stays, so lines leave in order and the pool never overtakes the model.
- **No answer is a decision too.** When the step produced no SAY and the line was not a pure repeat, the line goes to `BotBrain` with
  the thread in its prompt (the talk agent's `BotTradeChat.talk` rule, widened to every intent the phase ignores). Never silence
  followed by a timer line.
- **Timer lines** (IDLE_PING, BYE_IDLE, STILL_WANT, ASK_WHAT, CONFIRM_PLS, nudges) go through `BotReply` too and are dropped when the
  player's last line is newer than the bot's last line (he is owed an answer, not a ping) or when `promise != null` (the bot is the one
  who is late; he says the blocker instead).

The model never picks a price or a move in a deal. Its two jobs: read a line the rules cannot place (existing), and word the Move.
`BotTools` trade tools from the brain path become readings fed to the same machine (2.4).

### 2.3 Channel routing

| channel | entry | to |
|---|---|---|
| trade window | `Trade.java:234` -> `BotDeal.heard` | Session (window), reply in window |
| whisper / named map line | `BotHooks.onChat` :133 -> `BotTradeChat.heard` | open Session; else thread with a live topic -> reopen Session seeded from it; else trade intent -> new Session; else brain |
| map ad ("S> stars") | `BotTradeChat.board` | unchanged board pick, but a bot with a live topic for that item goes first, and off-map answers need `BotVoice.mayWhisper` (talk agent's rule) |
| shop chat, bot owner | `PlayerShop.java:414` -> `BotDeal.shopHeard` | unchanged (owner Session in STALLS), plus thread write |
| shop chat, real owner | same hook | **new** `BotShopTalk.ownerSaid`: logged to `bot_talk`; goes to one bot visitor: the one named, else the visitor whose thread has the newest `myOffer` in this shop, else nobody |
| shop chat, real visitor in a real shop | same hook | not ours |

A whisper to a bot that has a live topic but no Session never opens with a new bid: the seeded Session answers from `myOffer`.

### 2.4 Decision vs wording, per case

| situation | decision (code) | said |
|---|---|---|
| Visitor, listing <= limit, not fresh | buy (existing `BotBrowse.shop`) | nothing |
| Visitor, listing <= limit, fresh (I2) | `want = HOLDING`, no thread unless the owner talks; he comes back after the grace like any browse round | nothing. **Never a lower offer on something he would pay for.** If the owner asks him (whisper or shop chat), I2 no longer applies (the seller is offering it to him): he buys at the listing price, or goes to the shop (section 4) |
| Visitor, limit < listing <= 1.3 x limit | `myOffer` = the haggle walker's opening for that limit (`BotTrade.Haggler`, the same one a trade uses), qty = what he wants | one line in shop chat, once per owner+item per 24 h (thread), then he waits `ASK_WAIT_MS` |
| Visitor, wants it, listing > 1.3 x limit or cannot afford | no line, no thread | nothing; if asked later: "too pricey for me" + his number (computed then) |
| Asked about an item he has no use for | `want = NOT_WANTED` computed on demand | "not looking for that" plainly, once |
| Brain tool `quote` / `offer` / `counter` / `accept_deal` with no session | `sessionOrOpen`, then the tool is fed as an intent (ASK_PRICE, OFFER with the number from the **player's** text, ACCEPT) | the machine's Move, worded once |

`BotPlan` change (no new valuation): `judge` keeps its math; `Verdict` gains `why` (NO_USE, CANT_AFFORD, NO_SLOT, SOLD_IT, OK), and
`BotPlan.limit(bot, item, qty, seller, tired)` returns the same limit with the `price > spendable` gate reported as CANT_AFFORD instead
of SKIP. `dear` is deleted; its one caller uses `limit`.

## 3. Delete or rewire

Checked against `git log`; nothing here removes an owner decision.

| what | action | why it existed |
|---|---|---|
| `BotPlan.dear` | delete | 95%-down probe added with the stall ask (commit "shop offers" line); replaced by `limit` + walker opening |
| `BotDeal.speak` -> `deliver` / `word` split, `WORDED` map, qty > 1 exclusion | fold into `BotReply` | P10 haggle voice: worded only six keys |
| `BotDeal.unplaced` + `BotTradeTurn` (model picks a trade tool in the window) | rewire: the model's pick becomes a reading (`modelRead`), tools `counter` / `offer` / `put_mesos` with a model number are removed | C-series tool calls; the `allowed` number guard shows the risk it carried |
| `BotDeal.say` + `LOOSE` (router lines with no session: QUEUE, BUSY, IN_SHOP, SCAM_NO) | keep the keys, send through `BotReply` with the thread | router 3.1 |
| `BotDeal.pool` ("huh") | delete; the brain answers | never-silence rule, now met by 2.2 |
| `BotDealFsm.corrects` | keep, guarded by I-C | bots that tell a newbie the worth (owner liked it) |
| `BotBrowse.fresh` (I2) | keep; add the "owner offered it to him" exit | dc3976061, owner decision |
| `STALLS.remove` on leave | keep (the Session ends) but the topic stays in the thread | stall talk has no timers |
| `BotConvo` | keep for non-deal chat; the thread's `said` is what the deal prompt uses | brain history |
| `BotDealFsm` MEET_HERE when the player sits in his own open shop | never said: the bot goes to him (section 4) | "come here" assumed the bot is the anchor |

## 4. Follow-through

An agreed deal sets `thread.promise`. The promise is done, or its `blocker` is said. Nothing else is allowed to end it.

**4.1 Trade window (PAY_IN_WINDOW).** In `BotDealFsm`:
- A second stack of an item already in the deal, during CONTACT / HAGGLE: add its qty to the line and reprice (`reprice` + `quote`),
  instead of the drop at :1205. The owner's two Wolbi become "wolbi x2 + kumbi" at one total.
- OVER on **items** in SETTLE (he put more than was priced) is not a typo: buyer bot says the plain blocker ("we said 1 wolbi, take the
  other out or its N for both", new key OVER_ITEM with the repriced total in `vars`), sets `blocker`, and when he accepts the new total
  the terms are replaced. OVERPUT stays for **mesos** only.
- `settle` invariant: every pass that neither puts, confirms nor waits on a step timer must set `blocker`. A line asking for the money
  ("where is the money", "u gonna pay?": new intent ASK_PAY in `BotDealIntent`) is answered with the blocker, or triggers the put.
- ACCEPT_AGAIN ("still a deal") is said only when there is no blocker.

**4.2 "come buy it at my shop" (VISIT_SHOP).**
- `BotDealIntent`: new intent COME_SHOP ("come (and)? buy", "its in my shop", "i have a shop open", "buy it from my shop/store"), with
  an optional place ("fm 1 ch 1", "ch1 fm1"). No place said: the server's own facts (his channel, his map, `player.getPlayerShop()`),
  which is what `/find` tells a player.
- Preconditions, each a spoken blocker when false: he has an open shop; it lists the item; the bot can leave (no PQ, no party follow
  order, not in a window); he can afford it.
- Travel: `BotVisit.go(bot, ownerId, channel, room)`: `Bot.changeChannel` then `BotWorldTown.trip(b, room)`, the calls an FM trip
  already makes (BotWorld.java:926-940, BotBrowse.java:91). The trip is an **errand slot on `BotWorld.Res`** (one field `visit`), read by the tick that
  already runs the FM trip, so no new per-tick work: one null check.
- At the stall: `BotBrowse` with `at` = his shop only. Buys when listing price <= max(`agreed`, `limit`) (a listing under the agreed
  price is simply bought at the listing price). Listing above it: one shop-chat line ("its up for X, we said Y"), wait `ASK_WAIT_MS`,
  leave, topic back to OPEN.
- Deadline 5 min from the promise. On arrival he says nothing (he buys). On failure one whisper with the blocker ("ur shop is closed",
  "no seat ill try again", "cant leave pq rn, 10 min?"). Whisper is allowed: the player spoke to him first (`BotVoice.prompted`).
- Done: topic DONE, `BotRelation.deals` as a normal sale.

**4.3 MEET (bot is the seller, or a window deal apart).** Unchanged FSM hold (HOLD_MS), but the place said is where the **bot** will be
only when the player has no shop open; and when the player says "come to me" the bot goes (`BotVisit.go` to his map) and invites.

## 5. LLM prompt-context contract

One builder, `BotReply.context(thread, bot, player)`, used by the deal wording call and appended to the `BotBrain` prompt whenever a
thread exists. Static prefix (rules, shared item knowledge, persona card) stays byte-identical for the cache; this block goes last.

```
YOU: <name>, lv <n> <job>. Map <map name>, ch <c>. Doing: <b.mode() or "hunting here" / "browsing fm" / "in my shop">. Mesos: <rounded>.
YOU HOLD (for sale): <up to 5 names x qty>          | omitted when none
HIM: <name>, lv <n> <job>, <map name> ch <c><, has a shop open in fm<r>>. <BotRelation line>
DEAL: you <buy|sell> <item> x<qty>. Your last offer <n> (<shop|whisper|trade|map>, <m> min ago)<, final>. His price <n> (<chan>).
      <agreed <n>.>  Status: <open|agreed|done|dead>. <Promise: you go to his shop in fm<r> ch<c> | you put <n> in the window>.
      <Blocker: ...>
WINDOW: his side ..., your side ...                 | only in a window (existing windowFacts)
SAID: last 8 lines of the thread, oldest first, "him:" / "me:", with the channel when it changes
MOVE: <SayKey> n=<...> also=<...>                   | deal wording call only: "say exactly this move, only these numbers"
```

Never in the prompt: `limit`, other bots' offers, map ids, item ids. Output: one line, <= 60 chars in a window, <= 80 elsewhere,
checked by `numbersOk`; on failure the pool line. For a non-deal line (brain path) there is no MOVE; the model may talk about the deal
facts but a price it writes must be one of {myOffer, hisAsk, agreed}, else the brain's rule line.

## 6. Social rules (owner)

- **No unprompted whispers unless the bot is on the player's buddy list.** The talk agent's `BotVoice.mayWhisper` (buddy, or the
  player wrote to him in the last 15 min) is the single gate; T4 routes the remaining direct `getWhisperReceive` sends through
  `BotVoice.whisper` and proves it with a grep test. Off-map ad answers and megaphone answers are gated the same way.
- **Same-map starters in his own personality.** The talk agent's `BotChatter.open` (model line from persona, job, level, map, activity;
  the player's answer goes to that bot) stays as built. Budget: section 7.

## 7. Cost

Prices from section 9 of BOT-LLM-PLAYER-INTERACTION.md ($0.07 / 1M in, $0.35 / 1M out, cached in $0.002 / 1M). Volumes are estimates,
not measured (no hourly `[llm]` line was found in `logs/` to calibrate).

| call | when | per call | a heavy day (owner plays 3 h) |
|---|---|---|---|
| deal wording (`BotReply`) | every bot deal line to a real player | ~1,300 in (1,000 cacheable), ~20 out | 250 lines |
| intent read (`modelRead`) | lines the rules cannot place (about 1 in 4) | ~900 in, ~10 out | 60 |
| brain reply with thread | non-deal chat, as today | ~1,500 in, ~30 out | 150 |
| same-map opener (`BotChatter`) | capped 40 a day | ~400 in, ~15 out | 40 |

Total about 620k tokens in, 11k out: **$0.047 a day uncached, about $0.02 with the cache**. Bot-to-bot: $0. This fits the existing caps
(TRADE $0.50, DIRECT $0.50, total $1.00): **no raise needed.** The design removes calls (two model calls per window line today: tool
pick + wording; one after). Per-tick CPU: zero new scans; one null check on `Res.visit`; the thread map is touched only on a chat or
window event.

## 8. Tickets

Before T1: the talk agent's uncommitted routing work is committed (or dropped) by the orchestrator. Do not start on a dirty tree.

Tests use the fake backend (`BotBrainLlm.backend`) or `BotTradeChat.words = false`; none reaches the paid API. One agent holds `target/`;
the others build with `-Dbuild.dir=target-<ticket>`.

**T1 Thread + one price (serial, first).** gp-sonnet-high.
Files: new `shop/BotThread.java`; `shop/BotPlan.java` (`Verdict.why`, `limit`, delete `dear`); `life/BotBrowse.java` (`ask`, `read`);
`shop/BotDeal.java` (`feed` writes the thread, `newDeal` / `stall` seed from it, `shopHeard` delegates a real owner's line to a new empty
`BotShopTalk.ownerSaid`); `shop/BotDealFsm.java` (`corrects` guard); `shop/BotDealIntent.java` (intents COME_SHOP, ASK_PAY, parse only).
Accept (new `BotThreadSimTest`):
- A bot that would pay a real player's listing at its price buys it at once (owner, 2026-12-27: the 5 min grace of I2 is gone). No bot ever says 95% of an ask.
- Two bots with different limits offer different numbers on the same listing; each number equals that bot's walker opening.
- Shop offer N, leave, whisper "want the X still?": the first reply contains N or a number closer to the ask, never lower (I-A).
- "you offered N in my shop" does not trigger WORTH_MORE (I-C).
- `BotPlan.limit` equals `judge(...).limit` for every case in `BotPlanTest`; CANT_AFFORD and NO_USE are told apart.
- The `fairStar` question (does a thief with Wooden Top refuse Wolbi/Kumbi) answered by a test, result in the ledger row.

**T2 One voice + context (after T1; parallel with T3, T4).** gp-sonnet-high.
Files: new `shop/BotReply.java`; `shop/BotDeal.java` (only `speak`, `word`, `unplaced`, `pool`, `say`, `deliver`, `text`);
`shop/BotTradeText.java`; `brain/BotTradeTurn.java`, `brain/BotTools.java` (trade branch), `brain/BotBrain.java` (prompt block).
Accept (new `BotOneVoiceSimTest`, fake backend):
- Replay of the TheTaco window (ids 80304-80403): for every player line at most one bot line; no two bot lines within 1 s.
- An FSM step with ACCEPT + a blocker yields one line carrying both.
- Fake backend returns a changed number -> the pool line goes out; fake backend down -> the same Move from the pool.
- "whats the price of kumbi" on the map with no session -> a quote (F7), not "hm? what do u mean".
- The prompt of every deal wording call contains map name, channel, job, level, DEAL line, SAID lines, and never the limit
  (`BotPromptShapeTest` extended).
- An idle ping is not sent while the player's last line is unanswered (tEnYu replay, ids 81304-81584).

**T3 Window follow-through (after T1; parallel with T2, T4).** gp-sonnet-high.
Files: `shop/BotDealFsm.java` only (plus `bot/deal-lines.tsv` key OVER_ITEM, and `BotDealFsmTest`).
Accept:
- He puts item A twice and item B: one total for A x2 + B; on "ok" the bot puts the mesos and confirms.
- He adds an item after the terms: the bot names the new total or asks him to take it out; never a typo line for items.
- "where is the money" in SETTLE: the mesos go in, or the blocker is said. No SETTLE state survives 3 player lines without a put,
  a confirm or a blocker line.
- Existing `BotDealSafetySimTest` (scam checks, changed window after confirm) stays green.

**T4 Shop board + shop visit (after T1; parallel with T2, T3).** gp-sonnet-high.
Files: new `shop/BotShopTalk.java`, new `life/BotVisit.java`; `life/BotBrowse.java` (target stall); `life/BotWorld.java` (`Res.visit`,
the existing FM-trip tick); `brain/BotVoice.java` + remaining direct whisper sends (gate). Does not edit `BotDeal` or `BotDealFsm`:
the COME_SHOP intent arrives through the thread's `promise`, set by T1's parse hook.
Accept (new `BotShopBoardSimTest`):
- A real owner's shop-chat line is in `bot_talk` and reaches exactly one bot visitor (named, else the newest asker).
- Owner says "120k" to the asker in shop chat or whisper, bot agrees, owner says "come buy it at my shop": within the sim's 5 min the
  bot is in that channel and room, enters the stall and the item is bought at the listing price when it is <= the agreed price.
- Shop closed / no seat / item gone / in a PQ: one whisper with that reason, no purchase, topic OPEN.
- Asked about an item he has no use for: one plain "not looking for that"; asked again: silence or "nah".
- No bot whispers a real player who has not written to him and has no buddy entry for him (grep test over `getWhisperReceive` callers
  plus a sim of the map-ad answer).

**T5 Live check with the owner (after T2-T4, free).** gp-sonnet-medium.
One `bot_talk` query file under `docs/work-plan/tools/` that flags, for a session: two bot lines to one player inside 1 s; a bot number
that moved away from the player; an AGREED topic with no TRADE_DONE / SHOP_BUY / blocker line within 5 min; an unprompted whisper.
The owner replays tonight's four scenes; the query returns no rows. Budget line for the day read from the hourly `[llm]` log and
written back into section 7.

Order: **T1 -> (T2 || T3 || T4) -> T5.** T2 and T3 touch different files; T2 and T4 share none; T3 and T4 share none.
