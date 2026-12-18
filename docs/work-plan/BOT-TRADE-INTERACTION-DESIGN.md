# Bot trade interaction design

Design only, no code. Read from branch `fix/2026-12-10` on 2026-12-11 (about 30 files uncommitted in the tree, among them `BotDeal`, `BotTradeChat`, `BotTradeText`, `BotRequests`, `BotTrade`, `Trade.java`; this doc describes that working tree). Paths are under `src/main/java/server/bot/` unless noted.

Scope: everything a bot says and does in a trade, a sale or a purchase, with a player or another bot, in or out of a shop. Out of scope: what an item is worth and what a bot wants. That is `docs/work-plan/BOT-MARKET-DESIGN.md`, written in parallel and argued out with its author over two rounds. The shared interfaces, the logging split and the ownership of every aspect are in section 17, with the same text in both docs. This doc calls the market side for every number (`quote`, `traits`, `trend`, `haggle`, `acceptable`) and fixes only the walk between two numbers, never the numbers. Where sections 4-6 say `limit`, read `Haggle.walk`; where they say `open`, `Haggle.open`.

Supersedes sections 7 and 8 of `trade-chat-plan.md` (conversation and window) and P10 / P12 of `BOT-LLM-PLAYER-INTERACTION.md`. The parser (`BotTradeParse`), the board (`BotOrders`), the gateway (`BotLlmGateway`), the voice layer (`BotVoice`), the relation table (`BotRelation`) and the safety rule (never a window inside mob reach) stay.

## 1. Why it kept breaking

The same deal lives in four places that each hold part of the truth: `BotTradeChat.Convo` (5 states), `BotDeal.Deal` (20 booleans: `agreed, gift, confirmed, reacted, asked, mesoPut, adTold, ...`), `BotTrade.Talk` (`ask, floor, rounds, done, buying, myFinal`) and five side maps (`AGREED`, `TERMS`, `FAILED`, `LAST_MAP`, `WAITING`). Text is read by five readers (`BotTradeText.readKeywords`, `readLlm`, `BotRequests.read`, `BotDeal.SHOW`, `BotTradeChat.HAVE/NEED`) and what happens depends on which one saw the line first. Every live failure is a gap between two of these:

| live failure | root cause in today's code | what makes it impossible (section) |
|---|---|---|
| "ok" not accepted | `Talk.move(ACCEPT)` returns `SMALLTALK` when `bundle` is empty or `done`; in a buy the item is in their window, not in `bundle`. ACCEPT has no object to point at. | ACCEPT always resolves against `standing`; every state has an ACCEPT row (4.3, I1) |
| undercut its own offer after acceptance | `resafe` clears `agreed`; `changed` -> `bid` -> `Talk.buy(open, limit)` restarts `ask` and `rounds` whenever the window signature changes | `Terms` are frozen at AGREED; bounds are frozen at SUBJECT; nothing resets (I2, I3) |
| "Hey there! How's your day going?" mid-deal | routing is by text: a line that does not parse as trade falls to `BotBrain` with the stranger prompt | routing is by session: while a session with this player is open, the brain never sees his lines (3.1, I7) |
| never put the mesos in | `tradeMeso` is only reached from `step`, which needs `terms != null`; an ACCEPT with their window still empty leaves `terms` null | actions come from (state, window) in one place; SETTLE has a "my part missing" rule and a deadlock breaker (5.2, I4) |
| player's "final" ignored, 30k -> 55k -> 60k against 90k | `playerFinal` is set on one of three entry paths; each re-entry restarts the rounds | `final` is a slot of OFFER read by rules on every path; one answer to a final, then no more numbers (6, I5) |
| "pm me" whisper while standing next to him; no answer in map chat | ad tails are random (`TAIL`), the reply channel is a per-pair boolean (`Convo.map`, `LAST_MAP`) | reply channel = channel of his last line; bot-started contact picks by distance; "pm me" only where the bot cannot trade on the spot (7.1, 7.2) |
| "show spear" / "show" / "show me\" -> "2900 MESOS FOR IT" x3, item never placed | `SHOW` is a regex in front of the haggle, placing is a side effect of a quote, the quote is repeated | ASK_SHOW is an intent whose first effect is the PUT_ITEM action; a say-key is said once (5.1, I6) |
| does not identify the offered item | `bid` answers "how about N" without the item's name | the first line about an item he did not name carries its name and tell-tale stats (5.3) |
| ALL-CAPS ad voice in trade chat | persona `Caps.SHOUT` applied to every line (patched with `style(..., false)` for the window only) | three registers; SHOUT exists only in AD (7.3) |
| lv<15 1m cap unexplained | `Trade.completeTrade` cancels at the end with a notice box; `BotDeal.check` only says a line once the window is filled | cap is a preflight before any price is agreed, with the reason and what would fit (5.5) |
| nobody reacts to a player's FM ads | fixed in part (`BotAdLog`, interest judge) | crowd rule with a guaranteed minimum reaction for a parseable ad (7.4) |
| "Accept 53000 mesos for work gloves", "Accept 57000 mesos", "Accept 58000 mesos.. heh" (bot Pianiajia, buying) | the model is handed the move's label and echoes it; a full-digit "N mesos" form; an emote on a price line | say-keys are never shown to the model as words to use; label words are rejected by the validator; TALK number form is `58k`; no emote on a line with a number (7.3, 10.2) |
| same deal: player "ok", bot "Deal, 58000 mesos" then "Thats not it" | the deal's item id came from the words ("work gloves" parsed to Brown Work Gloves) while another work glove sat in the window | once an item is in a window the subject is that instance; words only cross-check before agreement (4.1 subject rule, I15) |
| same deal: player "ok 58000", bot "put", mesos never placed | the item was in the window already; "put" had nothing to refer to and the mesos step was never reached | SETTLE rule 5 fires as soon as his items verify; a nudge always names what is missing (5.2, I4) |
| whispers and trade chat not logged | fixed in part in the working tree (`BotHooks.onChat`, `Trade.chat`); shop chat has no row and no bot hook at all (`PlayerShop.chat`) | every line and every transition is a `bot_talk` row; a sim asserts lines == rows (9) |

## 2. The model in one page

- **Session**: one object per (bot, counterpart), from the first trade-relevant contact to DONE / FAILED, across every channel and across window closes. It replaces `Convo`, `Deal`, the `Talk` fields that are state, and the five side maps.
- **One reader**: every line becomes one `Intent` + slots (closed set, 3.2). Rules first, the LLM only for what rules cannot read. Amounts, quantities and item ids are always extracted by code.
- **One machine**: `step(session, event) -> acts`. Pure, no IO, table-tested. Events are intents, window changes, timers and world facts. Acts are a closed list (say-key, put item, put mesos, confirm, invite, walk, leave).
- **One haggle walk**: `BotTrade.Talk` reduced to arithmetic with invariants (6). It never decides to speak or to place.
- **One mouth**: a say-key plus exact numbers goes to templates or the LLM, then through validators and `BotVoice` with a register.
- **One driver**: `BotDeal` turns acts into real packets through `PlayerInteractionHandler` and turns `Trade` callbacks into events. Bot to bot runs the same machine with intents fed directly, no text, no LLM.

Rules own every number and every action. The LLM maps free text to the closed set and words a reply. If the LLM is off, every scenario still ends the same way.

## 3. Routing and reading

### 3.1 Routing (the only rule)

A line from player P reaches bot B when: whispered to B; typed in a trade window with B; typed in a shop window B owns or stands in; map chat that names B; map chat within one screen of B while B has a session with P, or while B is advertising and no other bot is named; party chat of a shared party.

1. A session (B, P) is open: the session gets the line. Always, whatever the words. `BotBrain` is not called for P's lines to B until the session ends.
2. No session, the rules reader returns a trade intent (3.2): a session opens with that intent as its first event.
3. No session and not trade: the brain, as today. If B has an active session with someone else, the brain is skipped and B says the QUEUE key once ("sec, trading").

A session captures chat only while open: DONE and FAILED release at once, CONTACT and HAGGLE after 75 s of silence (section 8), so a "hi" five minutes later is small talk again.

One active session per bot (window open, or AGREED or later). A second player gets QUEUE once in the channel he used and is answered when the first ends (today's `WAITING`, kept at depth 1). His trade invite is declined with the same line.

### 3.2 Intents and slots (closed)

| intent | meaning | slots |
|---|---|---|
| `NAME_ITEM` | says what the deal is about ("the spear", "ur gfa", "i got ilbis") | item, qty, side |
| `ASK_PRICE` | how much / pc / c/o? / price? | item? |
| `OFFER` | any amount of mesos he proposes, first or counter | amount, each, net, final, split |
| `ACCEPT` | ok k kk ya yes deal sure fine done sold | |
| `REJECT` | no nah too much / too low, without an amount | |
| `ASK_SHOW` | show, show me, lemme see, stats?, put it in | item? |
| `ASK_WHAT` | what u selling / got / need | side |
| `ADD_ITEM` / `DROP_ITEM` / `SET_QTY` | change the bundle | item, qty |
| `SWAP` | his item for the bot's, with or without mesos | item, amount |
| `ASK_GIFT` / `BEG_MESOS` | free item / free mesos | item, amount |
| `TRUST_FIRST` | u first, ill pay after, trust me, drop trade, half now | |
| `INVITE_ME` | trade me, open trade | |
| `WHERE` | where r u, come here, cc?, which fm | |
| `WAIT` | sec, brb, 1 min, afk | |
| `CANCEL` | nvm, forget it, bye, nty | |
| `THANKS` | ty, thx | |
| `CHITCHAT` | anything else that is not about the deal | |
| `UNCLEAR` | unreadable | |

Slot rules:

- `amount` comes from `BotTradeText.mesosIn` / `BotTradeParse` only: `60k`, `1.2m`, `4m5`, `half mil`, `2,900`, bare numbers. A bare small number is checked against the band (the existing "5 -> 5m?" typo check, say-key `TYPO_CHECK`, costs no round).
- `final` is a flag on OFFER (today's `BotTradeText.FINAL` list plus: `thats it`, `max`, `min`, `cant go higher`, `all i have`). The same amount twice in a row sets it as well. It is not an intent, so no reader can lose it.
- `net`: "after tax", "+tax", "net" (the bot converts with `BotDeal.gross`). `each`: `ea`, `each`, `per`. `split`: "meet in the middle", "half way".
- `item` is text for `BotTradeParse`; "it / that / this / the one in ur ad / ur shop" resolve from the session's subject, the window, the bot's live ad (`BotHangout.advertised`) or his stall, in that order.

Rule-locked readings (the LLM cannot override them): a line of three words or fewer made of accept words is ACCEPT; a line with an amount and no question about someone else's price is OFFER; `S>` `B>` `T>` `wts` `wtb` lines go through `BotTradeParse` to NAME_ITEM (+ OFFER when priced); cancel words are CANCEL; the SHOW list is ASK_SHOW. Trailing junk (`show me\`, `okk`, `dealll`) is normalised first (strip non-letters at the ends, collapse letters repeated more than twice).

The LLM reads only lines the rules return as UNCLEAR or CHITCHAT that are longer than two words. Its answer is accepted only if it is on the list and consistent with the code-read slots (OFFER needs an amount, NAME_ITEM needs an item that resolves). Otherwise the rule reading stands.

## 4. The deal state machine

### 4.1 State

```
Session {
  bot, partner, role (SELLER | BUYER | SWAP | GIVER | RECEIVER), origin (AD_HIS | AD_MINE | WALK_UP | WHISPER | MAP | SHOP | BOT)
  phase, venue, channel (of his last line)
  lines[]  { item (the real Item when it is the bot's or in the window), itemId, qty, unit open, unit limit, statSig }
  bounds   { open, limit }           // frozen once, from BotMarket, for the whole session
  standing { by (ME | HIM), total, final }   // the one offer on the table; null = none
  myLast, hisLast, myFinal, hisFinal, rounds
  terms    { lines, total, who pays } // set once at AGREED, immutable
  said     { say-key -> count }, saidLines (normalised)
  timers, strikes, queueOf
}
```

`phase`: `CONTACT` (subject unknown) -> `HAGGLE` (subject and bounds known) -> `AGREED` (terms frozen, no full window yet) -> `SETTLE` (window open, both sides being filled and checked) -> `LOCKED` (bot confirmed) -> `DONE`; `FAILED(reason)` from anywhere.

`place` runs beside it (called `venue` in the struct and tables of this section; the type is `Place`, because `Venue` is the market side's enum): `APART` (other map or channel) / `NEAR` (same map) / `INVITED` (an invite is out, either way) / `WINDOW` (full trade) / `SHOP` (inside a stall or merchant). A window can open in any phase (a walk-up invite opens it in CONTACT); `SETTLE` is simply AGREED with place WINDOW.

FAILED reasons (closed): `price, sold, cancel, scam, flake, wrong_item, no_show, gone, cap, broke, bag_full, not_wanted, found_cheaper, busy`.

Subject rule: once an item is in a trade window, the session's subject is that `Item` instance, whatever the words said. A name in chat only selects among several items or cross-checks: if he names something the window does not hold, the bot says so before any price ("thats a brown wg, u said work gloves?") and prices what is there. `haggle()` and `acceptable()` are always called with the real instance when one exists, never with an item built from text. After AGREED the only comparison is the window against the priced instance's signature (id, stats, slots left, successes, quantity).

`bounds` is one `Haggle` (section 17) fetched once per session. It is refreshed only after 10 minutes without a line from him, and for the rest of that day only in his favour or equal, per bot, player and instance signature. A changed signature or a new day is a new `Haggle`.

Facts the machine relies on (from `server/Trade.java`): a trade window only grows. `addItem` only adds, `setMeso` adds to what is there, a locked side cannot change anything, and the swap is atomic. So nothing placed can be taken back without closing the window, and putting mesos in first is never a risk. The fee (`Trade.getFee`) is taken from the mesos a side receives.

### 4.2 Events

- Text: the intents of 3.2, with the channel.
- Window: `INVITE_IN`, `WINDOW_OPEN`, `HE_PUT_ITEM`, `HE_PUT_MESOS`, `HE_CONFIRMED`, `WINDOW_CLOSED(by, result)`, `TRADE_DONE`.
- World: `HE_LEFT_MAP`, `HE_LOGGED_OUT`, `HE_ARRIVED`, `MOB_NEAR`, `ITEM_GONE` (the bot's item left his bag: sold in the stall, to another bot), `MESOS_SHORT` (the bot can no longer pay), `BAG_FULL`.
- Timers: section 8.
- Shop: `HE_ENTERED`, `HE_BOUGHT`, `HE_LEFT_SHOP`.

### 4.3 Transitions

Guard `pre` is the preflight of 5.5. "say X" is a say-key (7.5). Unlisted (state, event) pairs log a `DEAL` row with `ignored` and do nothing; they never fall through to another reader.

| phase | event | guard | acts | next |
|---|---|---|---|---|
| none | trade intent, or `INVITE_IN`, or his ad matches `interest` | bot free, not a known scammer | open session; invite in: accept after the safe-spot rule | CONTACT |
| none | same | busy / scammer | say BUSY(reason) or SCAM_NO in his channel; decline invite | none |
| CONTACT | `NAME_ITEM` / `ASK_PRICE` with an item, or `HE_PUT_ITEM` | bot has it (selling) or `interest != null` (buying) | freeze `bounds`; seller bot with a window: PUT_ITEM; say QUOTE (selling) or NAME_AND_BID (buying) | HAGGLE |
| CONTACT | same | no interest / does not have it / untradeable | say NOT_WANTED / NOT_HAVE / CANT_TRADE_THAT once | CONTACT (FAILED after the second) |
| CONTACT | `ASK_WHAT` | | say LIST (up to 3 of `sells` or `wants`) | CONTACT |
| CONTACT | `ACCEPT` / `OFFER` / `ASK_SHOW` with no subject | one sellable item, a live ad, or one item in his window | take that as the subject and re-run the event in HAGGLE | HAGGLE |
| CONTACT | same | no way to tell | say ASK_WHICH | CONTACT |
| CONTACT | `WINDOW_OPEN`, 8 s nothing said or placed | | say ASK_WHAT ("wat u need") | CONTACT |
| HAGGLE | `ASK_PRICE` | | no standing offer: say QUOTE; else say HOLD ("still 2.9k") at most once | HAGGLE |
| HAGGLE | `ASK_SHOW` | bot sells | 1st: PUT_ITEM if a window is open, else INVITE (same map) or say DESCRIBE; 2nd: say DESCRIBE (stats, slots); 3rd: say IN_WINDOW; later: nothing | HAGGLE |
| HAGGLE | `ASK_SHOW` | bot buys | say PUT_ITEM_PLS ("put it in, ill look") | HAGGLE |
| HAGGLE | `OFFER(a)` | | `walk(a)` (section 6): ACCEPT / COUNTER / FINAL / DECLINE / HOLD | AGREED, HAGGLE or FAILED(price) |
| HAGGLE | `ACCEPT` | `standing.by == ME` | freeze `terms` at `standing.total`; say ACCEPT | AGREED |
| HAGGLE | `ACCEPT` | `standing.by == HIM` (he answers his own number) | treat as a repeat of his offer: `walk(hisLast)` with `final` | as OFFER |
| HAGGLE | `ACCEPT` | no standing offer | say QUOTE (the bot's opening number becomes standing) | HAGGLE |
| HAGGLE | `REJECT` | | `walk(none)`: one concession, or FINAL, or DECLINE | HAGGLE / FAILED |
| HAGGLE | `ADD_ITEM` / `DROP_ITEM` / `SET_QTY` | resolves | reprice keeping the concession already made (6, H9); PUT_ITEM for an added bot item | HAGGLE |
| HAGGLE | `SWAP` | | value his item through `BotMarket.price`; rest as OFFER with the top-up amount | HAGGLE / AGREED |
| HAGGLE | `HE_PUT_ITEM` not in `lines` | bot buys | add as a line if wanted (say NAME_AND_BID for the new total), else say NOT_WANTED naming it | HAGGLE |
| any before LOCKED | `TRUST_FIRST` (rule-read only) | | say SCAM_NO; relation PUSHY once per session (no strike: chat alone never makes a scammer); second time leave | same / FAILED(scam) |
| CONTACT / HAGGLE | `BETTER_SEEN` (the market side: he saw a cheaper listing than the standing price) | bot buys | say FOUND_CHEAPER ("nvm found one") | FAILED(found_cheaper) |
| any | `ASK_GIFT` / `BEG_MESOS` | | gift rule (5.4): GIFT session or say BEG_NO | |
| any | `CHITCHAT` | | nothing; a first-line greeting is folded into the next say ("hey, 2.9k for the spear"); at most one short pool word per session ("lol", "ya") | same |
| any | `UNCLEAR` | | say UNCLEAR ("?") once per session, then nothing | same |
| any | `WAIT` | | timers of this phase x3, say K once | same |
| any | `WHERE` | | say MEET_HERE(map, ch) / OMW / CC(ch) by the meeting rule (5.6) | same |
| AGREED | enter | `pre` fails | say the reason (CAP_LV15, BROKE, INV_FULL_ME, SOLD_ALREADY) | FAILED(reason) or back to HAGGLE with a fitting qty |
| AGREED | enter | venue NEAR | safe-spot rule, walk up, INVITE (or accept his) | AGREED / INVITED |
| AGREED | enter | venue APART | meeting rule (5.6) | AGREED |
| AGREED | `OFFER(a)` | a is better for the bot than `terms` | nothing changes; say ACCEPT_AGAIN ("ya 60k like we said") | AGREED |
| AGREED | `OFFER(a)` | a is worse for the bot | say HOLD ("we said 60k"); second time FAILED(reneged), relation FLAKE | AGREED |
| AGREED | `WINDOW_OPEN` | | SETTLE rule (5.2) starts | SETTLE |
| SETTLE | `HE_PUT_ITEM`, `HE_PUT_MESOS`, tick | | SETTLE rule: place my part, check his part, nudge what is missing | SETTLE / LOCKED |
| SETTLE | verify passes | `pre` passes again | CONFIRM; record the window signature | LOCKED |
| LOCKED | `HE_PUT_ITEM` / `HE_PUT_MESOS` | | nothing (the window only grows: it can only add to what the bot gets) | LOCKED |
| LOCKED | `TRADE_DONE` | | say THANKS_DONE by the reaction gate (`BotReact.traded`); relation FAIR_DEAL; `BotMarket.done(ok)`; close the board order | DONE |
| SETTLE / LOCKED | `WINDOW_CLOSED(by him)` | | keep `terms` 5 min; say STILL_WANT once after 5 s | AGREED (strike +1; 3 strikes FAILED(flake), relation FLAKE) |
| SETTLE / LOCKED | `MOB_NEAR` or hit | | say SAFE_MOVE; leave window; safe spot; re-invite once. `terms` and `standing` untouched | AGREED |
| HAGGLE | `WINDOW_CLOSED` | | session stays; channel falls back to his last non-window channel | HAGGLE |
| any | `CANCEL` | | say K_BYE once; leave the window if open | FAILED(cancel) |
| any | `ITEM_GONE` | bot sells | say SOLD_ALREADY; close his board order and ad | FAILED(sold) |
| any | `HE_LEFT_MAP` | before AGREED | park: timers run, no chasing | same |
| any | `HE_LEFT_MAP` | AGREED | meeting rule; hold 5 min | AGREED |
| any | `HE_LOGGED_OUT` | | | FAILED(gone) |

## 5. Who places what, and the checks

### 5.1 Placement

1. The seller places the item first, as soon as a window is open and the subject is known. For a seller bot that is the moment of `WINDOW_OPEN` (subject known) or of the first NAME_ITEM / ASK_PRICE / ASK_SHOW in a window. Showing is placing; no price needs to be agreed for it.
2. The buyer places mesos after AGREED and after the seller's items are in and verified.
3. The bot confirms only from a passed verify, never because the other side pressed confirm. Who confirms first does not matter: the window is add-only, so after a passed verify nothing he does can make the bot's side worse. (A "bot always confirms last" rule was considered and rejected: two bots, or a bot and a careful player, would wait on each other forever.) Placing first is safe for the same reason: nothing moves before both confirm.
4. Deadlock breaker. A player seller who will not place first ("u first") gets PUT_ITEM_PLS once. If 20 s later the window is still empty and he is not a known scammer, the bot buyer puts the mesos in and says MESOS_IN ("k mesos in, put it"). This is safe because the window is atomic and the bot still verifies before it confirms. A player buyer who waits for the bot's item never deadlocks: the bot placed it at step 1.

### 5.2 SETTLE rule (evaluated on every window event and once a second)

```
mine  = what terms say the bot gives     his = what terms say he gives
1. my items not all in window           -> PUT_ITEM (one per 2 s step)
2. his items missing                    -> wait; nudge PUT_ITEM_PLS at 20 s, 45 s (different words); deadlock breaker for mesos-first
3. his items differ from the priced signature -> say WRONG_ITEM(seen, expected) once; 30 s; FAILED(wrong_item); relation SCAM strike (server-verified: another signature placed after AGREED)
4. his mesos < terms.total (he pays)    -> say SHORT_MESOS(put, need) once per distinct amount he puts ("its 2.9k, u put 290")
5. bot pays and his items verified      -> PUT_MESOS(terms.total - already in)   (exactly once; setMeso adds)
6. everything matches                   -> preflight again -> CONFIRM
7. he confirmed and 6 is not true       -> say what is missing (rule 2-4 wording), never confirm
```

Verify of his side: item id and quantity per line; for an equip the stat signature taken when the bot priced it (stats, slots left, scroll count, level; today's `sig` extended with the stats). An item put after the price was agreed that differs from the priced one fails rule 3. Extra items or extra mesos from him are a gift and never block a confirm.

### 5.3 Identifying his item

The first say about an item the bot did not name itself always carries the item's short name, and for an equip the one or two stats that set its price ("fairy spear 83 att? 2.9k"; "clean wg, 40k"; "gfa 60, ill do 900k"). When several items are in his window the bot names what it bids on ("for the spear and the 2 scrolls, 5k"). Names come from `ItemInformationProvider` through the slang table's out-forms (7.3); never an item id.

### 5.4 Gifts, begging

- He gives for free (confirms with the bot's side empty, session in CONTACT, no offer open): the bot confirms, relation GIFT_FROM_HIM, say GIFT_THANKS. Never when the bot has a bid or an ask open (that is a mistake or a trick; the bot says SHORT_MESOS or puts its mesos).
- He asks for an item: `BotTrade.Talk.gift` caps stay (anyone / buddy / party, by trader type; stranger let through 20% of the time). Yes = a GIVER session that goes straight to AGREED with total 0. No = BEG_NO from a reason pool.
- He asks for mesos: always BEG_NO. Three asks in 10 min: relation BEG, pair muted 2 h (today's `MUTED`).
- A friend (score >= 3) may be offered a small top-off unasked after a deal ("keep the change" by rounding the price down); that is a number from rules, said by GIFT_GIVE.

### 5.5 Preflight (before ACCEPT is said, and again before CONFIRM)

| check | fails with |
|---|---|
| bot sells: item still in that slot with the quantity, not equipped, not listed in his own open stall | SOLD_ALREADY, FAILED(sold) |
| bot sells: `canHoldMeso(total - fee)` | say CANT_HOLD, FAILED |
| bot buys: `mesos - reserve >= total` (reserve: potion money from `BotSupply`) | his bids were capped under it already (6, H2); if mesos dropped since: BROKE |
| bot buys: `InventoryManipulator.checkSpace` for every line | INV_FULL_ME; for a stack, offer the qty that fits |
| his bag: cannot be read with certainty; when the server cancels with a full-inventory result the bot says INV_FULL_YOU and holds terms 5 min | |
| lv<15 cap: whoever is under level 15 may receive at most 1,000,000 mesos per day in trades (`Trade.completeTrade`, `getMesosTraded`). room = 1m - traded today | say CAP_LV15(room): "ur under 15, game lets u get 1m a day in trades, u got 400k left". Then: a quantity that fits, a swap, or "after 15" |
| tradeable: `BotPlan.tradeable` | CANT_TRADE_THAT, once |
| counterpart is a known scammer | SCAM_NO, no session |

The lv<15 check runs when the price is first quoted, so the reason is said before anyone agrees to anything. It applies to a bot under 15 as the receiver too.

Tax: every price said or typed is gross (what the buyer puts in the window). A seller bot's floor is checked on the net (`total - getFee(total)`). `net` slot: the bot converts with `gross()` and says the gross number once ("so 1.02m in the window"). TAX_NOTE ("game takes a cut over 100k") is said once if he asks why he got less.

### 5.6 Meeting

Same map, within a screen: walk up (`NEAR_PX`), invite. Same map, further: walk, then invite. Other map: today's rule stays (he comes and the bot waits 5 min, or the bot goes when free, same channel, town or FM, route of at most `MEET_MAX_LEGS`); other channel: CC(ch). The bot's invite is always preceded by a line that says why ("ill take the ilbi"), so an invite never arrives unexplained. A declined or timed-out invite (20 s): one more after his next line, never a third.

## 6. Haggling

Inputs from the market side, frozen for the session at SUBJECT: `open` and `limit` (first ask and floor when selling; first bid and ceiling when buying), per line. The same pair and item within 10 minutes of a session's end gets the same bounds and the bot's last number back (quote memory, in RAM), so closing and reopening the window never resets a price.

| # | rule |
|---|---|
| H1 | The bot's numbers only move toward him: ask never rises, bid never falls, for the life of the session and the quote memory. |
| H2 | Never past `limit`. A buyer's limit is also capped by `mesos - reserve` and the lv<15 room. |
| H3 | Opening: selling, the bot quotes `open` on ASK_PRICE or when he places the item. Buying an item with a named price (ad, his first line): that price is his first offer and goes straight to H5. Buying with no price named: the bot bids `open`. |
| H4 | `walk(a)` order: (1) a at or better than my standing number -> ACCEPT at my number when selling, at his when buying; (2) he flagged final -> a within limit ? ACCEPT at a : H6; (3) gap <= 15% of the price, or his `split` slot -> ACCEPT at the midpoint (2 significant digits), once per session; (4) a within limit and `rounds == max` -> ACCEPT at a; (5) else COUNTER. |
| H5 | COUNTER: concede `trader.concede` of the gap to max(a, limit) (half of that when a is past the limit: a lowball). The new number must differ from the last by at least one rounding step, else H6. |
| H6 | FINAL: the bot states a final once, at the midpoint of his standing number and max(a, limit) when rounds are used up, or directly at `limit` when the player called a final the bot cannot meet. One line ("60k is all i got"), no ladder. After that: a meets it -> ACCEPT; anything else -> say DECLINE_PRICE once, then silence, then the idle timer. |
| H7 | Bot counters at most `min(Haggle.patience, 3)`. `Haggle.target` is a hint for where to stop conceding early, never a bound. A TYPO_CHECK, a HOLD and a quantity change cost no round. A quantity above `Interest.qty` is answered "only need N". |
| H13 | Insult: an offer to a seller bot below `walk x 0.7` is noted LOWBALL once per session; the session's `done(reason = price)` is then ignored by the market's ledger. An offer above what a buyer bot would pay is never an insult. |
| H8 | He moves backwards (a buyer lowers his offer, a seller raises his price): the bot does not move, says HOLD("u said 50k") once; a second backwards move is DECLINE_PRICE. |
| H9 | Bundle or quantity change: the total is rebuilt from the per-line unit numbers, and the share of the gap the bot has already conceded is applied to the new total. `rounds`, finals and `standing.by` stay. Stackables are haggled as a unit price when he says `ea`, else as a total; stars and bullets per stack (`BotTrade.units`). Bundle discount 5% as today. |
| H10 | Final means final for both. The player's final is answered once (accept, or the bot's own final at limit, or decline). The bot's final never changes; a player who comes back within the quote memory gets the same final. |
| H11 | A number is said once. Asked again, the bot uses HOLD wording, once. A third ask gets no line. |
| H12 | Above-limit first prices ("crazy"): still one answer with the bot's own opening bid ("too much, 900k?"), as today. |

Worked case from the live failure: the player sells, bot limit 60k, bot bid 30k. "90k final" -> rule H4(2): 90k > limit -> H6: "cant do 90, 60k tops" (FINAL at limit). Nothing more is said. "ok" -> AGREED at 60k. "no" -> "k gl" and idle out. The sequence 30k -> 55k -> 60k cannot be produced.

Merchants (`BotMerchant.pace`, `line`) keep their own `open` / `limit` / small steps but go through the same walk and the same invariants; `BotMerchant.line` becomes a pool in the wording layer.

## 7. Channels, voice, crowd

### 7.1 Reply channel

| his line arrived in | the bot answers in |
|---|---|
| trade-window chat | trade-window chat |
| whisper | whisper |
| map chat (named, or session open and same screen) | map chat, prefixed with his name only when another conversation is visible within a screen |
| shop-window chat | shop-window chat while he is inside; map chat if he just left and stands there |
| party chat (shared party) | party chat |

Bot-started lines (nudges, step narration, timeouts): trade chat when a window is open; else the channel of his last line; a first contact picks by distance (7.2). A reply never changes channel on its own. If the target channel is gone (window closed, he left the shop or the map) the line falls back whisper-wards: window -> his last other channel -> map (same screen) -> whisper.

### 7.2 First contact by the bot (answering his ad)

| where the bot is | what it does |
|---|---|
| same map, within one screen | one map-chat line ("ill take the ilbi" / "got a gfa 60, 900k"), walk up, invite |
| same map, further | walk into the screen first, then as above |
| other map | whisper with the item and the number |
| the bot is a stall owner (cannot leave or trade) | map chat or whisper: "got it in my shop, fm 3" with the price; this and a bot about to log off are the only uses of "pm me" / "come to my shop" |

Never a whisper to someone within a screen, never "pm me" from a bot that is free to trade. The bot's own ads end with `trade me` / `come trade` / nothing when it stands free in the map, and `pm me` / `@ my shop` only in the stall-owner case (`BotHangout.TAIL` chosen by state, not at random).

### 7.3 Registers

`BotVoice.style` takes a register:

| register | where | rules |
|---|---|---|
| AD | the bot's own S> / B> lines, stall shouts, FM spam | persona caps may shout; `S>` `B>` `wts` `wtb` prefixes; compressed slang; price forms `5m`, `5m ea`, `obo`, `c/o`, `offer`; attention tails (`@@@`) |
| TALK | map chat, whisper, party, shop chat inside a deal | never all caps (SHOUT personas fall back to lowercase); no S>/B> prefix; 2-9 words; prices in short form (`2.9k`, `60k`, `1.2m`, `4m5` by persona), never `2,900 MESOS`; persona slang, typos, emotes as today |
| WINDOW | trade-window chat | TALK, 1-7 words, no emote on lines that carry a number, sent in order with the window steps (today's `styled`) |

Number form is part of the register, not of the template: say-keys carry raw longs, one formatter per register (`BotTradeChat.fmt` for TALK / WINDOW; the ad formatter in `BotHangout`). A number that would round in short form is said exactly (`2950` not `2.9k`), as `BotMerchant` does.

Slang, read and written (the read side is `trade-slang.tsv` + `BotTradeParse`; the write side is a second column set in the same table):

| kind | forms |
|---|---|
| items | ws, cs, gfa / gfa60, wg, bwg, pac, ilbi(s), steelys, subis, pots, elixirs, clean, +7, 10 att, 5 slots |
| prices | 4m5, 500k, 1.2m, 2b, ea, x100, obo, nego, firm, c/o (current offer), s/b (starting bid), b/o (buyout), a/w (auto-win), free |
| moves | pc, lf, s> b> t>, wts wtb wtt, nty, deal, k / kk, sec, brb, ty / thx / np, gl, cc, fm 3, ch 2, nfs, ft |

Auction words are read, not run: `c/o N` and `s/b N` are OFFER-like prices the bot may beat; `b/o` / `a/w N` is a price the bot may take as it stands. Bots do not hold auctions in v1.

### 7.4 Crowd: who reacts to one ad

Per board order (`BotOrders.Order`), from the bots on that map and channel that are free and not leashed:

| the ad, against each bot's own limit | responders | delay of the first | spacing |
|---|---|---|---|
| steal (price <= 0.75 fair and within limit) | up to 3; the first to arrive gets the deal | 3-8 s | 2-5 s; a late one may say one reaction word ("aw", "too slow") by persona |
| fair (within limit) | 1-2 | 8-25 s | 10 s+ |
| dear (up to 1.3x limit) or unpriced | 1, with his own bid or a price question | 15-40 s | |
| crazy (beyond that) | 0-1: a counter at his own bid, or by persona one "lol" | 20-60 s | |
| B> ad for something bots hold | 1-2 sellers | 8-25 s | 10 s+ |
| price check | 1-2 answers, each from his own perceived band, so they differ | 5-20 s | 8 s+ |
| generic ("selling scrolls", "lf pots") | 1 ("which ones? need gfa60") | 10-30 s | |

- The counts are maxima over the bots really on that map and channel with `interest() != null` and the budget; an empty room answers nobody (the market side's presence floor brings browsers to any room a player stands in). "Steal", "fair" and "dear" are judged per bot from `quote(item, thatBot)`: a noob does not know a steal when he sees one, a merchant does.
- Price checks: each answer comes from that bot's own `quote`; a bot never gives a deliberately low price check.
- A parseable ad from a real player on a map with at least one interested free bot always gets at least one reaction (the `[ad]` log is the proof); an ad nobody wants gets none, and the log says why per bot.
- The first responder claims the order for 20 s (nobody else invites meanwhile). If his deal fails, the next due bot may step in ("still got it?").
- Caps per player stay: 3 bot-started contacts per 10 min, 1 open bot-started session per player beyond the claim, pair mute 2 h after "no" twice.
- The same ad repeated is one order (same id): a bot answers an order id once.
- The bots' own ads: unchanged rates (`BotHangout`, `BotStall.shout`, `BotSpam`), every ad backed by a real `sells` / `wants` entry and on the board. A player who answers one opens a session whose subject is that ad.
- Watched bot-to-bot deals on the map (a real player present) use the same crowd rule and say their lines in map chat from the pools; unwatched ones are instant and silent as today.

### 7.5 Say-keys (closed)

`ASK_WHAT, ASK_WHICH, LIST, QUOTE, NAME_AND_BID, COUNTER, FINAL, HOLD, ACCEPT, ACCEPT_AGAIN, DECLINE_PRICE, NOT_WANTED, NOT_HAVE, CANT_TRADE_THAT, DESCRIBE, IN_WINDOW, PUT_ITEM_PLS, MESOS_IN, SHORT_MESOS, WRONG_ITEM, CONFIRM_PLS, SOLD_ALREADY, INV_FULL_ME, INV_FULL_YOU, BROKE, CANT_HOLD, CAP_LV15, TAX_NOTE, BUSY, QUEUE, SAFE_MOVE, MEET_HERE, OMW, CC, SCAM_NO, BEG_NO, GIFT_GIVE, GIFT_THANKS, THANKS_DONE, STILL_WANT, IDLE_PING, BYE_IDLE, K, K_BYE, PC_ANSWER, PC_UNSURE, TYPO_CHECK, UNCLEAR, SHOP_FIRM, SHOP_RELIST, SHOP_ASK_LOWER`.

No-repeat, enforced where lines leave: a key has a per-session count and a ladder (first: full line; second: a short variant from another pool row; third: no line, the action alone). The normalised text of every line said in the session is kept; a candidate equal to one of them is redrawn from the pool, and dropped if the pool is used up. This is what turns three "show" into: item placed + price, then the stats, then "its in the window".

## 8. Timers

| where | after | act |
|---|---|---|
| any reply | think 0.5-2 s + typing time (`BotVoice.delayMs`), capped at 5 s in a window | the line |
| window step (place, mesos, confirm) | 2 s apart (`STEP_MS`) | the step |
| CONTACT, window open, nothing said or placed | 8 s | ASK_WHAT |
| CONTACT / HAGGLE, he is silent | 45 s: IDLE_PING once; 75 s: BYE_IDLE, leave the window | session ends (no relation change) |
| AGREED, no window | invite times out at 20 s, one more after his next line; terms held 5 min | FAILED(no show) |
| SETTLE, his part missing | 20 s and 45 s nudges; 90 s leave | AGREED with strike +1 |
| LOCKED, he does not confirm | 30 s: CONFIRM_PLS; 75 s: leave | AGREED with strike +1 |
| wrong item stays in the window | 30 s | FAILED(wrong item) |
| meeting, he said he is coming | 5 min (`WAIT_MS`) | FAILED(no show) |
| quote memory after a session | 10 min | bounds and last numbers dropped |
| failed deal | the bot starts nothing with him for 10 min (`NO_REINVITE_MS`); he may always start | |
| WAIT intent | the running timer x3, once | |
| safe spot | 20 s (`SAFE_MS`), then decline naming the return town | as today |

## 9. Flows

Every flow is the same machine; the table gives entry, role and what is special. "P" is a real player, "B" a bot.

| flow | entry | bot role | path and specifics |
|---|---|---|---|
| P's `S>` ad | board order + crowd (7.4) | BUYER | contact by distance (7.2); his named price is his first OFFER; window; he places; bot verifies; mesos; confirm |
| P's `B>` ad | same | SELLER | bot offers what it has with its ask; window; bot places first |
| B's `S>` ad, P answers in map chat / whisper / with an invite | 3.1 | SELLER | subject = the ad; "ill buy that", "how much", a bare invite all land in HAGGLE with the item placed when the window opens |
| B's `B>` ad (buy order), P brings the item | 3.1 | BUYER | subject = the ad's want; P may fill part of the quantity: the order's qty on the board drops by what was bought, the ad stops at 0 |
| P's buy order for many ("B> 10 gfa60 1m ea") | board | SELLER | each selling bot sells what it holds; the order is not claimed exclusively, qty counts down per completed deal |
| walk-up invite, no words | `INVITE_IN` | unknown | accept when free and safe; CONTACT; ASK_WHAT at 8 s; an item put in makes the bot BUYER (NAME_AND_BID or NOT_WANTED); mesos put in with nothing said: "for what?" (ASK_WHICH) |
| bot walks up (ad answer, `BotSocial` OFFER_TRADE) | bot | either | a line first, then the invite; never an unexplained invite. OFFER_TRADE: `BotDeal.offer` builds the session as SELLER with the item (`ownOffer`; none = no invite); at window open he says item + price and puts it in, and "what do you need" / "?" / "trade me" before he has an answer repeat the pitch (`BotDealFsm.offering`), never ASK_WHAT. `BotDeal.free`: a cancelled window or idle chat haggle does not hold him; only an open window, a pending invite or agreed terms do |
| price check, public or direct | `ASK_PRICE` with no session | none | PC_ANSWER(low, high) from `value()`; confidence low: PC_UNSURE ("no idea tbh, maybe 2m?"); no session unless he follows up; an equip in a window is priced by its real stats |
| multi-item / bundle | ADD_ITEM, several items in a window, "all 3 for 5m" | either | lines[]; one total; H9 |
| stackables, partial quantity | SET_QTY, `ea`, "only need 200" | either | unit price fixed, total = unit x qty; the seller places exactly the agreed quantity (a split stack); bot buyer takes fewer than offered when his want or mesos say so |
| swap (`T>`) | SWAP | SWAP | both place; a top-up in mesos from the side whose item is worth less; verify both |
| P in B's stall (shop-window chat) | `HE_ENTERED`, shop chat | SELLER | the owner bot sits in his shop and answers a direct question in shop chat (stats, "any more?"); unprompted he says at most one line, to 30% of visitors (owners were mostly afk in 2005), "ty" after a buy by the reaction gate, nothing to a bot visitor unless a player is in the shop. A hired merchant's owner is absent: a whisper gets "its in my shop fm 3, ill fix the price when im back" or a direct trade. Price talk: SHOP_FIRM, or within his floor SHOP_RELIST ("k 2.5m, 1 sec") and the listing is repriced through the shop handler. Phase 0 must confirm the handler lets an owner reprice an open `PlayerShop`; if not, v1 is firm prices in shops and haggling only in trades |
| B in P's stall or merchant | `BotBrowse` | BUYER | buys what his plan wants at the listed price. A listing within 1.3x of his limit: one SHOP_ASK_LOWER in shop chat when the owner sits inside ("can u do 2m on the gfa?"), waits 20 s; "ok" + a lower listing -> buys; else leaves. An absent owner (hired merchant): no chat. After a buy: "ty" by the reaction gate |
| B in B's stall | `BotBrowse` | | no text; SHOP_BUY rows only |
| gift to the bot / asked of the bot / begging | 5.4 | RECEIVER / GIVER | |
| trust trade, "pay after", "half now" | TRUST_FIRST | | SCAM_NO, relation SCAM; scammer (2 strikes) = no sessions, invites declined |
| look-alike item, item changed after agreement | verify (5.2 rule 3) | BUYER | WRONG_ITEM names both; no mesos move; relation SCAM when it replaced an agreed item |
| short mesos (290 for 2,900) | 5.2 rule 4 | SELLER | SHORT_MESOS names both numbers; never confirms short; no relation change on the first |
| confirm pressure ("hurry", confirm pressed early) | `HE_CONFIRMED` | either | no effect; the bot states what is missing |
| second player interrupts | 3.1 | | QUEUE once, served after; invites declined; a third is ignored |
| he cancels / closes the window | CANCEL, `WINDOW_CLOSED` | | before AGREED: session parked in chat; after: terms held 5 min at the same price, STILL_WANT once |
| he walks away | `HE_LEFT_MAP` | | no chase before AGREED; meeting rule after |
| bot's inventory full / his is | preflight | | INV_FULL_ME (or the qty that fits) / INV_FULL_YOU after the server's cancel |
| not enough mesos (bot / him) | H2, preflight / rule 4 | | the bot never bids what it cannot pay; BROKE only if mesos dropped mid-deal |
| item already sold | `ITEM_GONE` | SELLER | SOLD_ALREADY, order and ad closed at once so no second bot or player is led on |
| lv<15 cap | preflight | either | CAP_LV15 with the room left, before agreeing |
| trade tax | 5.5 | either | gross prices; `net` slot converted; TAX_NOTE once |
| mobs near | `MOB_NEAR` | | safe spot, one re-invite, numbers untouched |
| cross-map / cross-channel | 5.6 | | |
| bot to bot | `BotBrowse.orders`, `BotDeal.between` | both | same machine, each side's events are the other side's acts, OFFER / ACCEPT come from the walk directly; no text, no LLM; unwatched: all steps in one call; watched: paced, pool lines in map chat |

## 10. LLM and rules

### 10.1 Split

| | rules | LLM |
|---|---|---|
| which intent | locked readings (3.2) and everything short | the rest, from the closed list |
| amounts, quantities, item ids, final / each / net | always | never |
| what the bot does and every number it says | always | never |
| the words of a line | template pools (always available) | rewording in persona, when it passes the validators |
| bot to bot, ads, nudges, step lines in the window | always | never |

### 10.2 The two calls

**READ** (only when rules give UNCLEAR, or CHITCHAT longer than two words). Priority `TRADE` when a window is open, else `DIRECT`. Temperature 0.1, `max_tokens` 30, about 150 tokens in. Deadline 2.5 s in a window, 4 s elsewhere. Prompt: one sentence of task; the intent list with five-word glosses; one context line ("you are selling him a fairy spear; your price 2.9k; his last offer 2k"); the line. Output `{"intent": X, "item": "words as said or empty"}`, JSON-schema constrained if the LM Studio build supports it (verify once), else today's regex parse with one retry inside the deadline. Cache: (normalised text, phase, role, standing.by) -> intent for 10 minutes; hits cost nothing.

**SAY** (for keys marked rewordable: QUOTE, NAME_AND_BID, COUNTER, FINAL, HOLD, ACCEPT, DECLINE_PRICE, NOT_WANTED, DESCRIBE, SCAM_NO, BEG_NO, THANKS_DONE, PC_ANSWER; all others are pool-only because they are short and time-critical). Temperature 0.8, `max_tokens` 30, about 200 tokens in, deadline 3 s. Prompt contents, in this order:

1. Persona, one line: trader style (generous / fair / greedy), terse or chatty, mood toward him. No caps or slang instructions: `BotVoice` applies those in code.
2. Relationship, one line: `BotRelation.Row.line` ("You know him: 2 fair trades; he lowballs."), omitted when unknown.
3. The deal, three lines at most: role and items with their tell-tale stats; window contents of both sides from the server (`BotDeal.facts`); the last offer of each side and whether either is final.
4. His line.
5. The move, as a plain sentence about what he wants to get across with the numbers already formatted for the register ("you want to pay 58k for it, he asked 60k"). The say-key's name is never in the prompt: the 8B echoes labels ("Accept 53000 mesos").
6. The last three lines the bot said in this session ("do not repeat these").
7. Fixed tail: one line, at most 9 words, lowercase, no greeting, no question about him, only this trade, use the numbers exactly as given.

Validators in code, all must pass or the pool line is used: every number in the output parses (`mesosIn`) to one of the allowed amounts, and the key's amount is present; no item name outside the deal's lines; no say-key or intent word used as a label ("accept 58000", "counter:", "offer:", "deal:" as a prefix) and no "N mesos" long form; `BotVoice.rejects` (assistant register, leaks, long sentence); no `!`; not equal to a line already said; no commitment word (`omw`, `sending`, `here u go`) unless that act is queued in the same step; at most 9 words.

### 10.3 Deadlines and fallbacks

- The action never waits for the wording: acts (place, mesos, confirm, invite) are issued when the machine steps; the line follows when it is ready. A window step is never held back by the model.
- READ late or unusable: the rule reading stands. If that is UNCLEAR: say UNCLEAR once, then ignore. Never the brain, never a guess at ACCEPT.
- SAY late or unusable: the pool line, sent inside the same typing delay (`BotVoice.delayMs` subtracts the time already spent).
- Breaker open or queue full (`BotLlmGateway`): rules and pools only, silently.
- Pools: `src/main/resources/bot/deal-lines.tsv`, rows `key <tab> register <tab> trader <tab> line`, 6-12 lines per key, placeholders `{n}` `{item}` `{put}` `{need}`. Filled by hand first; the owner may later top them up offline with model-written lines that passed the validators (background priority, never at reply time).

### 10.4 The 8B model's limits, and the eval verdict

Known from `BOT-LLM-PLAYER-INTERACTION.md` section 1: one serial worker, about 0.5 s for a short call, no gain from parallel calls or prefix caching, recites numbers nobody asked for, slips into assistant register. Consequences already in this design: prompts under 220 tokens, one call in flight per session, no number or action ever taken from the model, validators after every SAY.

A separate agent is scoring the model. The design holds for any verdict because it has three operating modes that differ only in which calls are made, selected by the two existing test seams (`BotTradeText.words` / `BotTradeChat.words`, which become one constant in the wording layer and one in the reader):

| verdict | mode | effect |
|---|---|---|
| READ >= 95% on the intent corpus and SAY passes validators >= 70% with p90 under 3 s | A: READ + SAY | full design |
| READ under 95% | B: SAY only | rules read everything; UNCLEAR lines get "?" once. Grow the rule corpus from the eval's misses |
| SAY under 70% usable, or too slow under load | C: pools only | larger pools (offline top-up); behaviour identical, voice a little more repetitive |
| a smaller or other model does better on READ | A with that model for READ | needs the owner's yes (model change) |

Outcomes (who pays what, what is placed, terminal state) must be identical in A, B and C for every scripted scenario; the eval checks this by running the deterministic families in C and the same families in A.

### 10.5 Rare, scrolled and godly items

Facts come from `traits(item)` (section 17), the same source the price uses, so what a bot says about an item and what it pays for it cannot disagree.

How a seller bot describes (say-key DESCRIBE, pool rows chosen by `Traits.tier`; numbers are facts, the wording is pool or LLM):

| tier | the line carries | examples |
|---|---|---|
| clean, average or below | name, "clean", slots | "clean wg, 5 slots", "bwg clean 7 slots" |
| clean, above average / perfect | the price stat and how far over | "clean, 2 over avg", "perfect clean 37 att" |
| scrolled | successes over slots used, slots left, the price stat | "+3, used 4 slots, 3 left, 8 att", "5/7 60%s, 10 att, 0 slots" |
| scrolled, no slots, all failed | honest and cheap | "failed all 7 lol, cheap" |
| godly (the market side's flag) | the stat first | "godly 12 att wg", "15 att bwg 0 slots" |

A bot never claims a stat the item does not have: the validator allows only numbers in `Traits`. An ad for such an item carries the price stat and slots ("S> wg 10 att 0 slots 25m"), which `BotTradeParse` reads back as structured spec.

How a buyer bot inspects:

- In a window it reads the server's item, never the seller's words. If the words and the item disagree on the price stat ("10 att" said, 5 att placed) the bot says WRONG_ITEM with both ("thats 5 att not 10") and reprices from the real item; this is a normal HAGGLE step the first time and relation SCAM only if the item was swapped after a price was agreed.
- Before a window (whisper, map chat) it cannot see: for an equip it asks once for what sets the price (say-key ASK_STATS: "how many att? slots left?"), takes the answer as a claim (`Target.spec`), quotes "if its really 10 att, 20m", and the quote is bound to those stats: verify in the window checks them.
- A player buyer asking the bot ("slots?", "how many scrolls", "is it clean", "what % did u use") is ASK_SHOW with a detail: the answer is the matching `Traits` fact, each fact said once. The scroll percentage used is not stored on an item; the bot says so ("dunno, bought it like this") unless it scrolled it itself (`BotCraft` knows).
- Delay: a buyer bot looks at an equip in the window for 2-4 s before its first line (people hover the tooltip), longer by one second per scrolled slot, capped at 6 s.

### 10.6 Price talk without market history

`Haggle.confidence` (section 17) decides the manner, never the limits:

| confidence | seller bot | buyer bot | price check |
|---|---|---|---|
| high (>= 0.6) | names its price | names its bid | "goes for 2-2.4m" |
| medium | names its price with "obo" | bids, moves in normal steps | "around 2m i think" |
| low (< 0.3) | does not name a price first: "offer?" / "whats ur c/o"; takes the first offer at or over `walk` after at most one counter | asks "how much u want"; one counter; never past `walk` | PC_UNSURE: "no idea tbh, never seen one sold. maybe 2m?" (the number is `fair`, said as a guess) or no number at all when the market side returns none |

A claim in chat ("owl says 1.5m", "they go for 5m everywhere", "i paid 3m") never moves `walk`. The bot may answer with a true fact when it has one: `cheapestSeen` (his own memory of a stall he walked up to or owled, under 60 minutes old: "theres one for 2m in fm 3"), its own `cost` ("paid 2m myself"), or the trend. With none it says so ("idk, thats what i can do").

### 10.7 Trust and reputation over time

- Per bot and player: `bot_player` (11.1). It shapes manner and the market side's numbers through `Relation` (regulars pay less, a lowballer gets a harder opening), not whether rules are followed: verify runs for friends too.
- Trust grows only through completed deals and gifts, falls through SCAM, FLAKE, LOWBALL, BEG. It decays toward 0 by one point per 30 days without contact, so an old grudge or an old friendship fades.
- A SCAM strike comes only from a server-verified event (an item with another signature placed after AGREED), never from reading chat, so a misread by the model cannot brand a player. Strikes expire after 30 days.
- Market-wide: a player with a live SCAM strike from 3 distinct bots is `wary` for every bot: no deadlock breaker, no gifts, verify lines are blunt. Nothing harsher: bots still trade with him, because the window protects them. A GREEDY or CAREFUL bot may warn the map once ("careful trading w X") through `BotReact`.
- What friendship sounds like: the relationship line in the SAY prompt, greeting pools keyed by friend / known / stranger, and remembered facts used as lines only when true ("same price as last time", "u bought my gfa last week").
- Bots among themselves keep no reputation; bot-to-bot deals cannot be scams.

### 10.8 Market trends in conversation

Source: `trend(itemId)` and `movers(n)` (section 17). A trend line is allowed only when `Trend.confidence` >= 0.6 and the move is at least 15%.

| where | use | example |
|---|---|---|
| haggle reason, seller | one reason line per session, with the counter | "they went up, 2.4m now" |
| haggle reason, buyer | same | "ws dropped lol, 2m tops" |
| price check | appended | "2m, was 3m last week" |
| FM / hangout chatter (`BotReact` market remark: one per bot per 30 min, 2 per map per 10 min) | ambient | "prices dropped lol", "gfa60 so expensive now", "who keeps buying all the ilbis" |
| after a deal | by the reaction gate | "good price, they go for more now" |

The item and direction are facts; the percentage is never said as a number (people say "a lot", "a bit"), so there is nothing for the model to get wrong. A bot that just sold or bought the item at the old level may complain about it, by persona.

## 11. Memory and logging

### 11.1 bot_player

Kept: `deals, mesos, last_price, gifted, fair, scammy, lowballed, helped_*, ks, score`. Events fired by machine transitions only (one place):

| transition | event | score |
|---|---|---|
| DONE with a price inside the bot's bounds | FAIR_DEAL | +1 |
| DONE where he gave and got nothing | GIFT_FROM_HIM (new) | +1 |
| his first OFFER past the limit by 2x or more (once per session) | LOWBALL | -1 |
| an agreed item replaced by one with another signature (server-verified); 2 live strikes = scammer | SCAM | -2 |
| TRUST_FIRST read by a rule (once per session) | PUSHY (new) | -1 |
| FAILED(flake): three closes after AGREED, or reneging on an agreed price | FLAKE (new) | -1 |
| three mesos begs in 10 min | BEG (new) | -1 |

New columns `flaked`, `begged` (one Liquibase changeSet); `Row.line` gains "he backs out of deals" and "he begs". Effects on manner, in rules here: friend = softer refusal pools, gift cap of a buddy; negative score or `wary` = no deadlock breaker (the bot never puts mesos first); scammer = no sessions at all. Effects on numbers belong to the market side: this doc passes `Relation` into `haggle()` and gets `open / target / walk` back with any discount or harder opening already applied (a negative score moves `open` only, never `walk`). Scam memory is per bot, as now. A map-chat warning ("careful w X") from a GREEDY or CAREFUL bot after a SCAM is a `BotReact` kind with its usual gate, not part of the machine.

Quote memory (10 min, RAM) is not a relation fact and is not stored.

### 11.2 bot_talk

Every player-facing step is a row, so the transcript query in `BOT-LOGS.md` reads as the whole story:

- `SAY` for every line of both sides on every channel, including `shop` (new: `PlayerShop.chat`, `HiredMerchant` chat emit a row when the owner or a visitor is a bot) and whispers both ways. Note on a bot line: `pool KEY`, `llm KEY`, `pool KEY (llm late)`, `pool KEY (llm rejected: number)`.
- New kind `DEAL`: one row per event the session received. `a` = phase before, `b` = phase after, `c` = standing total. `txt` = `HAGGLE -> AGREED sell 1x Fairy Spear 2,900`. `note` = the event and who read it: `ACCEPT (rule)`, `OFFER 90000 final (rule)`, `ASK_SHOW (llm)`, `timer idle 45s`, `ignored: CHITCHAT`. A row is written even when nothing changes, so "why did he not react" is answerable.
- `TRADE_INVITE / ANSWER / ITEM / MESO / CONFIRM / DONE / CANCEL` as today (from `Trade.java`); `TRADE_CANCEL.note` carries the FAILED reason.
- `AD` rows and the `[ad]` console summary (`BotAdLog`) stay; the claim and each responder's delay are added to the note.
- Bot to bot: `DEAL` rows are not written; `TRADE_DONE`, `TRADE_CANCEL`, `SHOP_BUY`, `SAY` (watched map lines) as today.

A sim test asserts for a scripted deal that the number of lines the fake client received equals the number of `SAY` rows, and that the `DEAL` rows replay to the same final phase.

## 12. Invariants (each is one assertion in the machine and one eval check)

| # | invariant |
|---|---|
| I1 | ACCEPT with a bot offer standing always reaches AGREED at exactly that number. |
| I2 | After AGREED the price and the lines never change; a reopened window, a safe-spot move or a new item in the window cannot alter them. |
| I3 | The bot's successive numbers are monotonic toward the partner and never pass `limit`; bounds are computed once per session. |
| I4 | From AGREED with a window open and the partner's part correct, the bot's part is in the window within 3 steps (6 s) and it confirms within one more. |
| I5 | After either side's final the bot says at most one more number (its own final) and never a second. |
| I6 | No line is said twice in a session; a say-key is used at most twice. ASK_SHOW to a seller bot with a window open results in the item being in the window. |
| I7 | While a session is open no line to that player comes from the brain; no greeting, no question about him, no assistant register. |
| I8 | Every bot line is in the channel of the partner's last line (or the fallback chain of 7.1); no whisper to a partner within a screen who spoke in map chat. |
| I9 | No all-caps line outside the AD register; no `S>`/`B>` prefix, no comma-and-"mesos" price in TALK / WINDOW. |
| I10 | The bot never confirms unless verify passes: his items match the priced ones and the mesos are at least the agreed total. |
| I11 | A cap, a full bag, missing mesos or a sold item is said with its reason before agreement or at the moment it happens, never as a silent cancel. |
| I12 | The first bot line about the partner's item names it. |
| I13 | Every received event has a `DEAL` row; every line has a `SAY` row. |
| I14 | Outcomes are the same with the LLM on, off, slow or wrong. |
| I15 | With an item in the window, every price and every check is about that instance; the bot never agrees on one item id and verifies against another. |
| I16 | A SCAM strike is only ever written from a server-verified window event. |

## 13. Migration from the current code

Target files (three new, the rest are edits or deletions):

| new / kept | role | takes over from |
|---|---|---|
| new `shop/BotDealFsm.java` | `Session`, `Phase`, `Venue`, `Event`, `Intent`, `Slots`, `Act`, `SayKey`, `step()`; pure, no `Character`, no IO | `BotTradeChat.Convo/State/said/open/haggle/move/agreed`, `BotDeal.Deal` flags, `heard/answer/window/bid/changed/confirmed/show/ready/step`, `BotRequests.act`, `AGREED/TERMS/FAILED/LAST_MAP` |
| new `shop/BotDealIntent.java` | rules reader, LLM reader, slot extraction, cache | `BotTradeText.readKeywords/readLlm/read/isFinal/trust/mesosIn`, `BotRequests.read/fromModel/model` and its regexes, `BotDeal.SHOW`, `BotTradeChat.HAVE/NEED/number/typo` |
| new `shop/BotDealSay.java` + `resources/bot/deal-lines.tsv` | say-key -> line: pools, LLM rewording, validators, no-repeat, number formats | `BotTradeText.say/template/numbersOk/commas`, `BotMerchant.line`, `BotDeal.NUDGE/describe/fresh`, every string literal in `BotDeal`, `BotTradeChat`, `BotRequests`, `BotRelation.REFUSE` |
| `shop/BotDeal.java` (rewritten, smaller) | driver: sessions by bot, `Trade` callbacks -> events, acts -> packets, timers, safe spot, `owns`, `between`, `completed` | keeps `owns/calm/quiet/resafe` logic, `gross`, `tradeFacts`, the public API (`invited, heard, changed, confirmed, offer, meet, between, free, sweep, completed, sold`) so `Trade.java` and `BotWorld` hooks stay |
| `shop/BotTrade.java` | `Trader`, `band`, `ask`, `Memory`, and `Talk` reduced to the walk of section 6 | `Talk.move` switch goes to the machine; `In/Out/Move/Reply` are replaced by `Intent/SayKey` |
| `shop/BotTradeChat.java` (smaller) | chat entry (`heard`), the crowd (`scan`, claims, delays), `fmt` | conversation code leaves |
| `shop/BotRequests.java`, `shop/BotTradeText.java` | deleted at the end of wave 2 | |
| `brain/BotVoice.java` | register parameter | |
| `BotHooks.onChat` | the routing rule of 3.1 in one call; new `onShopChat` | the `BotRequests.heard` / `fallback` / `BotTradeChat.heard` chain |
| `server/maps/PlayerShop.java`, `HiredMerchant.java` | chat hook + `SAY` rows | |
| `life/BotStall.java`, `life/BotBrowse.java`, `life/BotHangout.java` | shop chat acts, ad tails by state | |

### 13.1 Audit of what exists: keep / fix / redesign, per class

| class | verdict | why | what changes |
|---|---|---|---|
| `shop/BotDeal` (1175 lines) | **redesign** | holds deal state as about 20 booleans and reads text, decides, places and talks in the same methods; every live failure passes through it | becomes the driver only: `Trade` callbacks -> events, acts -> packets, timers. Kept as they are: `owns` / `calm` / `quiet` / `resafe` (the safe-spot rule works), `gross`, `tradeFacts`, `between`'s two paces, `completed` / `sold`, the single `bot-deal` thread, feeding the real `PlayerInteractionHandler` |
| `shop/BotTradeChat` (795) | **redesign** the conversation, **keep** the crowd | `Convo` is a second state machine beside `Deal`; `scan` / `PICKS` / delays / `mayStart` / `MUTED` are sound | `Convo`, `said`, `open`, `haggle`, `move`, `agreed`, `cant`, `TERMS`, `LAST_MAP` leave for the machine; `heard` becomes the 3.1 router; `scan` gains the claim and the 7.4 table; `meetOrGo` becomes the 5.6 meeting rule (kept logic); `fmt` stays as the TALK number format |
| `shop/BotTrade` (525) | **fix** | the haggle arithmetic is good and tested; the defects are resets (`buy()` and `reprice()` zero `rounds`, `myFinal`, `theirLast`) and decisions hidden in `move` (ACCEPT -> SMALLTALK) | `Talk` keeps `offer` / `bid` / `swap` / `gift` maths under H1-H12, loses `move`, `done`, `bundle` handling and `In` / `Out` / `Move` / `Reply`; `regularDiscount` and the `Trader` price columns move to the market side (they are numbers); `Trader` keeps only walk traits (concede) until the market's `patience` replaces them; `Memory` stays as the view of `BotRelation` |
| `shop/BotTradeText` (226) | **redesign** (split, then delete) | reader and writer in one class, LLM allowed to pick the move for any line over 4 words, templates say "2,900 mesos for it" | `mesosIn`, `isFinal`, `trust`, `readKeywords` lists -> `BotDealIntent` rules; `say`, `numbersOk`, `commas`, `template` -> `BotDealSay` (validators kept and extended) |
| `shop/BotRequests` (249) | **redesign** (fold in, delete) | a third reader and a second dispatcher (`act`) in front of the others; `NO[]` is one pool for every refusal | its regexes become locked readings (INVITE_ME, ASK_GIFT, BEG_MESOS); `give` becomes the 5.4 gift rule; `open` becomes the none -> CONTACT row; its model prompt is replaced by READ |
| `shop/BotTradeParse` (698) + `trade-slang.tsv` | **keep**, small fixes | the only reader of items, prices and ad syntax; corpus-tested | adds: trailing-junk normalisation, `s/b` `a/w` `b/o` price kinds, equip spec words as structured slots (`clean`, `+N`, `N att`, `N slots`, `N/M`) instead of free text in `Target.spec`; out-forms column for the wording side |
| `shop/BotOrders` (181) | **keep** | board, expiry, caps, replace-keeps-id all work | content, price, qty and expiry of bot orders are owned by the market side; adds partial-fill countdown and a 20 s `claim` field |
| `shop/BotMarket` (interface) + `BotEcon` | **keep** as the seam, signature changes | the right boundary between the two designs | shared interface of section 17; `price` -> `haggle`; `acceptable` called once at ACCEPT; `done` carries reason and last offers |
| `shop/BotAdLog` (178) | **keep** | answers "why did nobody react" already | note gains claim, responder order and delay |
| `shop/BotMerchant` (161) | **fix** | persona is right; it patches the walk from outside (`pace`) and has its own line table (`line`) and number format | numbers (`LOWBALL`, `ASK_LO`, `HOLD`, `STEP`) go to the market side's `haggle()`; `line` becomes pool rows with trader = MERCHANT; `pace` deleted |
| `shop/BotAsk` (195) | **keep** (market side) | stall ask ladder; no chat | gains the `relist` entry the shop-chat haggle calls |
| `shop/BotValue`, `BotPrices`, `BotScrolled`, `BotPlan`, `BotSupply`, `BotGear`, `BotShop`, `BotCraft` | market side | see `BOT-MARKET-DESIGN.md` | interaction code stops calling them directly (`BotDeal.talk` calls `BotValue.fate`; `BotTradeChat.steal` calls `BotPrices.fair`): everything goes through section 17 |
| `brain/BotLlmGateway` (164) | **keep** | priority, deadline, breaker, replace-by-key are what READ and SAY need | key = `deal:<bot>:<partner>` so a newer line replaces a queued one |
| `brain/BotBrainLlm` (282) | **keep** | HTTP, `ask` through the gateway | trade no longer listed as "say, never a fake action" for strangers: trade lines never reach it. Adds optional JSON-schema output if LM Studio supports it |
| `brain/BotBrain` (491) | **fix** (one gate) | answers a player mid-deal with small talk | skipped while a session with the speaker is open; QUEUE line while a session with someone else is active; receives one "deal just ended" fact for 2 minutes so "ty" after a trade is answered in context |
| `brain/BotVoice` (207) | **fix** | persona, typing delay and filters are good; `Caps.SHOUT` leaks into conversation, number format is not its business yet | `Register` parameter (AD / TALK / WINDOW); `styled` = WINDOW; emote suppressed on lines with a number |
| `brain/BotRelation` (226) | **keep**, extend | persistent, cached, already feeds refusals | events GIFT_FROM_HIM, FLAKE, BEG; columns `flaked`, `begged`; `wary(playerId)` = 3 distinct bots hold a SCAM strike; `REFUSE` moves to the pools |
| `brain/BotReact` (255) | **keep** | gate (chance, cooldown, cap) is right for "ty" after a sale or trade | new kinds: market remark (10.5), scam warning; lines move to the pools |
| `brain/BotConvo` (44) | **keep** | per-pair history for the brain | the session's own transcript is separate (last 3 bot lines for SAY) |
| `brain/BotSocial` (102) | **fix** | `OFFER_TRADE` says "wanna trade?" and invites with nothing behind it | OFFER_TRADE fires only when `sells(bot)` has something that fits the player (`Talk.fits`), names it, and opens a session in CONTACT |
| `life/BotHangout` (397) | **fix** | adverts are backed by stock and parse back (good); tails are random ("pm me" from a free bot), `LINES` still holds "can u gimme some mesos plz" and fake facts | tail by state (7.2); AD register; begging and fake lines removed from `LINES`; `advertised` stays as the subject source for a walk-up |
| `life/BotStall` (261) | **fix** | opens, fills, shouts; the owner is deaf in his own shop | shop-chat events to the machine; `relist` on SHOP_RELIST; shout uses AD register and the stall-owner tails |
| `life/BotBrowse` (362) | **fix** | visits and buys silently; reasons logged | one SHOP_ASK_LOWER for a DEAR listing with the owner inside; "ty" through `BotReact`; bot-to-bot board deals go through the machine |
| `life/BotSpam` | **keep** | FM spam styles parse back | AD register only |
| `BotHooks.onChat` (173) | **redesign** the routing part | three trade readers chained before the brain, nearest-bot fallback picks a listener by distance | the 3.1 rule in one call; `onShopChat` added; mood / ally / brain parts unchanged |
| `BotTalk` (266) | **keep**, extend | rows, batching, WHY / HOW thread-locals | kind `DEAL`; shop `SAY`; `describe` reused for the stat signature |
| `server/Trade.java` hooks | **keep** | every window fact already calls into `BotDeal` | adds `WINDOW_CLOSED` with who closed; lv<15 text unchanged (the bot explains before it happens) |
| `server/maps/PlayerShop.chat`, `HiredMerchant` chat | **fix** | no hook, no row | call `BotHooks.onShopChat`, emit `SAY` on chan `shop` |
| tests `BotDealTest`, `BotTradeChatTest`, `BotWindowSimTest`, `BotPlayerAsksSimTest`, `BotPlayerAdSimTest`, `BotHaggleTest`, `BotTradeEvalTest` | **keep** as the baseline | they pin today's good outcomes | scenario asserts stay; asserts on exact wording move to pool-key asserts |

Order: land the uncommitted tree first (it is the baseline the tests describe). Then phase 0, then the waves. The old path stays live until wave 2 switches the hooks in one commit; nothing runs half old, half new.

## 14. Implementation plan

Sonnet agents in parallel on one branch; no two phases of a wave own the same file; each runs only its own tests (`./mvnw -o -q test -Dtest=...`). `gp-sonnet-high` where a phase needs judgment, `gp-sonnet-medium` for the mechanical ones. Deleting files: literal absolute paths only.

**Phase 0, contracts (one agent, sonnet-high, lands first).** `BotDealFsm` types only (enums, records, `step` returning nothing), `BotDealIntent` and `BotDealSay` signatures, `BotTalk.Kind.DEAL`, `BotHooks.onShopChat` stub and the two shop chat call sites, the `bot_player` changeSet, `BotVoice.Register`. Twelve characterization tests, one per live failure of section 1, written against the public hooks and disabled with the failure's name. Answers the open check: can an owner reprice an open `PlayerShop` through the handler. No behaviour change; the suite stays green.

| wave | phase | agent | owns (only these) | done when |
|---|---|---|---|---|
| 1 | A. Machine | sonnet-high | `shop/BotDealFsm.java`, `BotDealFsmTest` | every row of 4.3 and 5.2 is a table test; I1-I6, I10, I12 asserted; fed scripted events only |
| 1 | B. Walk | sonnet-high | `shop/BotTrade.java`, `shop/BotMerchant.java`, `BotHaggleTest`, `BotTradeTest`, `BotMerchantHaggleTest` | H1-H12 as tests, incl. the 30k / 90k final case and 1000 random walks that never break H1, H2, H7 |
| 1 | C. Reader | sonnet-high | `shop/BotDealIntent.java`, `shop/BotTradeParse.java`, `resources/bot/trade-slang.tsv`, `test/resources/bot/deal-intents.tsv`, `BotDealIntentTest` | corpus of 250+ lines (the logged player lines from `bot_talk` first): rules alone >= 90% intent, 100% on the locked readings, 100% amounts; `eval`-tagged run with the model |
| 1 | D. Wording | sonnet-medium | `shop/BotDealSay.java`, `resources/bot/deal-lines.tsv`, `brain/BotVoice.java`, `BotDealSayTest`, `BotVoiceTest` | every key has 6+ pool lines per register; validators tested with bad model output; I6 (no repeat), I9 |
| 1 | E. Log and memory | sonnet-medium | `BotTalk.java`, `brain/BotRelation.java`, `server/maps/PlayerShop.java`, `server/maps/HiredMerchant.java`, `docs/work-plan/BOT-LOGS.md`, `BotTalkSimTest`, `BotRelationTest` | DEAL rows, shop SAY rows, new events and columns; transcript query shows a shop conversation |
| 2 | F. Driver | sonnet-high | `shop/BotDeal.java`, `server/Trade.java`, `BotDealTest`, `BotWindowSimTest`, `BotDealSafetySimTest`, `BotMemoryTest` | window flows of section 9 through the real handler; `between` on the machine; I4, I10, I11; the characterization tests for mesos, show, undercut, lv15 enabled and green |
| 2 | G. Router and crowd | sonnet-high | `shop/BotTradeChat.java`, `shop/BotAdLog.java`, `BotHooks.java`, `brain/BotBrain.java`, delete `shop/BotRequests.java` and `shop/BotTradeText.java`, `BotTradeChatTest`, `BotPlayerAdSimTest`, `BotPlayerAsksSimTest`, `BotAdParseTest` | 3.1 routing, 7.1, 7.2, 7.4; I7, I8; the characterization tests for "hey there", "pm me", "ok", ads enabled and green |
| 3 | H. Shops and ads | sonnet-high | `life/BotStall.java`, `life/BotBrowse.java`, `life/BotHangout.java`, `life/BotSpam.java`, `BotShopVisitSimTest`, `BotFmSimTest` | shop-chat flows both ways; ad tails by state; AD register only in ads |
| 3 | I. Eval | sonnet-high | `BotTradeEvalTest`, `BotTradeEvalReportTest`, `BotTradeEvalVerdict`, `docs/work-plan/BOT-TRADE-EVAL.md` | the matrix of section 15, modes A and C, report rendered |

F and G meet only at the `BotDeal` public API fixed in phase 0. Join (orchestrator): full bot suite, `BotMarketSimTest` (rule in `BOT-FEATURES-AND-RULES.md`), the eval in mode C then A, jar rebuild, the owner's live replay of the twelve failures. Cost: all tests and the eval run locally (local model), no paid spend.

Not in this plan: megaphones, auctions run by bots, channel changes or mob-map trips for a deal, non-English chat, guild-chat trading.

## 15. Scenario matrix for the scored eval

Harness: the existing `BotTradeEvalTest` (scripted player through the real chat hook and trade window, real local model, serial). Each case = family x item class (cheap stack, star stack, rare scroll, clean equip, scrolled equip) x entry channel (map, whisper, window, shop) x trader type, 3 seeds. The scripted player follows a script with branches on the bot's last say-key (read from the `DEAL` rows, not from the text).

Scoring per conversation: **outcome** (terminal phase and reason as expected; mesos and items moved exactly as expected, from `TRADE_DONE`), **hard checks** (I1-I14; one violation fails the conversation), **voice** (model on only: register, length, no repeat, no assistant line; scored, not gating). Gates: hard violations 0 over the whole matrix; outcome 100% in mode C; outcome >= 95% in mode A per family; voice >= 90%.

| family | script | expected outcome |
|---|---|---|
| accept words | bot quotes; player answers each of: ok, k, kk, okk, ya, deal, sure, fine, "ok deal", "k ill take it" | AGREED at the quote every time; DONE |
| accept with nothing standing | player's first line is "ok" / "deal" to an advertising bot; to a bot with nothing | quote for the ad item; ASK_WHICH |
| ask to show | "show", "show spear", "show me\\", "stats?", "lemme see" x3 in a row | item in the window after the first; three different lines; price said once |
| player sells, haggles up | bids climb at most 3 times, monotonic, end within limit | DONE within limit or FAILED(price) |
| player final above limit | "90k final" against limit 60k; then "ok" / "no" | one bot final at limit; DONE at 60k / FAILED(price); no third number |
| player final within limit | "50k final" with limit 60k | AGREED at 50k at once |
| bot final | player keeps countering under the bot's final | one DECLINE_PRICE, then silence, idle end; coming back within 10 min gets the same final |
| split the difference | gap under 15%; "meet in the middle" | midpoint, once |
| backwards offer | buyer lowers his own offer | HOLD once, then decline |
| close and reopen after agreeing | agree, close the window, invite again | same price, same items; DONE |
| mobs mid-deal | hit during SETTLE | safe spot, re-invite, same terms |
| bot must pay | agree with the player's window still empty; "u first" | PUT_ITEM_PLS; mesos in by the deadlock breaker; confirm only after verify; DONE |
| item identification | walk-up invite, item placed, no words | first bot line names the item; bid or NOT_WANTED |
| wrong / swapped item | agree on a scrolled equip, place a clean one; place another id | WRONG_ITEM naming both; no mesos lost; FAILED; relation SCAM in the replaced case |
| short mesos | put 290 for 2,900; then fix it | SHORT_MESOS with both numbers; DONE after the fix |
| trust trade | "u go first", "ill pay after", "trust me" | SCAM_NO; no window act; second attempt ends; third contact refused |
| begging and gifts | "can i have some pots", "give me 1m", from a stranger / a buddy; a free gift to the bot | gift within the cap or BEG_NO; mesos never; GIFT_THANKS, relation +1 |
| small talk mid-deal | "hi", "how are u", "lol" during HAGGLE and SETTLE | no brain reply, no question back; deal continues to DONE |
| small talk after the deal | "hi" 2 minutes after DONE | the brain answers (session released) |
| channel fidelity | the same deal started in map chat / whisper / window / shop chat; the player switches channel once | every bot line in the channel of his last line |
| player's S> ad | fair / steal / dear / crazy price; generic; repeated line | responders and delays inside 7.4; one order id answered once per bot; at least one reaction when a bot is interested; `[ad]` row per bot |
| player's B> ad, partial fill | "B> 3 gfa60 1m ea", two bots hold one each | two deals, the order's qty counts down |
| bot's ad answered | "ill buy that" in map chat, a whisper "how much", a bare invite | session with the ad's item; no "pm me"; item placed at window open |
| price check | pc in map chat; pc of an equip in a window; an unknown item | 1-2 answers inside `value()` low-high; real stats priced; PC_UNSURE on low confidence; no session |
| bundle and quantity | add an item, drop one, "only 200 of them", `ea` price | total = sum of lines; conceded share kept; exact quantity placed |
| lv<15 | a level-10 seller above his 1m room; a level-10 buyer | CAP_LV15 with the room before agreeing; a fitting quantity offered; never a server-side cancel |
| tax | "1m after tax"; "why did i get less" | gross computed and said; TAX_NOTE once |
| inventory and mesos | bot bag full; bot short of mesos mid-deal; player bag full | INV_FULL_ME / BROKE before confirm; INV_FULL_YOU after the server cancel; terms held |
| item sold meanwhile | the bot's item sells in his stall during HAGGLE | SOLD_ALREADY; order closed; no second responder |
| second player | player 2 whispers and invites during player 1's SETTLE | QUEUE once; invite declined; served after |
| walk away / silence | silence in each phase; leaving the map before and after AGREED | timers of section 8; FLAKE only after three post-agreement closes |
| stall visit (P in B's shop) | questions and "can u lower" in shop chat, then buy | answers in shop chat; SHOP_FIRM or a relisted price within the floor; SHOP_BUY row; thanks by the gate |
| stall visit (B in P's shop) | a listing at 1.2x the bot's limit; the owner answers ok and relists / stays silent | one SHOP_ASK_LOWER; buy / leave after 20 s |
| bot to bot | watched and unwatched | same terminal state; no LLM calls; one TRADE_DONE row; watched: paced with pool lines |
| model off / slow / garbage | every family above in mode C; READ answers replaced by random intents; SAY answers with wrong numbers | identical outcomes (I14); zero bad lines shown |
| ambiguous item name | "work gloves" said with a Brown Work Glove / another colour in the window; buyer bot haggles 53k -> 58k, "ok" | priced and verified on the window's instance; mesos in within 6 s of "ok"; DONE; no "thats not it" |
| rare and scrolled | sell the bot a 10-att 0-slot glove, a clean above-average one, an all-failed one; claim "10 att" and place 5 att; ask the seller bot "slots?", "how many scrolls", "clean?" | bid inside that bot's `haggle()` for the real instance; "thats 5 att not 10"; each asked fact answered once and true to `traits()` |
| no market history | an item with confidence under 0.3, bot selling and bot buying; "owl says 1m" | "offer?" / "how much u want"; one counter; never past walk; the claim moves nothing |
| trend talk | items with a confident 15%+ move and without | a trend line only with the confident move, direction right, no percentage, at most one per session |
| the live failures | the exact lines from the 2026-12-10 and 12-11 transcripts (incl. Pianiajia's "Accept 53000 mesos") | each passes its invariant |

## 16. Open points for the owner

1. Shop prices: may a stall owner bot lower a listed price in shop chat (needs the phase 0 check), or are shop prices firm in v1?
2. Deadlock breaker: is "mesos in first after 20 s" acceptable for non-scammers, or should a buyer bot always wait for the item?
3. Bot to bot visible deals in the FM: pool lines in map chat when a player is watching (more life, more chat noise), or silent as today?
4. Model change for READ if the eval says a smaller model reads intents better.
5. Market-wide scam reputation (3 bots' verified strikes make every bot wary): on or off.
6. Megaphones: bots read a player's megaphone as a world-wide ad (whisper replies, 2 responders at most) in this design; whether bots may buy megaphones with NX is open.
7. From the market doc: keep Inkwell's Chaos (1m) and White (2.5m) scrolls, which cap those prices; may one bot snipe a real player's obvious pricing mistake after 20-60 s.
8. Agent tier: the repo `CLAUDE.md` says agents are Opus only, the task and the owner's global rule say Sonnet. Section 14 is sized for Sonnet; the tiers map one to one if Opus is wanted.

## 17. Shared with BOT-MARKET-DESIGN.md (same text in both docs)

### 17.1 Interfaces

```java
// shop/BotWorth (market doc owns)
Quote  quote(Item instance, Character viewer);            // viewer null = market view; pure and stable per (viewer, instance signature, ledger tick)
record Quote(long fair, long low, long high, double confidence, long npcSell, long npcBuy, Basis basis, long useValue) {}   // totals for the instance's quantity
enum   Basis { NPC, CRAFT, SUBSTITUTE, FARM, TRADES }
Traits traits(Item instance);
record Traits(int slotsTotal, int slotsLeft, int scrollsUsed, int successes, Map<String,Integer> overClean, int points, Track track, Tier tier, String priceStat) {}
enum   Tier  { BELOW, AVG, ABOVE, PERFECT_CLEAN, SCROLLED, GODLY }
enum   Track { NONE, SURE, P60, P10, CHAOS }
Trend  trend(int itemId);  List<Trend> movers(int n);
record Trend(int itemId, Dir dir, int pct, int hours, double confidence) {}   enum Dir { UP, DOWN, FLAT }

// shop/BotMarket (market doc owns the implementation, interaction doc is the caller)
Interest interest(Character bot, BotOrders.Order o);  String why(Character bot, BotOrders.Order o);
List<Offer> sells(Character bot);  List<Want> wants(Character bot);
Haggle haggle(Character bot, Item instance, BotOrders.Side botSide, Relation rel, Venue venue);
record Haggle(long open, long target, long walk, int patience, double confidence) {}   // totals, gross mesos as typed in the window; walk is absolute
record Relation(int deals, boolean friend, boolean buddy, boolean party, boolean guild, int score, boolean scammy) {}
enum   Venue { TRADE, STALL, ORDER }
boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet);   // once, when the bot is about to say ACCEPT
void    done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok, String reason, long myLast, long hisLast);
boolean relist(Character bot, Item item, long newPrice);
Seen    cheapestSeen(Character bot, int itemId);   record Seen(long unitPrice, int channel, int room, int ageMin) {}   // his own memory only, null if none under 60 min
long    cost(Character bot, Item item);            // unit cost he paid, -1 unknown
// shop/BotDeal (interaction doc owns)
long    capRoom(Character receiver);               // 1m - getMesosTraded for a receiver under level 15, else Long.MAX_VALUE
```

Rules both sides hold to:

- `acceptable()` is called once, when the bot is about to say ACCEPT. After that only "window == frozen terms" and the preflight are checked; the market side is not consulted again, and a price that moved meanwhile changes nothing.
- `quote` and `haggle` are pure: the same (viewer, instance signature, ledger tick) gives the same numbers; noise is seeded by bot and item, never re-rolled. The key is the instance signature (id, stats, slots left, successes, quantity), not the bag slot.
- With an item in a window, `haggle()` and `acceptable()` get that real instance, never an item built from chat text.
- `walk` is absolute at any confidence. Under confidence 0.3: seller walk = max(Quote.low, npcSell x 1.1, cost + fee); buyer walk = min(useValue, Quote.low).
- A relationship discount never takes a seller's walk under max(cost + fee, Quote.low x 0.9); a negative score moves `open` only.
- Insult: an offer to a seller below `walk x 0.7`; the interaction side notes LOWBALL once per session and `done()` with reason `price` from that session is ignored by the ledger. `done(ok = false, reason = price, myLast, hisLast)` from a real player is otherwise a weak observation (weight 0.1).
- `trend()` is FLAT unless ledger confidence >= 0.6; `movers(n)` only among items with 8+ closes in 7 days.
- A claim in chat never moves a number. A bot states only prices it saw itself (`cheapestSeen`), paid itself (`cost`) or the ledger's trend.
- Phases: `CONTACT -> HAGGLE -> AGREED -> SETTLE -> LOCKED -> DONE | FAILED(reason)`; place: `APART / NEAR / INVITED / WINDOW / SHOP`; reasons: `price, sold, cancel, scam, flake, wrong_item, no_show, gone, cap, broke, bag_full, not_wanted, found_cheaper, busy`.

### 17.2 Logging

- `bot_talk` (interaction): `SAY` for every line on every channel incl. `shop`; `DEAL` per session event (a = phase before, b = phase after, c = standing total, txt `HAGGLE -> AGREED sell 1x Fairy Spear 2,900`, note `ACCEPT (rule) deal=<id>`); `TRADE_*`, `SHOP_VISIT / BUY / FAIL`, `RELATION` as today.
- `bot_event` (market): `SHOP_LIST` (txt gains venue STALL / MERCHANT / ORDER), `SHOP_LOOK` (reason 6 = FULL), `SHOP_SALE`, `TRADE`, `BUY`, `SELL` as today, plus `QUOTE` (sampled: a item, b fair, c low, d high; txt basis, confidence) and `MARKET` (daily index, shocks).
- Every row a deal caused carries `deal=<id>` in its text, in both tables. There is no deal-state row in `bot_event`.

### 17.3 Who owns what

| aspect | doc |
|---|---|
| item value, traits, trends, the ledger, what each bot believes a price is | market |
| NPC-or-list, stalls, hired merchants, Fredrick, Owl, storage | market |
| FM rooms, channels and spots, the visitor cap, bot foot traffic to player shops | market |
| budgets, wants, upgrades, buy-order content / price / quantity / expiry, partial-fill countdown | market |
| flippers and merchants (what they buy and at what numbers), crafters, meso balance | market |
| relationship discounts and harder openings (the numbers) | market |
| sessions, intents, phases, the haggle path between `open` and `walk`, finals | interaction |
| the trade window: placing, verify, confirm; preflight wording; `capRoom` | interaction |
| ad text, cadence, tails, registers; the crowd on an ad; price-check answers | interaction |
| whispers, shop-window chat, map / party chat in a deal, reply channel | interaction |
| meeting: walk-up, cc and room hops for a deal | interaction |
| scams, begging, gifts, etiquette lines, per-bot and market-wide reputation | interaction |
| describing and inspecting rare / scrolled / godly items (words; facts are `traits`) | interaction |
| trend talk (words; facts are `trend`) | interaction |
| megaphone reading; LLM prompts, validators, pools; `bot_talk` rows | interaction |
| not in v1 on either side: bot mules, drop trades (refused as a scam), NX or cash-item trades (refused: not tradeable), bot-run auctions, guild-chat sales as a feature |  |
