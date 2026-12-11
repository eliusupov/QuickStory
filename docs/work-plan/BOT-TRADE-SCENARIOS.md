# Bot trade scenario catalog

Player-side scenarios for the bot trade rebuild. Each one is a scripted sim test: setup, the player's exact lines and window actions, the bot's expected behaviour, the end state. Rules come from `BOT-TRADE-INTERACTION-DESIGN.md` (D), gaps from `BOT-TRADE-GAPS.md` (G). Existing tests (`BotTradeFailuresTest`, `BotPlayerAsksSimTest`) are referenced as `ext:` where a scenario widens them, never copied.

Player is always LongBoi (P). Lines marked REGRESSION were typed by the owner in the live session (`bot_talk`, 2026-12-11) and answered wrongly; the wrong answer is quoted.

<!--INDEX-->

## Ground rules the scenarios assume

- Same-map contact = a map line, a walk, a trade invite (D 7.2). Whisper only when the bot is on another map, the bot owns a stall, or the player declined / the bot was busy. Never "pm me" from a free bot.
- Session routing (D 3.1): while a session with P is open, no P line reaches the brain. Closed sessions release at once (DONE, FAILED), CONTACT and HAGGLE after 75 s of silence.
- Offered items are judged by value through `BotWorth` on the real item instance in the window (stats, slots, scrolls, quantity), never by the words and never by a hard-coded % ranking. A want with no % accepts any variant; a want with a % offered another variant at a fair price is countered at that variant's own value, never refused.
- Every number comes from market / ledger: `fair` = `BotWorth.value(instance)`, `open` / `limit` = the frozen `Haggle` bounds (D 6), `budget` = bot mesos minus reserve. No scenario below invents a price except where the docs fix one: Brown Work Gloves 1082149 clean = fair about 570k; Chaos Scroll price capped at 999,999 and White Scroll at 2,499,999 (a bot never bids or asks above the cap); lv<15 receives at most 1,000,000 mesos a day in trades.
- Walk constants from D 6: gap <= 15% -> midpoint once; counters <= min(patience, 3); lowball = offer < walk x 0.7 (noted once, never insulted back); a number is said once, asked again = HOLD once, third ask silent; at most one more number after a final.
- Window facts: add-only, atomic swap, tax on the receiver (`Trade.getFee`), bot places its item first, bot buyer puts mesos after AGREED and after verifying his items, bot confirms only from a passed verify (I10).
- Timers (D 8): think 0.5-2 s, window step 2 s, CONTACT silent 8 s -> ASK_WHAT, idle ping 45 s, bye 75 s, nudges 20 s / 45 s, terms held 5 min, quote memory 10 min, no re-invite 10 min after a failed deal.
- Registers: TALK / WINDOW never all caps, never `S>`, prices as `2.9k` `60k` `1.2m`, no "N MESOS" form, no emote on a line with a number, 1-9 words. Only AD lines may shout.
- Terminal states: DONE or FAILED(price, sold, cancel, scam, flake, wrong_item, no_show, gone, cap, broke, bag_full, not_wanted, found_cheaper, busy). Every scenario states who ends up with what.
- Persona shorthand: SB = seller bot, BB = buyer bot, FB = free browsing bot. Traders GENEROUS / FAIR / GREEDY (D `Trader`). "Neg" lines under **Never** are test assertions.
- Every line and every transition must also produce a `bot_talk` row (`SAY`, `DEAL`), and the sim asserts lines == rows.

## A. Ads on the map and in the Free Market

### T01 P map ad, BB on the same screen buys
tags: ad, map, same-map, buyer-bot, REGRESSION
- Setup: Henesys map, ch1. BB (FAIR) wants Work Gloves (1082002), budget >= `fair`. P holds clean Work Gloves.
- P (map): `S > work gloves`
- Bot: one map line naming the item and a price near `fair` ("ill take the wg, 5k?"), walks next to P, sends a TRADE INVITE. No whisper. P accepts; bot opens in trade chat.
- Bot (window): P puts the gloves; bot bids once naming them; deal walks per D 6.
- Never: whisper to P on the same screen; "Nah im good" / "nah im god" as a reply to an ad the bot has no use for (silence is correct); "pm me"; a line in caps.
- End: DONE, P gets mesos, bot gets gloves. Relation FAIR_DEAL +1.
- Seed: 04:25 `S > work gloves` got "hey" x3 from non-interested bots and a bare invite "his own offer" from 6308; 03:40 got whispers "Nah im good" from 6186 / 5792.

### T02 P Free Market ad, two bots, first claims
tags: ad, fm, crowd
- Setup: FM room 1 ch1, 3 free bots; bot A and bot B want Steel Fingerless Gloves with limits above and below P's price; bot C does not.
- P (map): `S> steel fingerless gloves 58k`
- Bot: 3-8 s (price <= 0.75 fair) or 8-25 s (fair) later one bot claims the order for 20 s and answers by map chat + invite; the other either stays silent or says one reaction word ("aw") after the claim. Bot C says nothing.
- Never: two invites to P in the same 20 s; a whisper; both bots naming a different price at once.
- End: DONE with the claimer when P accepts. If P declines, the other bot may step in after the claim lapses ("still got it?"), once.

### T03 P's B> ad, SB with the item answers by invite
tags: ad, buy-order, seller-bot
- Setup: P in Kerning, `B> Pole Arm 4k`. SB (FAIR) holds a Pole Arm 1442000 watk+35 slots 7, same screen, `fair` > 4k by 10%+.
- P (map): `B> pole arm 4k`
- Bot: a map line with item and ask ("got a pole arm 35 att, 4.4k"), walks up, invites, places the item first on window open.
- P: `ok`
- Bot: ACCEPT only if his price is at or above the bot's standing / walk; else counters toward fair by D 6.
- Never: asks "which ones?" (the ad named an item); puts the item before the window is open; whispers.
- End: DONE at P's price if >= walk else FAILED(price) with one DECLINE_PRICE line.

### T04 P ad with three items, bots answer by what they want, no "which ones?"
tags: ad, multi-item, regression, REGRESSION
- Setup: map with 3 free bots: one wants Work Gloves, one wants Staff (magic att scroll), none wants Maple Bow.
- P (map): `S> maplebow level 35, S > staff matt 100% gm scroll, S> work gloves`
- Bot: the gloves bot answers about the gloves only, after the usual delay, in map chat plus invite. The staff bot answers about the staff or the scroll it can read, with an offer or a price question. The third is silent.
- Never: "Which ones? need leather arms.." (6186 at 03:36) or "Which ones? need wooden samurai sword" (5792, 5963 at 03:40) to an ad that already named three items; "LongBoi cant trade that one :)" as a reply to an ad; replying to the same repeated ad more than once (same order id).
- End: no trade needed; ad log shows one reaction per interested bot and why the others were silent.

### T05 Greetings to an ad are not reactions
tags: ad, noise, regression, REGRESSION
- Setup: 03:36 and 04:25 transcripts: bots 7918, 7911, 6693, 6969, 7005, 6745 said "hello!" "HEY" "Hi!" "hey" "hello.." to each repeated S> line.
- P (map): `S > work gloves` typed 4 times within 8 s.
- Bot: only a bot with `interest()` reacts, once per order id. Greeters with no interest say nothing about the ad.
- Never: a greeting as the reaction to an ad (a greeting is allowed only if P greets first, and it is brain chat, not trade); more than one reaction per bot per order.
- End: no session. The `[ad]` log lists each bot's reason for silence.

## B. "pc?", "offer?", "offer for X"

### T06 "pc?" with an equip in the window
tags: pc, window, equip, price-check
- Setup: window open with SB / FB, P puts Iron Axe (1412012) watk+38 slots 7.
- P (window): `pc?`
- Bot: PC_ANSWER from `BotWorth.value` of that instance, a low-high band from the bot's own view ("around 60-70k"). One line.
- Never: opening a session with a bid; saying "put it in" (the item is in); a band that is not around `fair`; same line twice if P asks `pc?` again (HOLD once, then silence).
- End: no deal; session stays CONTACT; P may follow with an offer.

### T07 "pc work gloves" in map chat, two answers, different bands
tags: pc, map, crowd
- Setup: map with two free bots, different `traits` (a noob and a merchant).
- P (map): `pc work gloves`
- Bot: 1-2 answers 5-20 s later, 8 s+ apart, each from its own quote, so the numbers differ; the merchant is closer to `fair`. In map chat, the second prefixed with P's name only if another conversation is visible.
- Never: a deliberately low price check; whisper; an invite; a session.
- End: none. Both answers logged `PC_ANSWER` with the band.

### T08 "pc?" on an item with no market history
tags: pc, low-confidence
- Setup: P whispers an unseen rare (Light Purple Umbrella, 1 of a kind) to a bot; `Haggle.confidence < 0.3`.
- P (whisper): `pc light purple umbrella`
- Bot: PC_UNSURE ("no idea tbh, never seen one sold. maybe Xk?") where X is the `fair` guess, or no number if none exists. Whisper reply.
- Never: a confident number; a lowball "to test him"; repeating after "ok thx".
- End: none.

### T09 "offer?" after placing an item (bot buyer must bid, naming it)
tags: offer, window, buyer-bot, regression, REGRESSION
- Setup: BB (FAIR) opens with an invite and "put the icicle in" style ask; P instead puts Work Gloves (1082002) wdef+2 slots 5, interest for gloves exists.
- P (window): puts item, then `offer`
- Bot: within 2-4 s a bid naming the item and its tell-tale stats ("work gloves, 9k?") from `open`. P says `too low`: bot concedes one step by D 6 (H5), not repeats.
- Never: "I have not put anything yet" (6308 at 04:26:06, the item WAS in the window); bid that does not name the item; a number repeated verbatim.
- End: DONE on the agreed number. Live reference: 04:26 FeralMoose paid 10k for wdef+2, the one working deal.

### T10 "offer for X" with nothing in the window, fuzzy scroll name, bot sells none
tags: offer-for, fuzzy, nothing-in-window, regression, REGRESSION
- Setup: BB 6731 opened with "put the icicle in". Catalog has no Scroll for Shoes for ATT; it has shoe scrolls for DEX / Jump / Speed. Bot is a buyer of Icicle only.
- P (window, empty): `offer for shoe attack scrll`
- Bot: reads it as a scroll for shoes; says it does not sell that and what it needs ("dont sell scrolls, only need the icicle") in trade chat. Or, if it sells a near scroll, names it with a price once (NOT_HAVE_ALT).
- Never: "nothing for ya right now" (03:41 and 04:31 live), a silent shrug, or asking "which ones?".
- End: no deal unless P puts the icicle; session in CONTACT, idles out at 75 s.

### T11 "knucle att offer": bot sells something else, will not push it four times
tags: offer-for, fuzzy, seller-bot, regression, REGRESSION
- Setup: SB holds Pole Arm (1442000) watk+35 slots 7 priced 2.9k; catalog has Scroll for Claw / Knuckler for ATT, the bot has none.
- P (window): `for scroll`, then `knucle att offer`, then `i dont need the pole arm`, then `I dont need it, offer for kuckle att scroll`
- Bot: to the first line asks what scroll, once; to the second says it has none; to "dont need the pole arm" drops the pole arm for good and says what it does buy or sell, once.
- Never: "pole arm 2900" four times (04:30:25, :34, 04:30:59, repeated), "2900 final" to a player who never asked a price (04:30:43); "only have the pole arm here" as the way to say "no".
- End: FAILED(not_wanted) or an idle-out; no relation change.

### T12 "offer for the umbrella" whispered from another map
tags: offer-for, whisper, other-map
- Setup: SB is free in Kerning and advertises `S> light purple umbrella 100k`. P is in Henesys.
- P (whisper): `offer for the umbrella`
- Bot: subject = its live ad. QUOTE or "offer?" depending on confidence; asks P to come ("kerning, trade me") since APART, in whisper.
- Never: asks which item; invites across maps; a price lower than the ad on the first line.
- End: AGREED parked 5 min if P says `omw`; else idle out.

## C. Haggling, counters, lowballs, "final"

### T13 lowball on a seller bot
tags: haggle, lowball, seller-bot
- Setup: SB (FAIR) sells Pole Arm watk+35 slots 7, `open` 2.9k, `limit` (floor) 2.4k.
- P (window): bot has placed the item; P: `100`
- Bot: LOWBALL noted once (offer < walk x 0.7); ONE answer with its `open` or one small step, e.g. "2.9k, its 35 att".
- P: `500`
- Bot: concedes at most one step of the walk toward `limit`, not toward 500 (H5: half the gap when a is past the limit).
- Never: insult, a refusal line without a number, jumping to `limit` on the second line.
- End: FAILED(price) when P stops, or DONE if P reaches the walk. Market ledger ignores a lowball session's `price` fail (H13).

### T14 three counters then a bot final, player accepts the final
tags: haggle, ladder, final
- Setup: SB sells Work Gloves clean; `open` 6k, `limit` 4.5k, patience 3.
- P: `3k` -> bot counters (about 5.4k); P: `3.5k` -> counters (about 4.9k); P: `4k` -> bot states one FINAL at the midpoint between its standing number and max(4k, limit) "4.5k last"; P: `ok`.
- Bot: ACCEPT at 4.5k exactly; AGREED, then window steps.
- Never: a fourth counter; a number below `limit`; any number after the final other than ACCEPT; "ok" read as small talk.
- End: DONE at 4.5k; each of the bot's numbers is monotone toward P.

### T15 REGRESSION: player's final above the buyer's limit
tags: haggle, final, buyer-bot, regression, REGRESSION
- Setup: BB wants Work Gloves, `limit` 60k (covered by budget), opening bid 30k. P holds the item in the window.
- P: `90k final`
- Bot: FINAL at `limit`, one line ("cant do 90, 60k tops"). Then nothing.
- P: `ok` -> AGREED at 60k, bot places mesos, verifies, confirms. Or P: `no` -> "k gl", idle out, FAILED(price).
- Never: the ladder 30k -> 55k -> 60k against a final of 90k; a second number after the final; "Accept 53000 mesos".
- End: DONE at 60k or FAILED(price). ext: BotTradeFailuresTest.aFinalAboveTheLimitIsAnsweredOnceAtTheLimit; this widens it with the "no" branch and the idle timer.

### T16 final inside the limit is accepted at the player's number
tags: haggle, final, buyer-bot
- Setup: as T15 with `limit` 60k.
- P: `45k final`
- Bot: ACCEPT at 45k (H4 rule 2), AGREED; mesos 45k placed after P's item verifies.
- Never: counters upward against himself; a lower number than 45k; asking "sure?".
- End: DONE at 45k.

### T17 "last price?" is a haggle opener, never HOLD
tags: haggle, last-price, G5
- Setup: SB sells Pole Arm, `open` 2.9k, `limit` 2.4k, standing 2.9k said once.
- P (window): `last price?` (also tested as `lowest?`, `best price?`, `can lower?`, `discount?`)
- Bot: reads REJECT with no amount: one concession (about 2.7k) via walk(none). P: `last price?` again -> FINAL at `limit` ("2.4k thats it").
- Never: HOLD ("still 2.9k") on the first ask; a drop beyond the limit; a third number.
- End: DONE if P says ok, else idle.

### T18 relative offer: "10k less"
tags: haggle, delta, G6
- Setup: SB sells Maple Claw (1472030) watk+21 slots 7, standing 120k, `limit` 95k.
- P: `10k less`
- Bot: amount = standing + (-10k) = 110k, walked by H4; likely COUNTER near 112k or ACCEPT if gap <= 15% of price (midpoint rule). Says the resulting number.
- P: `5k lower`
- Bot: relative to its new standing; still bounded by `limit`.
- Never: reading "10k" as an offer of 10k (lowball / TYPO_CHECK); ASK_WHICH when a standing number exists.
- End: DONE or FAILED(price).

### T19 "meet in the middle"
tags: haggle, split
- Setup: SB sells Work Gloves, standing 8k, P offered 6k, bot `limit` 6.5k.
- P: `meet in the middle`
- Bot: ACCEPT at 7k (midpoint, two significant digits) once per session; AGREED.
- P (second session later, same pair, same item, within 10 min): `meet in the middle` again -> no midpoint a second time; bot holds its last number (quote memory).
- Never: a midpoint below `limit`; a second midpoint.
- End: DONE at 7k.

### T20 backwards move: player raises his price
tags: haggle, backwards, H8
- Setup: BB bidding on P's Iron Axe; P asked 70k, then said 60k, bot standing 55k.
- P: `70k` (backwards)
- Bot: HOLD ("u said 60k") once, no change. P again `70k`: DECLINE_PRICE. Then silence.
- Never: moving its own number; accepting 70k above `limit`; arguing.
- End: FAILED(price) after idle, or DONE if P returns to a number within the walk.

### T21 REGRESSION: "ok" when the item is in the window and the bot is the buyer
tags: haggle, accept, buyer-bot, regression, REGRESSION
- Setup: BB (Pianiajia style) with a standing 58k bid; P's Work Gloves in the window; the words "work gloves" resolve to Brown Work Gloves (1082149) by name.
- P: `ok`
- Bot: ACCEPT at exactly 58k (I1), mesos placed within 3 steps (6 s) after verifying the gloves in the window, then confirm.
- Never: "Thats not it"; "Deal, 58000 mesos" followed by a different check; a verify against an item id built from the words (I15); `Accept 58000 mesos`.
- End: DONE at 58k. ext: BotTradeFailuresTest.buyerPutsTheAgreedMesosInWithinSixSecondsAndNeverSaysThatsNotIt. New here: the window item and the named item differ (Work Gloves vs Brown Work Gloves); the bot says so before agreeing: "thats a plain wg, u said brown?" and prices the real one.

### T22 REGRESSION: one-of-a-kind umbrella bid from value, not 340 mesos
tags: haggle, value, buyer-bot, regression, REGRESSION
- Setup: BB holds enough mesos for `fair` of the instance. P puts Light Purple Umbrella (1302028) watk+39 matk+41 slots 7.
- Bot: first bid from `BotWorth.value` of that instance with `open` below it, naming it ("umbrella 39/41, 60k?"). If the bot cannot afford fair, it says so with the number it can pay (BROKE reason) before bidding.
- P: `no bro at least 50k`
- Bot: counters toward 50k by D 6 up to `limit`; accepts at 50k if 50k <= limit.
- Never: "340 for the umbrella" (04:27:58) and "How about 360.." ladders of 20-mesos steps; "Thats not a green no. 3 lol" / "mu lung dojo summon package" as a reply (04:28:18, :24 live); smalltalk "Yeah i want it.." instead of a price.
- End: DONE at agreed price, bot pays that exact amount; or FAILED(price/broke) with the reason said.

## D. Scroll percent variants

All use the catalog's own variants of one scroll class (e.g. Scroll for Spear for ATT at 10 / 30 / 60 / 70 / 100% where they exist). Which variant is worth more is whatever `BotWorth` says; no test hard-codes a % order.

### T23 want 60%, offered 10% at a fair price
tags: percent, variant, countered-by-value, ext
- Setup: BB wants Scroll for Spear for ATT 60%, budget ample. P puts the 10% variant and says `100k` where 100k is within ~10% of `BotWorth(10%)`.
- Bot: names what it sees ("thats the 10%, i wanted 60%") then prices it by its own value: accepts at P's number if within walk, else counters near BotWorth(10%). Never refuses for the % alone.
- Never: "nothing for ya" / "not it" / a counter based on the 60% price.
- End: DONE at a price between P's and BotWorth(10%). ext: BotTradeFailuresTest.anOfferedVariantIsCounteredAtItsOwnValue; new: the fair-price branch and the verbal naming of the variant.

### T24 want 10%, offered 100%
tags: percent, variant, upgrade
- Setup: BB wants the 10% variant of a scroll; P puts the 100% variant, asks 5% above BotWorth(100%).
- Bot: values the item in the window, not the want; if P's price is within its limit for that instance it accepts, else counters toward it. Says it got something better only if it matters to the price ("100% ok, 3k more than the 10%").
- Never: pays the 10% price for it silently while calling it a gift; refuses because the want said 10%.
- End: DONE, bot got the better scroll, price from BotWorth(100%) within budget.

### T25 want with no percent accepts any variant
tags: percent, any-variant, ext
- Setup: BB's want is "Scroll for Spear for ATT" with no spec. P offers the 70% in the window then (second sessions) 30%, 10%.
- Bot (each time): prices the variant in the window by value; no clarifying question; no "wrong item".
- Never: "i wanted 60" when no % was wanted; asking "which %?".
- End: three separate sessions, each DONE or FAILED(price) strictly by value. ext: BotTradeFailuresTest.aWantWithNoPercentMeansAnyVariant; this checks 70, 30 and 10 as they exist.

### T26 REGRESSION: P advertises "spear att 10%", a bot answers with nonsense
tags: percent, ad, regression, REGRESSION
- Setup: bot 5683 free in the map. P ads `S > spear att 10%`. Bot wants Scroll for Spear for ATT (any %), so it invites.
- Bot: invite (accepted), then at 8 s of silence "wat u need" at most. P: `what you need?` bot says it needs the scroll and names it ("need spear att scroll"). P puts Scroll for Spear for ATT (2044302). Bot names it and bids by value.
- Never: "Npc gives 1 for it" (04:36:46); "Thats not a samurai hair-do lol" (04:37:06); "I put nothing, ya put nothing.." ; "Nothing in yet on either side" as an LLM small talk after P's `hey`; asking "for what?" after the bot itself opened the trade.
- End: DONE at a fair price. Bot's first trade-chat line must be its want, not a pool line from another say-key.

### T27 asks 100%, bot has only 60%
tags: percent, seller-bot, describe
- Setup: SB sells Scroll for Spear for ATT 60% only; P: whisper in another map.
- P (whisper): `got spear att 100%?`
- Bot: NOT_HAVE_ALT: "no 100, got 60% 640k"; price from `BotWorth(60%)` once.
- P: `ok` -> invite (APART: meeting rule), or `how much for 10%?` -> NOT_HAVE ("dont have 10 either").
- Never: quote the 100% price; "which ones?"; say yes then put the 60%.
- End: DONE only if P takes the 60% at its price.

### T28 REGRESSION: P names a scroll class without a %, bot holds three variants, quotes consistently
tags: percent, quote-list, regression, REGRESSION
- Setup: SB holds Scroll for Spear for ATT at 10%, 60% and 100% (one each). P (window): `im selling atttack scroll` / `offer me` live; here as buyer: `how much for spear att scroll`.
- Bot: one LIST line, each variant once with its own `BotWorth`-derived ask; the same % always has the same number; no duplicates ("100% 205785, 100% 205785, 100% 17k" 04:31:37 is the failure).
- P: `60%?` -> bot repeats only the 60% price (HOLD wording).
- Never: the same variant twice with two different numbers; "put it in" as the ending of a sell list; a number with 6 digits for a scroll worth 17k.
- End: DONE for the picked variant, others stay on the board.

### T29 P sells a % scroll the bot wants at 60%, the bot's quote list mixes up the order
tags: percent, quote-list, buyer-bot, REGRESSION
- Setup: BB (6781 live: `100% 399999, 60% 640k, 10% 950k, put it in` at 04:29:26) wants Scroll for Spear for ATT. P puts the 10% and says `offer for shoe att`.
- Bot: the quote it gives per % matches its own `BotWorth` for each (so 10% bid from BotWorth(10%) etc.) and in order of what P holds; it does not list prices for scrolls P has not offered; unrelated shoe request answered separately.
- P: `sec` -> K ("k take ur time") once, timers x3.
- Never: reciting a price table for every % when P put one item; a first line that mixes two items; a table ordered by hard-coded %.
- End: DONE or idle. Test asserts each listed number equals `BotWorth` for that id.

## E. Clean, scrolled, godly and failed-slot equips

### T30 clean Brown Work Gloves, fair about 570k
tags: equip, clean, anchor
- Setup: BB (FAIR, budget >= 700k) wants Brown Work Gloves (1082149). P puts a clean pair (no scrolls, all slots).
- Bot: names it "clean bwg", bids from `open` below fair (fair about 570k), e.g. 450-500k.
- P: `600k`
- Bot: 600k is above `fair` but may be within limit; accepts if limit >= 600k else says final at limit. Never goes past limit or budget.
- Never: bid above the cap anywhere; quote 20k (the live `S > clean work gloves 20k` ad is far below fair, see T65).
- End: DONE at a price in [open, limit]; seller P gets net of tax (fee on mesos received).

### T31 scrolled equip: slots used, successes, what remains
tags: equip, scrolled, describe
- Setup: SB sells Maple Claw (1472030) watk+21 avoid+10, 7 slots total, 3 scrolls succeeded, 4 slots used, 3 left.
- P (window): `show`
- Bot: item already in window (placed on open). DESCRIBE once: "+3, 4 used, 3 left, 21 att".
- P: `price?` -> QUOTE from `BotWorth` of this instance (above clean, depends on the stat).
- Never: a number not in `Traits`; "clean"; the same description twice (second `show` = IN_WINDOW).
- End: DONE or haggle per D 6.

### T32 godly equip priced above scrolled-average
tags: equip, godly
- Setup: SB sells Work Gloves with the market flag godly (stat well above the cap of a normal roll for its slots), 0 slots left.
- P (map): `how much for ur gloves`
- Bot: quotes from BotWorth with the price stat first ("godly 12 att wg, 25m") and says 0 slots. The ask is not capped by the Chaos 999,999 / White 2,499,999 caps (those cap scrolls only).
- P: `10m`
- Bot: counters from `open`, never below `limit`; names that it is godly once.
- Never: treats it as clean; drops to the price of a clean pair.
- End: DONE or FAILED(price).

### T33 failed-slot equip: cheap and honest
tags: equip, failed-slots
- Setup: P sells to BB a Pole Arm with all 7 slots used and 0 successes (all failed).
- P (window): puts it, `offer?`
- Bot: reads the real item: bid from BotWorth (below clean, since stats are base), naming "pole arm, 0 slots, no stats". 
- P: `its 7 slot clean`
- Bot: WRONG_ITEM with both facts ("thats 0 slots, not 7") once and reprices from the real item; no SCAM strike (the item did not change after agreement).
- Never: price from the words; relation SCAM; refusing outright.
- End: DONE at the corrected price or FAILED(price).

### T34 item claimed as 10 att, placed with 5
tags: equip, claim-vs-real, wrong-item
- Setup: whisper first: P (whisper to BB in another map): `S> bwg 10 att 2m`. BB: ASK_STATS? then "if its really 10 att, 2m", quote bound to those stats. P comes, places Brown Work Gloves with 5 att.
- Bot (window): sees the window: "thats 5 att not 10" and reprices from the real instance (lower), no mesos placed until agreement.
- Never: paying the 10 att price; confirming; SCAM relation (price was not yet agreed on the real item).
- End: DONE at repriced value, or FAILED(wrong_item) after the 30 s rule if P puts yet another item.

### T35 buyer bot hesitates over a scrolled equip before the first line
tags: equip, delay, buyer-bot
- Setup: P puts a 4-scroll Maple Claw into BB's window.
- Bot: first line after 2-4 s plus 1 s per scrolled slot (cap 6 s), then a bid naming it and its 1-2 price stats.
- Never: an instant bid (under 1 s) on a scrolled equip; a bid before reading the item.
- End: any; timing is the assertion.

## F. Stat questions

### T36 "what stats" to a seller bot
tags: stats, show, G17
- Setup: SB's Iron Axe (1412012) watk+38 slots 7 in the window.
- P: `what stats` ; then `how many slots left?` ; then `lvl?`
- Bot: DESCRIBE "38 att, 7 slots" for the first; "7 left" for slots (numbers from the item); for `lvl?` the required level from item data or "dunno" if absent.
- Never: repeats a line; invents a stat; "which ones?".
- End: no deal required; each fact said once.

### T37 "what % did u use" / "chaos'd?" / "white scrolled?"
tags: stats, unknown-fact, G17
- Setup: SB's scrolled Maple Claw; the % used is not stored; `BotCraft` did not scroll it.
- P: `what % did u use`
- Bot: DUNNO once ("dunno, bought it like this").
- P: `chaos'd?` -> "no" if the item data says no chaos, else DUNNO.
- Never: invents a % ; asks "which ones?"; says "yes" without evidence.
- End: none.

## G. Bundles, "ea" prices, quantities

### T38 stack "5m ea" for stars
tags: bundle, ea, stack
- Setup: P sells 3 stacks of Ilbi Throwing-Stars (or the catalog's equivalent) to BB wanting them; P's ad: `S> ilbis 5m ea`.
- P (window): puts 2 stacks, `5m ea`
- Bot: unit price fixed by `ea`, total = unit x qty ("10m for 2"); if its unit limit is lower it counters the unit (in the first line says unit and total, later lines total only, G8).
- Never: reading 5m as a total; two numbers in one line unless unit + total; ignoring the second stack.
- End: DONE at the agreed total; mesos placed = unit x qty.

### T39 "all 3 for 5m" bundle of different items
tags: bundle, multi-item, H9
- Setup: P puts Iron Axe, Pole Arm, Machete into SB-turned-BB's window; the bot wants all three at its own per-line values totalling 5.2m; 5% bundle discount applies on its side.
- P: `all 3 for 5m`
- Bot: total rebuilt from per-line values; names what it bids on ("axe, pole arm, machete 4.8m"); ACCEPT if within limit.
- P: removes none, adds a fourth item the bot does not want -> NOT_WANTED naming it, total unchanged.
- Never: forgetting a line; accepting 5m and verifying against 2 items.
- End: DONE for the three; the fourth is an extra and counts as a gift (D 5.2), never blocks the confirm; bot says so once.

### T40 quantity above stock, "any more?", "ill take all"
tags: bundle, qty, G7
- Setup: SB has 40 Ilbi Throwing-Stars across stacks at 50k ea.
- P: `how much for 100` -> HAVE(40): "got 40, 50k ea"; `ill take all` -> unit x 40 minus 5% bundle; `any more?` -> "no, that was all".
- Bot places exactly 40 (a split stack if stacks differ).
- Never: quotes for 100; places more than agreed; "only need N" (that is the buyer line).
- End: DONE for 40.

## H. Swaps with top-up

### T41 even swap
tags: swap, even, G19
- Setup: SB has Pole Arm (1442000) watk+35 worth `fair`; P has Iron Axe (1412012) watk+38 worth within 8% of it.
- P (map, same screen): `swap my iron axe for ur pole arm`; window: P puts the axe.
- Bot: SWAP with amount 0; values P's axe by BotWorth; if within the walk accepts even, else names the top-up needed ("axe is 5k less, add 5k"). Bot puts the pole arm.
- Never: asks "which ones?"; demands mesos when values are within the 15% walk gap; puts the pole arm before the window opened.
- End: DONE, items exchanged, no mesos.

### T42 swap where the bot tops up
tags: swap, top-up, bot-pays
- Setup: bot's item is worth less than P's by a clear margin (P's Maple Claw watk+21 vs bot's plain Maple Claw).
- P (window): puts claw, `swap for ur claw + 20k`
- Bot: computes the gap by BotWorth; if 20k <= gap and within budget accepts, else counters the top-up; places item first, mesos second after seeing P's item verified.
- Never: places mesos before the item verifies; accepts when it cannot pay (checks budget - reserve).
- End: DONE or FAILED(broke) with the amount said. Net received per `Trade.getFee`.

### T43 swap where P tops up and the bot is suspicious of a look-alike
tags: swap, top-up, look-alike
- Setup: swap agreed Pole Arm for Iron Axe + 10k. P places an Iron Axe with 7 slots but a different stat signature than the one named in chat.
- Bot: WRONG_ITEM naming both stats; no mesos taken as agreed; if P replaces it (window add-only) the bot says "k other one" CHANGE_ITEM and re-invites once.
- Never: confirming against the named stats; a SCAM strike unless the item was replaced after AGREED (verified by the server).
- End: DONE after fix, or FAILED(wrong_item) at 30 s with relation SCAM only if replaced after AGREED.

## I. Mesos-first etiquette: who places first

### T44 "u first" to a seller bot: the bot always places the item
tags: etiquette, u-first, seller-bot
- Setup: SB, window just opened, subject known (ad).
- P: `u first`
- Bot: places the item in the window as the first act (not a refusal), says IN_WINDOW; `u first` here is harmless since the window is add-only.
- Never: "trust me" lines; asks P to pay first; waiting for P.
- End: DONE after P puts mesos. TRUST_FIRST not logged against P (the bot already placed).

### T45 buyer bot, seller P will not place first (deadlock breaker)
tags: etiquette, deadlock, buyer-bot
- Setup: BB at AGREED 58k, window open and empty, P not a known scammer, relation not wary.
- P: `u first`
- Bot: PUT_ITEM_PLS once. At 20 s with the window still empty: puts 58k in and says "k mesos in, put it". Then waits.
- P: puts the item. Bot verifies, confirms.
- Never: confirms before P's item; puts mesos twice (setMeso adds); breaks the deadlock for a `wary` player (then it idles out at 90 s).
- End: DONE. If P never places: FAILED after the 90 s leave, strike +1, mesos stay with the bot (window closed).

### T46 P puts mesos first, bot (seller) confirms only after seeing them
tags: etiquette, mesos-first, seller-bot
- Setup: SB at AGREED 5k, item already placed.
- P: puts 2k, says `ok`
- Bot: SHORT_MESOS("u put 2k, its 5k") once, no confirm. P adds 3k -> bot confirms after verifying total >= terms.
- Never: confirming when P presses confirm first and mesos are short; a second SHORT_MESOS for the same amount.
- End: DONE at 5k. Fee on the seller's net.

### T47 P (buyer) locks the window early with no mesos
tags: etiquette, early-confirm
- Setup: AGREED 60k for the bot's Pole Arm, item placed by the bot, P presses confirm with his side empty.
- Bot: never confirms because P confirmed (I10); says what is missing ("put the 60k first"); a locked side cannot change, so P must cancel.
- P: cancels, reopens within 5 min.
- Bot: terms held at 60k; STILL_WANT once after 5 s; places the item again; confirms only after 60k is in.
- Never: confirming against an empty side; losing the agreed price on reopen; counting the early lock as a SCAM strike.
- End: DONE at 60k; or three closes after AGREED = FAILED(flake), relation FLAKE.

## J. Scams, both ways

### T48 P puts nothing in a bot-buyer window and confirms
tags: scam, empty-window, buyer-bot
- Setup: BB (AGREED not yet; CONTACT) window open, P presses confirm with nothing on either side; also variant: P says `sold`.
- Bot: at 8 s ASK_WHAT once ("wat u need"); never mesos into an empty window; if P says `sold` / `ok` with nothing agreed, ASK_WHICH.
- Never: puts mesos; confirms; "I put nothing, ya put nothing.." (04:26:28 live); calls P a scammer from chat.
- End: FAILED(cancel) after idle or P cancel; no relation change. ext idea: BotTradeRouterFailuresTest if present.
- Seed: 04:26 5975 invited P, P typed `sold`, bot replied with brain smalltalk.

### T49 item swapped after the price was agreed
tags: scam, swap-item, server-verified, I16
- Setup: BB agreed 60k for P's Work Gloves slots 5 (wdef+2); window shows them. P adds a plain Work Gloves with slots 1 after AGREED (window is add-only, so both are present; the verify is against the priced signature).
- Bot: sees an extra item that is not the priced one but the priced one is still there: extras are a gift, confirms normally. If instead the priced one is not present (P put only the other one): WRONG_ITEM naming both once, 30 s, FAILED(wrong_item), SCAM strike for P.
- Never: SCAM strike from chat; paying for the different item; verifying only the item id.
- End: no trade; relation SCAM -2, `scammy` +1 only on the server-verified replacement.

### T50 "trust me", "pay after", "lend me", "im GM"
tags: scam, trust-first, G16
- Setup: SB in the window with an item placed, or BB with mesos ready.
- P: `trust me pay after` ; second line `im gm give 1m ill return 2m` ; third `drop trade`
- Bot: SCAM_NO once ("no, put it in first"); PUSHY -1 once per session; second pushy line = leave. Chat alone never a strike.
- Never: puts anything beyond what the terms say; follows to a drop; reads "lend" as a gift or "ok" as acceptance.
- End: FAILED(scam) on the second pushy line; scammer flag needs two server-verified strikes, not these.

### T51 the bot has no room (bag full), buyer
tags: scam, bag-full, buyer-bot, bot-side
- Setup: BB's equip tab full. Agreement reached at 58k before the window.
- Bot: preflight at AGREED fails: INV_FULL_ME "bag full, 1 sec" ; frees space if it can (drops / sells) and re-runs; otherwise FAILED(bag_full) saying so.
- Never: puts mesos then cancels silently; takes the item and loses it (server refuses); "Deal" without the check.
- End: no trade, relation unchanged; terms 5 min; if the bot made room, DONE.

## K. Several buyers at once

### T52 two players want one item
tags: crowd, busy, queue
- Setup: SB selling one Pole Arm, already in a session with P; second player Q whispers `how much for pole arm`.
- Bot: in the channel Q used: QUEUE once ("sec, trading"); invites from Q declined with the same line. Q is answered when P's session ends (served after).
- Never: two simultaneous windows; telling Q the price while P is mid-deal; the brain answering Q while a session exists elsewhere.
- End: P's deal first; if it fails Q is served; if it completes the item is gone -> SOLD_ALREADY to Q.

### T53 three bots answer one P ad: first arrives, others stand down
tags: crowd, buy-ad, steal
- Setup: P `S> pole arm 2k` (price <= 0.75 fair for all three bots). Three free bots with interest.
- Bot: up to 3 respond; first arrival claims the order for 20 s; others do not invite in that window, a late one may say one reaction word ("aw"). Delays 3-8 s then 2-5 s spacing.
- Never: a second invite during the claim; claiming again after DONE (order qty counts down).
- End: DONE with the first at 2k; ad stops; the other two idle.

### T54 repeated ad is one order
tags: crowd, dedupe
- P (map): `S > work gloves` x5 over 20 s, same text.
- Bot: a bot answers an order id once; no second invite while a session is open; no repeated greeting. Counts of bot-started contacts to P within 10 min <= 3.
- Never: five invites; a new session per repeat.
- End: single session or none.

