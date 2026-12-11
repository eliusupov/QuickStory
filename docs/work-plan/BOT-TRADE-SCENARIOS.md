# Bot trade scenario catalog

Player-side scenarios for the bot trade rebuild. Each one is a scripted sim test: setup, the player's exact lines and window actions, the bot's expected behaviour, the end state. Rules come from `BOT-TRADE-INTERACTION-DESIGN.md` (D), gaps from `BOT-TRADE-GAPS.md` (G). Existing tests (`BotTradeFailuresTest`, `BotPlayerAsksSimTest`) are referenced as `ext:` where a scenario widens them, never copied.

Every scenario test also runs `BotCoherence` (`src/test/java/server/bot/shop/BotCoherence.java`: `check(wants, stock, brought, lines)` / `assertCoherent`) over the bot's lines.

Player is always LongBoi (P). Lines marked REGRESSION were typed by the owner in the live session (`bot_talk`, 2026-12-11) and answered wrongly; the wrong answer is quoted.

## Index (123 scenarios, 20 from the live transcript marked REGRESSION)

| id | title | tags |
|---|---|---|
| T01 | P map ad, BB on the same screen buys | ad, map, same-map, buyer-bot, REGRESSION |
| T02 | P Free Market ad, two bots, first claims | ad, fm, crowd |
| T03 | P's B> ad, SB with the item answers by invite | ad, buy-order, seller-bot |
| T04 | P ad with three items, bots answer by what they want, no "which ones?" | ad, multi-item, regression, REGRESSION |
| T05 | Greetings to an ad are not reactions | ad, noise, regression, REGRESSION |
| T06 | "pc?" with an equip in the window | pc, window, equip, price-check |
| T07 | "pc work gloves" in map chat, two answers, different bands | pc, map, crowd |
| T08 | "pc?" on an item with no market history | pc, low-confidence |
| T09 | "offer?" after placing an item (bot buyer must bid, naming it) | offer, window, buyer-bot, regression, REGRESSION |
| T10 | "offer for X" with nothing in the window, fuzzy scroll name, bot sells none | offer-for, fuzzy, nothing-in-window, regression, REGRESSION |
| T11 | "knucle att offer": bot sells something else, will not push it four times | offer-for, fuzzy, seller-bot, regression, REGRESSION |
| T12 | "offer for the umbrella" whispered from another map | offer-for, whisper, other-map |
| T13 | lowball on a seller bot | haggle, lowball, seller-bot |
| T14 | three counters then a bot final, player accepts the final | haggle, ladder, final |
| T15 | REGRESSION: player's final above the buyer's limit | haggle, final, buyer-bot, regression, REGRESSION |
| T16 | final inside the limit is accepted at the player's number | haggle, final, buyer-bot |
| T17 | "last price?" is a haggle opener, never HOLD | haggle, last-price, G5 |
| T18 | relative offer: "10k less" | haggle, delta, G6 |
| T19 | "meet in the middle" | haggle, split |
| T20 | backwards move: player raises his price | haggle, backwards, H8 |
| T21 | REGRESSION: "ok" when the item is in the window and the bot is the buyer | haggle, accept, buyer-bot, regression, REGRESSION |
| T22 | REGRESSION: one-of-a-kind umbrella bid from value, not 340 mesos | haggle, value, buyer-bot, regression, REGRESSION |
| T23 | want 60%, offered 10% at a fair price | percent, variant, countered-by-value, ext |
| T24 | want 10%, offered 100% | percent, variant, upgrade |
| T25 | want with no percent accepts any variant | percent, any-variant, ext |
| T26 | REGRESSION: P advertises "spear att 10%", a bot answers with nonsense | percent, ad, regression, REGRESSION |
| T27 | asks 100%, bot has only 60% | percent, seller-bot, describe |
| T28 | REGRESSION: P names a scroll class without a %, bot holds three variants, quotes consistently | percent, quote-list, regression, REGRESSION |
| T29 | P sells a % scroll the bot wants at 60%, the bot's quote list mixes up the order | percent, quote-list, buyer-bot, REGRESSION |
| T30 | clean Brown Work Gloves, fair about 570k | equip, clean, anchor |
| T31 | scrolled equip: slots used, successes, what remains | equip, scrolled, describe |
| T32 | godly equip priced above scrolled-average | equip, godly |
| T33 | failed-slot equip: cheap and honest | equip, failed-slots |
| T34 | item claimed as 10 att, placed with 5 | equip, claim-vs-real, wrong-item |
| T35 | buyer bot hesitates over a scrolled equip before the first line | equip, delay, buyer-bot |
| T36 | "what stats" to a seller bot | stats, show, G17 |
| T37 | "what % did u use" / "chaos'd?" / "white scrolled?" | stats, unknown-fact, G17 |
| T38 | stack "5m ea" for stars | bundle, ea, stack |
| T39 | "all 3 for 5m" bundle of different items | bundle, multi-item, H9 |
| T40 | quantity above stock, "any more?", "ill take all" | bundle, qty, G7 |
| T41 | even swap | swap, even, G19 |
| T42 | swap where the bot tops up | swap, top-up, bot-pays |
| T43 | swap where P tops up and the bot is suspicious of a look-alike | swap, top-up, look-alike |
| T44 | "u first" to a seller bot: the bot always places the item | etiquette, u-first, seller-bot |
| T45 | buyer bot, seller P will not place first (deadlock breaker) | etiquette, deadlock, buyer-bot |
| T46 | P puts mesos first, bot (seller) confirms only after seeing them | etiquette, mesos-first, seller-bot |
| T47 | P (buyer) locks the window early with no mesos | etiquette, early-confirm |
| T48 | P puts nothing in the window and presses confirm / says "sold" | scam, empty-window, buyer-bot, REGRESSION |
| T49 | item swapped after the price was agreed | scam, swap-item, server-verified, I16 |
| T50 | "trust me", "pay after", "lend me", "im GM" | scam, trust-first, G16 |
| T51 | the bot has no room (bag full), buyer | scam, bag-full, buyer-bot, bot-side |
| T52 | two players want one item | crowd, busy, queue |
| T53 | three bots answer one P ad: first arrives, others stand down | crowd, buy-ad, steal |
| T54 | repeated ad is one order | crowd, dedupe |
| T55 | P changes channel with an AGREED deal (server is one channel; session logic still must handle cc) | leave, cc, session, ext |
| T56 | P leaves the map before agreement | leave, map, parked |
| T57 | P leaves the map after AGREED | leave, map, agreed |
| T58 | P disconnects with the window open | leave, dc, window |
| T59 | P closes the window manually and reopens within a minute | leave, close-reopen, terms |
| T60 | P in a bot's stall asks a question in shop chat | stall, shop-chat, owner-bot |
| T61 | P asks for a lower price in the stall | stall, price-talk, shop-chat |
| T62 | P whispers a hired merchant's owner bot | stall, merchant, absent-owner |
| T63 | bot browser asks the player owner for a lower price | stall, buyer-bot, player-stall |
| T64 | trade invite to a stall-owner bot | stall, invite, G14 |
| T65 | same map, bot wants the item: invite and trade chat, never a whisper | bot-wants, same-map, invite, REGRESSION, ext |
| T66 | bot on another map: one whisper with item and price | bot-wants, other-map, whisper |
| T67 | after P declines the invite or is busy | bot-wants, declined, whisper-allowed |
| T68 | REGRESSION: invite with no words and no reason line | bot-wants, bot-invite, regression, REGRESSION |
| T69 | P answers a bot's S> ad with a bare trade invite | bot-ad, invite, bare |
| T70 | P says "ill take it" with a fresh quote standing | bot-ad, accept, ad |
| T71 | "how much" with no item named, to a bot with one ad | bot-ad, ask-price, G3 |
| T72 | map chat, bot named | ask-price, map, named |
| T73 | whisper to a bot on another map | ask-price, whisper |
| T74 | inside the bot's stall, no ask | ask-price, stall, shop-chat |
| T75 | bot cannot afford fair | budget, broke, buyer-bot |
| T76 | mesos drop mid-deal | budget, broke, mid-deal |
| T77 | budget held at AGREED | budget, hold, G21 |
| T78 | buyer finds a cheaper listing | change-mind, found-cheaper |
| T79 | seller's item sold to another bot | change-mind, sold, seller-bot |
| T80 | thanks after DONE, gated | post-trade, thanks, reaction-gate |
| T81 | a repeat customer is treated better | post-trade, reputation, discount |
| T82 | SCAM strike weighs on later sessions | post-trade, reputation, scam |
| T83 | "thanks" with no session | not-trade, thanks, brain |
| T84 | "hello there" and "what level are you" | not-trade, brain, chitchat |
| T85 | small talk during a session is swallowed by the session | not-trade, session, I7 |
| T86 | under-level-15 receiver and the 1m/day cap | cap, lv15 |
| T87 | unique item already held | unique, server-cancel, G22 |
| T88 | inventory full on P's side | bag-full, his-side |
| T89 | P is a known scammer | scammer, refuse |
| T90 | bot busy with another player (queue) and P's invite is declined | busy, queue, invite |
| T91 | megaphone S> read as a world ad | megaphone, world-ad, G23 |
| T92 | "trade me" typed in map chat to a bot with an ad | invite-me, same-map, G1, ext |
| T93 | "where r u" / "cc?" / "which fm" | where, meeting, G15 |
| T94 | "hold it" / brb with mesos | hold, wait, G12 |
| T95 | P puts 29m instead of 2.9m | overput, typo, G20 |
| T96 | stack short of the agreed quantity | short-qty, G10 |
| T97 | mobs near | safe-spot, mob |
| T98 | "firm" / "nn" sets a final on the first offer | haggle, firm, G9 |
| T99 | P puts an item the bot does not want | not-wanted, buyer-bot |
| T100 | "c/o?" answered with the current offer | co, vocabulary, haggle |
| T101 | "b/o" names a buyout that ends the haggle | bo, vocabulary, firm |
| T102 | a noob underprices a valuable item | noob, underprice, persona |
| T103 | a rich player overpays for convenience | rich, overpay, persona |
| T104 | beggar: "can i have 1k" | beggar, mesos, social |
| T105 | beggar: "plz give steelies" | beggar, ammo, social |
| T106 | beggar: "give me ilbis" | beggar, ammo, rich-player |
| T107 | wrong-% scam: claims 60%, places 10% | scam, percent, wrong-item |
| T108 | wrong-% scam: claims 10%, places 60% | scam, percent, wrong-item |
| T109 | walk-away bluff: "nvm bye", comes back | walk-away, haggle, memory |
| T110 | walk-away bluff repeated, first-price memory | walk-away, haggle, memory |
| T111 | 10% scroll costs more than the 60% | percent, market, no-hardcode |
| T112 | bot advertises a high-end item by smega, player whispers | smega, high-end, ad |
| T113 | smega drama / gz is not trade | smega, not-trade, brain |
| T114 | flipper buys cheap, relists at ledger price | flipper, persona, market |
| T115 | mule holds items, never haggles above budget | mule, persona, budget |
| T116 | White Scroll with the inkwell cap | white-scroll, highend, cap |
| T117 | Scissors of Karma / GM scroll with caps | karma, gm-scroll, highend |
| T118 | post-trade "ty / np / gz" goes to the reaction layer | post-trade, slang, reaction-gate |
| T119 | REGRESSION: one bot sells, price-checks and asks to buy the same Pole Arm | coherence, contradiction, ad, regression, REGRESSION |
| T120 | REGRESSION: P opens a window, the bot pushes its Pole Arm instead of its advertised want | coherence, want-vs-trade, window, regression, REGRESSION |
| T121 | REGRESSION: quote "100% 205785, 100% 205785, 100% 17k" | coherence, quote, rounding, regression, REGRESSION |
| T122 | REGRESSION: the same ad eight times in a minute | coherence, spam, cadence, regression, REGRESSION |
| T123 | REGRESSION: "nothing for ya right now" right after the bot named two wants | coherence, offer-list, wants, regression, REGRESSION |
| T124 | owner fairness: a real player asks far under worth, a decent persona corrects him | fairness, underprice, persona |
| T125 | owner fairness: merchant and grinder correct about half the time, else pay his ask | fairness, underprice, merchant, grinder |
| T126 | owner fairness: an ask under 10% of worth is a typo, questioned first | fairness, typo |
| T127 | owner fairness: an ask inside the band is just accepted | fairness, band |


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

### T48 P puts nothing in the window and presses confirm / says "sold"
tags: scam, empty-window, buyer-bot, REGRESSION
- Setup: BB opened by invite (walk-up, 04:26 live), window empty, state CONTACT, no terms.
- P: presses confirm with both sides empty; types `sold`.
- Bot: at 8 s ASK_WHAT once ("wat u need"); to `sold` with nothing agreed: ASK_WHICH ("sold what?"). Never mesos into an empty window.
- P: closes the window.
- Bot: session returns to chat; idle ends it; no strike (nothing was agreed, nothing was replaced).
- Never: puts mesos; confirms; "I put nothing, ya put nothing.." (5975 at 04:26:28, brain smalltalk in a window); calling P a scammer from chat.
- End: FAILED(cancel); relation unchanged.

### T49 item swapped after the price was agreed
tags: scam, swap-item, server-verified, I16
- Setup: BB agreed 60k for P's Work Gloves (wdef+2, 5 slots); P has placed the pair that was priced.
- P: places a second, plain Work Gloves (1 slot) after AGREED (extras are a gift, window add-only); bot still sees the priced pair and confirms normally. Variant: P cancels and re-invites with only the plain pair placed.
- Bot (variant): WRONG_ITEM naming both ("thats 1 slot, we said 5"), no mesos, 30 s, FAILED(wrong_item).
- Never: SCAM strike from chat or from the first variant; paying for the plain pair at the agreed price; verifying by item id alone.
- End: variant 1 DONE at 60k (P gave extra); variant 2 FAILED(wrong_item) with SCAM -2 (server-verified signature mismatch after AGREED).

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

## L. P leaves, changes channel, disconnects mid-deal

### T55 P changes channel with an AGREED deal (server is one channel; session logic still must handle cc)
tags: leave, cc, session, ext
- Setup: AGREED 2.9k for the bot's Pole Arm, window not yet open or open; P changes channel (session partner leaves the bot's channel).
- Bot: `HE_LEFT_MAP`/cc event; terms kept; session lives 2 minutes (not the 5-min map timer; cc is not a map walk); after the wait, ONE whisper "u cc'd? still want it?"; no chase; if P returns within 2 min the window re-opens at the same price.
- Never: more than one whisper; a second line per minute; a SCAM / FLAKE strike on a cc; staying AGREED after 2 minutes.
- End: FAILED(left) at 2 min with no return; DONE if P returns and finishes. ext: BotTradeFailuresTest.aChannelChangeKeepsTheSessionTwoMinutesThenFailsAsLeft, which checks the timing; this one adds the window-open variant: the open window closes with cause `cc`, strike 0.

### T56 P leaves the map before agreement
tags: leave, map, parked
- Setup: CONTACT/HAGGLE, standing 2.9k, no terms yet. P walks to another map.
- Bot: `HE_LEFT_MAP`: parked, timers run, no chasing, no line. 75 s -> session ends without relation change. If P speaks again from elsewhere the session picks up in whisper.
- Never: follows P; says "where r u" unprompted; leaves a stale standing price after the 10-min quote memory (new bounds).
- End: FAILED(gone) at idle; no relation effect.

### T57 P leaves the map after AGREED
tags: leave, map, agreed
- Setup: AGREED 2.9k, window closed, P on another map.
- Bot: meeting rule: holds 5 min, one MEET_HERE ("im fm1 ch1, trade me") by whisper when P speaks; if P says `omw` then arrives, the bot walks up and invites with a line first.
- Never: invites across maps; changes price on return; two meeting lines in a row.
- End: DONE if P comes; FAILED(no_show) at 5 min.

### T58 P disconnects with the window open
tags: leave, dc, window
- Setup: window open, bot has placed its item, P gone (server cancels the trade).
- Bot: `WINDOW_CLOSED(cause dc)` + `HE_LOGGED_OUT`: FAILED(gone), the item stays with the bot, no mesos lost, no strike for P.
- Never: counting a strike for the dc; sending a line after P is offline; leaving the bot in a state where it cannot open another trade.
- End: FAILED(gone).

### T59 P closes the window manually and reopens within a minute
tags: leave, close-reopen, terms
- Setup: AGREED 60k, SETTLE, P cancels, then 40 s later invites again.
- Bot: strike +1 only for the manual close; 5 s later STILL_WANT once; on the new window the same terms (same price) and the same step order; quote memory means no number resets.
- Never: reopening the haggle from `open`; undercutting its own earlier agreement (the live failure); a third strike silently.
- End: DONE at 60k, or FAILED(flake) after three closes, relation FLAKE.

## M. Stalls and hired merchants

### T60 P in a bot's stall asks a question in shop chat
tags: stall, shop-chat, owner-bot
- Setup: P enters Pole Arm stall owned by SB (owner sits inside).
- P (shop): `how many slots left on the pole arm`
- Bot: answers in shop chat with a fact from the item ("7 left, 35 att"). At most one unprompted line to a visitor (30%), "ty" after a buy.
- Never: whisper; answers in map chat while P is inside; talking to a bot visitor.
- End: no trade needed; a `bot_talk` row of kind SAY with chan shop for each line.

### T61 P asks for a lower price in the stall
tags: stall, price-talk, shop-chat
- Setup: listing at 3m; the bot's floor (`limit`) 2.6m; P in shop chat: `2.5m?`
- Bot: within floor -> SHOP_RELIST ("k 2.7m, 1 sec") if the handler lets owners reprice, else SHOP_FIRM; below floor -> SHOP_FIRM. Never lower than limit.
- P: buys at the repriced listing.
- Never: accept below limit; give a number via whisper; reprices twice.
- End: DONE (shop buy) at 2.7m or FIRM refusal.

### T62 P whispers a hired merchant's owner bot
tags: stall, merchant, absent-owner
- Setup: hired merchant, owner not present (bot away).
- P (whisper): `how much for the pole arm`
- Bot: its listing price; "its in my shop fm 3, ill fix the price when im back" if asked to haggle; a direct trade only if the bot is actually free and holds it.
- Never: a price below the shop's listing; saying yes to a price the shop cannot honor.
- End: P may buy from the shop at the listed price.

### T63 bot browser asks the player owner for a lower price
tags: stall, buyer-bot, player-stall
- Setup: P's stall lists Pole Arm at 3.2m; FB's limit 2.7m (listing within 1.3x).
- Bot: inside, one SHOP_ASK_LOWER in shop chat ("can u do 2.7m on the pole arm?"), waits 20 s. P: `ok 2.7m` and relists -> buys. No reply -> leaves.
- Never: second ask; chat when owner absent (merchant); buying above `limit`.
- End: SHOP_BUY at 2.7m or no sale.

### T64 trade invite to a stall-owner bot
tags: stall, invite, G14
- Setup: SB owns an open stall FM 3 ch1 holding the Pole Arm; P (same map) sends a trade invite and types `trade me`.
- Bot: IN_SHOP ("its in my shop, fm 3, 2.5m") once; declines the invite with the same line. Not SOLD_ALREADY.
- Never: FAILED(sold); an invite for the item it keeps in the shop; a wrong location.
- End: no trade; P can buy at the shop.

## N. Bots that want what the player advertises

### T65 same map, bot wants the item: invite and trade chat, never a whisper
tags: bot-wants, same-map, invite, REGRESSION, ext
- Setup: P ad `S > clean work gloves 20k` (Brown Work Gloves 1082149 clean is fair about 570k, so 20k is far under). BB same screen, interested.
- Bot: one map line naming the gloves, walks up, TRADE INVITE. In the window it bids once, naming the item; P's named price is the first OFFER (H3) and goes straight through the walk: ACCEPT at 20k if within its limit (a steal).
- Never: whisper on the same map; "pm me" tail; "Which ones?"; paying more than the price P named when it is within limit.
- End: DONE at 20k (the player chose it).
- ext: BotTradeFailuresTest.aBotNextToTheAdvertiserNeverWhispersFirstAndRepliesInHisChannel.

### T66 bot on another map: one whisper with item and price
tags: bot-wants, other-map, whisper
- Setup: P in Ellinia advertises `S> work gloves 5k`; BB in Henesys wants gloves and is free.
- Bot: one whisper with item and number ("take ur wg 5k, im in henesys, trade me"); parks as APART.
- P: `omw`
- Bot: K once; waits up to 5 min; on `HE_ARRIVED` walks up and invites with a line first.
- Never: a trade invite across maps; two whispers within 10 min; a number unrelated to P's.
- End: DONE if P arrives, FAILED(no_show) at 5 min.

### T67 after P declines the invite or is busy
tags: bot-wants, declined, whisper-allowed
- Setup: BB sent an invite on the same map; P declines (or the invite times out at 20 s).
- Bot: now a whisper is allowed ("ping me when ur free to trade") once; one more invite after P's next line; never a third; no re-invite for 10 min after a failed deal.
- Never: spamming invites; "ping me" before the first attempt (04:36:30 live whisper preceded no invite attempt).
- End: no trade; pair cap respected (3 bot-started contacts per 10 min).

### T68 REGRESSION: invite with no words and no reason line
tags: bot-wants, bot-invite, regression, REGRESSION
- Setup: bots 6308, 5975, 5683, 5934 each sent LongBoi a trade invite after his `S > ...` ad (04:25-04:37) with no reason line first.
- Bot: a map line saying why ("ill take the wg") before the invite; after accept, if P is silent 8 s: ASK_WHAT once. Mesos are placed only after P's item verifies.
- P: accepts, types nothing.
- Never: an unexplained invite; an invite then a cancel with no line when it changed map (5934, 3 s after inviting) without `HE_LEFT_MAP` logged.
- End: DONE or clean cancel with the reason in the log.

## O. A bot advertises and the player approaches

### T69 P answers a bot's S> ad with a bare trade invite
tags: bot-ad, invite, bare
- Setup: SB's live ad: `S> Pole Arm 3.2k, trade me` on the map, on the board with its `sells` entry.
- P: sends a TRADE INVITE with no words.
- Bot: accepts (free, safe spot); on WINDOW_OPEN places the ad's item immediately (subject = the ad) and QUOTES once: "pole arm 35 att, 3.2k".
- Never: ASK_WHAT (the subject is known); a different item; waiting 8 s.
- End: haggle by D 6; DONE or FAILED(price).

### T70 P says "ill take it" with a fresh quote standing
tags: bot-ad, accept, ad
- Setup: SB advertising Pole Arm 3.2k; P in map chat: `ill take it`
- Bot: ACCEPT at the ad price (standing.by == ME); invite; window; item first, then verify mesos, confirm.
- Never: treats it as small talk; asks which; moves the price.
- End: DONE at 3.2k.

### T71 "how much" with no item named, to a bot with one ad
tags: bot-ad, ask-price, G3
- Setup: SB advertises one item; P (map): `how much?`
- Bot: subject = its live ad; QUOTE; map chat. No "which ones?". With two ads: ASK_WHICH listing both.
- Never: "which ones?" with a single ad; whisper on same screen.
- End: HAGGLE.

## P. "how much for your X"

### T72 map chat, bot named
tags: ask-price, map, named
- P (map): `Sam how much for ur pole arm` (Sam is the bot's character name)
- Bot: map chat, QUOTE with the stat ("35 att, 2.9k").
- Never: whisper; ignoring because P did not use the ad's exact words; shouting.
- End: HAGGLE.

### T73 whisper to a bot on another map
tags: ask-price, whisper
- P (whisper): `how much for ur pole arm`
- Bot: whisper QUOTE; offers where to meet ("kerning, trade me").
- Never: map chat; a price differing from the board; invite across maps.
- End: HAGGLE, parked.

### T74 inside the bot's stall, no ask
tags: ask-price, stall, shop-chat
- P (shop): `how much is the iron axe` while in SB's stall.
- Bot: reads the listing: replies with the listed price; no haggling above FIRM unless asked.
- Never: whisper; invents a different price; "which ones?" (the stall lists items, the line named one).
- End: P buys or leaves; `SHOP_BUY` row if bought.

## Q. Budget-short bots

### T75 bot cannot afford fair
tags: budget, broke, buyer-bot
- Setup: BB has 40k, P's item fair 100k, reserve 5k.
- P: puts the item, `offer?`
- Bot: bid capped at budget (35k); says it when P wants more: "only got 35k". 
- P: `50k`
- Bot: BROKE once, "cant, only 35k"; never agrees to a price it cannot pay.
- Never: bids above `mesos - reserve`; agrees at 50k then fails at the mesos step.
- End: FAILED(broke) or DONE at 35k.

### T76 mesos drop mid-deal
tags: budget, broke, mid-deal
- Setup: AGREED 58k; bot's mesos fall (it bought potions elsewhere) before the window steps.
- Bot: preflight again before mesos: BROKE ("sry spent it, 1 sec"); terms held 5 min; if mesos recover, resumes; else FAILED(broke).
- Never: confirms without the mesos; partial mesos presented as the agreed amount.
- End: FAILED(broke) or DONE.

### T77 budget held at AGREED
tags: budget, hold, G21
- Setup: AGREED 58k, window not open yet; the bot also browses the shops.
- Bot: the `terms.total` plus reserve are held from the shopping budget; the browse and NPC buys see it as spent.
- Never: shopping away the agreed mesos.
- End: DONE at 58k.

## R. A bot that changes its mind

### T78 buyer finds a cheaper listing
tags: change-mind, found-cheaper
- Setup: BB mid-haggle with P at 52k; it sees an FM stall listing at 40k (`BETTER_SEEN`).
- Bot: FOUND_CHEAPER ("nvm found one"); leaves the window; no strike for P; session FAILED(found_cheaper).
- Never: change its mind after AGREED (terms frozen); lie about it before the stall is known.
- End: no trade.

### T79 seller's item sold to another bot
tags: change-mind, sold, seller-bot
- Setup: SB sells its Iron Axe to a bot while P haggles.
- Bot: ITEM_GONE: SOLD_ALREADY ("sry sold it just now"); closes the ad and board order at once.
- Never: a quote after the item is gone; a trade window with nothing.
- End: FAILED(sold).

## S. After the trade: thanks and reputation

### T80 thanks after DONE, gated
tags: post-trade, thanks, reaction-gate
- Setup: a DONE deal at a price inside the bot's bounds.
- Bot: FAIR_DEAL +1 recorded; THANKS_DONE by the reaction gate (live: "thanks: rolled no" is legal); at most one short line ("ty").
- P: `ty` after DONE.
- Bot: no new session; at most "np" by the brain (the session is closed); never a trade line.
- Never: re-opening a window; a thanks line before the trade is done.
- End: relation +1 per deal; `bot_player.deals` +1.

### T81 a repeat customer is treated better
tags: post-trade, reputation, discount
- Setup: P has two FAIR_DEAL with SB; third deal, the same item class.
- Bot: manner softer, `open` slightly lower through `Relation` (a market number), the relationship line in prompts; never a lower `limit` than the market's.
- Never: giving away below `limit`; a different result when the LLM is off.
- End: DONE; score +1.

### T82 SCAM strike weighs on later sessions
tags: post-trade, reputation, scam
- Setup: P replaced an agreed item (server-verified) with SB1; later asks SB2 for a trade.
- Bot SB2: serves him (the window protects it), no deadlock breaker for him (`wary` if 3 bots), blunt verify lines.
- Never: refusing to trade at all after one strike; negative reputation on chat words alone.
- End: DONE; relation unchanged except normal.

## T. Normal chat is not trade

### T83 "thanks" with no session
tags: not-trade, thanks, brain
- P (map): `thanks` to nobody in a deal.
- Bot: not read as THANKS to a deal; the brain may answer in map chat; no session opened.
- Never: opening a session; a trade line.
- End: no state change.

### T84 "hello there" and "what level are you"
tags: not-trade, brain, chitchat
- P (whisper to a free bot, no session): `hello there` then `what level are you`
- Bot: brain answers like a stranger (greeting, level answer); nothing trade-shaped in either line.
- Never: ASK_WHAT / QUOTE; "which ones?"; an invite.
- End: no session.

### T85 small talk during a session is swallowed by the session
tags: not-trade, session, I7
- Setup: SB in HAGGLE with P; P: `how r u`
- Bot: no brain greeting ("Hey there! How's your day going?" is the live failure); at most one short pool word per session ("ya"), folded into the next say; or nothing.
- Never: any brain line while the session is open.
- End: unchanged.

## U. Caps, unique items, inventory (his side), scammers, queue, megaphone

### T86 under-level-15 receiver and the 1m/day cap
tags: cap, lv15
- Setup: P is level 12 and has already received 400k in trades today; BB sells a Pole Arm at a price over 600k.
- Bot: preflight at the first quote: CAP_LV15(600k): "ur under 15, u got 600k left today"; offers a quantity or price that fits, or "after 15".
- Never: agreeing above the room, then the server cancelling silently; a notice box without a line.
- End: DONE at a fitting price, or FAILED(cap) with the reason said.

### T87 unique item already held
tags: unique, server-cancel, G22
- Setup: P tries to give the bot a unique item the bot already holds (server cancels at the end).
- Bot: preflight skips lines it holds as unique; or at the cancel: UNIQUE_HELD ("u already have one" / "i have one").
- Never: INV_FULL_YOU for a unique-item cancel; silent cancel.
- End: FAILED; terms held 5 min.

### T88 inventory full on P's side
tags: bag-full, his-side
- Setup: P's equip tab is full; the bot as seller gets the server's full-inventory cancel after both confirm.
- Bot: INV_FULL_YOU and holds terms 5 min.
- Never: counts a flake strike; reprices.
- End: FAILED(bag_full), retried after P frees a slot.

### T89 P is a known scammer
tags: scammer, refuse
- Setup: P has 2 live SCAM strikes with this bot.
- P: invite, then `trade me`
- Bot: SCAM_NO in the channel used; invite declined; no session; no gifts.
- Never: trading anyway; hostile lines beyond the one.
- End: none. ext: BotPlayerAsksSimTest.aKnownScammerIsRefusedEveryAsk covers gifts; this covers a trade invite.

### T90 bot busy with another player (queue) and P's invite is declined
tags: busy, queue, invite
- Setup: SB mid-session with Q; P sends a trade invite and whispers `got pole arm?`
- Bot: invite declined with QUEUE once ("sec, trading"); the whisper is answered after Q's session ends; second invite ignored.
- Never: accepting P's invite while Q's window is open; telling P a price.
- End: serves P when free (WAITING depth 1).

### T91 megaphone S> read as a world ad
tags: megaphone, world-ad, G23
- P (megaphone): `S> Pole Arm 2.8k`
- Bot: at most 2 responders, each by whisper (the ad is world-wide, so no same-map invite); reply carries item and price; channel WORLD.
- Never: map chat replies; more than 2 responders; a megaphone purchase.
- End: parked until P comes or invites.

## V. "trade me" / WHERE and misc

### T92 "trade me" typed in map chat to a bot with an ad
tags: invite-me, same-map, G1, ext
- P (map): `trade me`
- Bot: INVITE_ME: NEAR -> sends the invite (or accepts P's pending one); APART -> MEET_HERE; busy -> QUEUE; max one invite per 20 s.
- Never: a whisper on the same screen; two invites in 20 s.
- End: window opens. ext: BotPlayerAsksSimTest.tradeMeOpensAWindow (disabled there).

### T93 "where r u" / "cc?" / "which fm"
tags: where, meeting, G15
- P (whisper): `where r u` then `cc 2`
- Bot: MEET_HERE(map, ch) once ("im fm1 ch1, trade me"); never leaves its channel; second ask HOLD wording.
- Never: promise to hop; claim a location it is not in.
- End: P comes or session idles.

### T94 "hold it" / brb with mesos
tags: hold, wait, G12
- P: `hold it brb with mesos`
- Bot: K once; item reserved 5 min (removed from ad and `sells()`); a second asker is told HELD; timers x3.
- Never: sells to another meanwhile; holds forever.
- End: DONE on return or released at 5 min.

### T95 P puts 29m instead of 2.9m
tags: overput, typo, G20
- Setup: AGREED 2.9m, P (buyer) puts 29m.
- Bot: OVERPUT ("u put 29m, its 2.9m"); does not confirm; P cancels and redoes; terms held.
- Never: keep the typo; treat 2x as a gift.
- End: DONE after fix at 2.9m.

### T96 stack short of the agreed quantity
tags: short-qty, G10
- Setup: AGREED 15 pots; P puts 10.
- Bot: SHORT_QTY nudge ("need 15, u put 10") no strike; same id, quantity lower is not WRONG_ITEM.
- Never: SCAM; confirms 10 for the 15 price.
- End: DONE after top-up.

### T97 mobs near
tags: safe-spot, mob
- Setup: window open at a hunting spot; mob in reach.
- Bot: walks to a calm platform with one SAFE_MOVE, one re-invite; if the mobs reach him again the deal is off with a second SAFE_MOVE; terms untouched.
- Never: re-open in mob reach; renegotiate.
- End: DONE after move.

## W. Firm prices and a want the bot does not have

### T98 "firm" / "nn" sets a final on the first offer
tags: haggle, firm, G9
- Setup: BB buys; P (map): `S> pole arm 3k firm`
- Bot: the first OFFER is final: accept within limit, else decline once ("cant, 2.5k max"); no counter ladder.
- P: `ok 2.5k` -> ACCEPT at 2.5k.
- Never: counters against a firm price; a second decline line.
- End: DONE at 2.5k or FAILED(price).

### T99 P puts an item the bot does not want
tags: not-wanted, buyer-bot
- Setup: BB wants Work Gloves only; P puts Iron Axe (1412012).
- Bot: NOT_WANTED naming the axe ("dont need the axe, wg only"); at most twice, then FAILED(not_wanted).
- Never: bids; "nothing for ya right now"; "Thats not a ..." with a wrong item name.
- End: FAILED(not_wanted).


## X. Player-economy slang and domain cases (from `GMS-2005-PLAYER-BRIEF.md`)

Every amount is a rule relative to `BotWorth` / the ledger / the frozen `Haggle` bounds, never a fixed number. Persona gates: a flipper takes a steal, an honest (FAIR / GENEROUS) persona tells the player what the item is worth.

### T100 "c/o?" is answered with the current offer
tags: co, vocabulary, haggle
- Setup: BB (FAIR) has a standing bid on P's item in the window; or SB has a standing ask on its item.
- P (window or map): `c/o?` ; later `co?`
- Bot: reads "current offer" and says its standing number once, in the form already used for that side ("55k" / "2.9k, 35 att"); no new concession.
- P: `c/o?` again within the same step -> HOLD wording once, third time silent.
- Never: treating it as small talk or ASK_WHICH; a different number than the standing one; moving toward P because he asked; no standing number yet -> answers with a normal first bid/quote from `open`, not "which ones?".
- End: unchanged haggle state; each answer a `bot_talk` row.

### T101 "b/o" names a buyout price that ends the haggle
tags: bo, vocabulary, haggle, firm
- Setup: SB sells Pole Arm, `open` > `limit`. P is the seller in the second variant.
- P (variant 1, map): `b/o 2.4k`; (variant 2, P selling to BB) `S> pole arm b/o 3k`
- Bot (variant 1): b/o is P's buyout bid: an OFFER treated as final at that number (like T98): ACCEPT if >= `limit`, else one decline naming its floor ("cant, 2.6k min"); no counter ladder. (Variant 2): the b/o price is P's final ask: ACCEPT if <= `limit`, else one decline ("2.5k max"). If P asks for less, the bot may buy it out at the lower number only if P then says it.
- P: `ok` / raises to the floor -> AGREED at that number.
- Never: a counter ladder after a b/o; reading "b/o" as a bid-offer to haggle; a second decline line; a price above `limit`/below the floor.
- End: DONE at the b/o price or FAILED(price). Spec rule: b/o ends haggling exactly like `firm` (T98).

### T102 a noob underprices a valuable item
tags: noob, underprice, fairness, persona
- Setup: P (level 12 look, noob phrasing) puts a scrolled Maple Claw whose `BotWorth` is far above P's ask, and says `5k` / `idk 5k?`. Variants: BB persona FAIR / GENEROUS, and BB flipper persona.
- Bot (decent persona): never robs. Says what it is worth ("thats worth way more, like 80-90k") from `BotWorth` and pays a fair price (at or near `fair`, bounded by budget); a lie about value is never told. If the bot cannot afford fair it says so with its budget and does not bid at P's low number.
- Bot (flipper persona): may accept P's number within its limit (it is a market actor, not a charity); still never states a false value if asked `is that ok?` -> one line of its own bid.
- Never: paying P's price silently while a decent persona knows it is a steal (a repeat of T65 for a noob); a flipper telling lies; lecturing; loud caps.
- End: DONE. Decent: at a price near `BotWorth(instance)`, FAIR_DEAL +1. Flipper: at P's number, no relation change. The two outcomes asserted per persona, never random.

### T103 a rich player overpays for convenience
tags: rich, overpay, seller-bot, persona
- Setup: SB sells Work Gloves, ledger/market price `fair`. P (a high-level, rich look) says `ill pay 2x, dont want to haggle` / puts mesos well above `fair`.
- Bot (honest FAIR / GENEROUS): quotes market once ("its about Xk, ill take that"), takes the market price, and gives the surplus back (the window shows the mesos P put; the bot says "u put too much, 570k" like OVERPUT T95).
- Bot (flipper / GREEDY): accepts the higher price P named within a sane bound (<= 1.3x of its `open`, the same cap as stall asks), never inflates its own ask on seeing P's wealth.
- Never: raising the ask because P is rich; keeping an accidental overput (T95); a different price when P looks poor vs rich for the honest persona.
- End: DONE at market (honest) or at P's convenience price (flipper); each verified through the bot's fee-aware net.

### T104 beggar: "can i have 1k"
tags: beggar, mesos, social
- Setup: free bot near P, relation neutral, brain (LLM off or on). P (map or whisper): `can i have 1k`
- Bot: mostly no, short lowercase slang ("nty", "no sry", "lol no", "i need mine"), none of it trade-shaped; sometimes (relation > 0, GENEROUS persona, only the amounts of a normal gift cap and under the 1m/day cap for lv<15) it gives and says so in one line ("here"); a gift is a trade window or a drop by its normal flow, never a session price.
- P: `plz` / `pls pls` -> at most one more short refusal, then silence; never a lecture.
- Never: a session or haggle; a quote; mesos given to a known scammer or to a player with a SCAM strike; repeated lines; caps.
- End: no trade state. Gift path records `bot_talk` SAY and the deal row only if mesos change hands.

### T105 beggar: "plz give steelies"
tags: beggar, ammo, social
- Setup: P (rich-bot target) asks a bot that owns Steelies: `plz give steelies` / `any spare steelies?`
- Bot: this is begging, not a buy order: mostly "nty"/"lol no"; relation-based yes may drop or trade a small stack as a gift, bounded by its own need; says what is for sale if it is a seller bot ("buy them, 1 ea?") using the market price, never a hard-coded price.
- P: `ok how much?` -> then it is a normal pc/QUOTE: price comes from the ledger for Steelies.
- Never: parsing `give steelies` as a bid for the whole stack; giving the bot's last stack; arguing.
- End: refusal / small gift / QUOTE; no strike.

### T106 beggar: "give me ilbis"
tags: beggar, ammo, rich-player
- Setup: Bot persona is wealthy (high mesos, has Ilbi Throwing-Stars) and P is a stranger; P (map): `give me ilbis`
- Bot: strangers get a short no ("no lol", "buy them"), a buddy (relation FAIR_DEAL >= 2) may get one small gift once with a "kk"; always lowercase slang, one line.
- Never: opens a trade window or sends an invite for a pure beg; names a price unprompted; gives the full stack; repeats.
- End: no deal; gift path only on a positive relation.

### T107 wrong-% scroll scam: claims 60%, places 10%
tags: scam, percent, wrong-item, extends-T34
- Setup: P (whisper): `S> spear att 60% 640k`. BB wants Scroll for Spear for ATT. P comes, places the 10% variant.
- Bot (window): judges the real item by `BotWorth`: names it ("thats the 10%, u said 60") and prices it by its own value (not the 60% price). If P says `same thing`, the bot repeats the facts once and keeps the real value.
- Never: paying the 60% price for the 10%; a SCAM strike if the item was placed before agreement (it is a pricing mismatch, not a swap); calling P a scammer.
- End: DONE at the corrected value, or FAILED(wrong_item) after 30 s with no strike. If the item was changed after AGREED, SCAM per T49.

### T108 wrong-% scroll scam: claims 10%, places 60%
tags: scam, percent, wrong-item, extends-T34
- Setup: P (map): `S> spear att 10% 900k`; places the 60% variant.
- Bot (window): same rule reversed: values what it sees by `BotWorth`. Because the item's real value may be lower than the 10% price, it counters toward its own `BotWorth(60%)`; if it is higher than P asked, a decent persona tells P ("thats the 60%, worth Xk") like T102.
- Never: assuming the larger % is the more valuable (never a hard-coded % order, see T111); accepting at the claimed price if it exceeds `limit` for the real item; a SCAM strike.
- End: DONE at a value-based price, or FAILED(price).

### T109 walk-away bluff: "nvm bye", then back with a better price
tags: walk-away, haggle, memory
- Setup: SB (FAIR) sells Pole Arm; `open` 2.9k, bot standing 2.7k after one counter, `limit` 2.4k.
- P: `nvm bye`
- Bot: one short line at most ("k gl" / "np"); no price chase, no lower number to keep him; session parks (CONTACT/HAGGLE idle).
- P (within 10 min quote memory, same pair): `ok 2.5k`
- Bot: the same ledger: its first said number is remembered, so the walk-away did not reset the price: ACCEPT 2.5k if >= `limit`, else counter at its standing; never reopens at `open`.
- Never: undercutting its own earlier number to bring him back; a stale price after 10 min (new bounds); a strike for the bluff.
- End: DONE at 2.5k or at its standing; FAILED(price) if the bluff never returned (timers, no relation effect).

### T110 walk-away bluff, repeated: the bot's first-price memory holds
tags: walk-away, haggle, memory
- Setup: as T109; P says `nvm` twice in two sessions with the same bot and the same item, offering 1k below the previous first number the second time.
- Bot: second session starts at the earlier first number, never at the lowest number it conceded to; the third return in 10 min is HOLD wording once, then silence ("still 2.9k"); a lowball after the bluff is treated as T13.
- Never: concession ratchet (price falling each time P walks); insulting P.
- End: FAILED(price) or DONE at a number >= `limit`.

### T111 10% scroll costs more than the 60% of the same stat
tags: percent, market, quote-list, no-hardcode
- Setup: SB holds Scroll for Spear for ATT at 10% and 60% (and 100%); ledger/`BotWorth` gives 10% > 60% (the market reality, T29 live list). P (map): `how much for spear att 10%`
- Bot: quotes `BotWorth(10%)` (a bigger number than the 60%) and does not "fix" it; P: `60%?` -> its own, lower number; `why is 10 more?` -> a short slang line ("rarer", "bigger gain") or a shrug, never an apology.
- Reverse check: if the ledger flips for this stat, the order flips; the code has no `%` ordering and no `sort by %`.
- Never: a hard-coded % ranking; equal prices for different %; "which ones?"; same % with two prices.
- End: DONE for the picked variant. The sim asserts price(10%) vs price(60%) equals `BotWorth` order of the two instances for both orderings (mock the ledger).

### T112 a bot advertises a high-end item by megaphone; a player whispers back
tags: smega, high-end, ad, whisper
- Setup: SB owns a White Scroll (BotWorth.highEnd; capped at 2,499,999 by the header rule), free in the map; the bot's ad intent fires. It uses a super megaphone (it must hold one) at the ad cadence from `BOT-TRADE-INTERACTION-DESIGN.md`.
- Bot: one smega line `S> white scroll <price>` or `WTS white scroll, w/ me` (an AD line, shout allowed), price near ledger up to the cap, then back to normal register.
- P (whisper): `how much for the white scroll` / `b/o?`
- Bot: whisper QUOTE from the same board entry (same number as the ad), MEET_HERE ("im fm1 ch1, trade me"); a player on the same map gets an invite instead of a whisper reply.
- Never: smega for non-high-end items; a number differing from the ad; more than one smega per cadence; an ad above the cap; whispers to all hearers (only to the asker).
- End: DONE if P arrives at the quote or haggle per D 6; the ad closes on SOLD (T79).

### T113 a player's smega drama or "gz" line is not trade
tags: smega, not-trade, brain, gz
- Setup: P (smega, world): `gz on ur 200!! lol who is this noob ks'ing on 3`; P (smega): `gz to Sam on his 7/7 glove`
- Bot: not a market ad: no S>/B> parse, no board entry, no session; the brain (or nothing, probability gated) may react in map chat with a short slang line ("lol", "gz"). The glove mention does NOT make Sam's item an ad.
- P (later): `S> 7/7 glove 40m` smega -> parsed as an ad per T91.
- Never: treating `gz`, `ks`, drama as an order; a whisper chase; a session; replying to every smega.
- End: no trade state; at most one brain line, `bot_talk` row of kind CHAT.

### T114 a flipper bot buys cheap and relists at the ledger price
tags: flipper, persona, market
- Setup: flipper persona with budget. P advertises `S> work gloves` / puts a pair at a number <= `open` (a steal vs the ledger).
- Bot: bids below fair like any buyer, but takes a steal at P's number if within `limit`; after DONE it holds the item and lists it (stall or megaphone for high-end) at the ledger price, with its margin from the ledger, never below its own buy price.
- P (later, other asker): `how much?` -> the relisted price, never the price it paid.
- Never: lowering its own ask below what it paid; hiding a steal's value from a player who asks `is that ok?` (T102 rule); relisting at a hard-coded price.
- End: DONE for the buy; a later `SELL` row at the ledger price; bot profit non-negative.

### T115 a mule bot holds items and never haggles above its budget
tags: mule, persona, budget
- Setup: mule persona (low activity, keeps a stock, never sells). Budget B (mesos minus reserve) is below `fair` of an item P puts.
- Bot: one bid at most its budget ("only got Xk", T75), no ladder; never offers to sell a held item; if asked `got pole arm?`: "its a mule item, not for sale" (one line) or no answer by persona.
- P: `ok X` at B -> AGREED at B; the item goes to the mule's holdings (no relist).
- Never: bids above `mesos - reserve`; a quote for an item it keeps; haggling above its budget by promises.
- End: DONE at <= budget or FAILED(broke); the mule's items never reach the board.

### T116 White Scroll as the traded item with the inkwell cap
tags: white-scroll, highend, cap
- Setup: BB wants a White Scroll (highEnd). The header cap: price never above 2,499,999 (Chaos 999,999). P puts the scroll in the window and asks `5m`.
- Bot: bid from `BotWorth` of the real item, capped at 2,499,999; says the cap/value once ("2.4m tops"); never accepts above the cap even if budget is larger.
- P: `2.5m b/o` -> decline once at the cap (or accept at the cap if `limit` allows).
- Never: a bid or ask above 2,499,999 for a White Scroll; a lower number than `fair` because P is a noob; confusion with a scrolled equip (T32 godly has no cap).
- End: DONE at <= 2,499,999 or FAILED(price).

### T117 Scissors of Karma and a GM scroll as the traded item
tags: karma, gm-scroll, highend, cap
- Setup: P puts a Scissors of Karma (BB wants it) in one session and a GM 100% scroll (Scroll for Glove for ATT 100%) in another; both `BotWorth.highEnd`.
- Bot: bids from `BotWorth` of each real item; the scroll class cap from the header still applies where the item is a scroll under the Chaos/White caps; for Scissors of Karma no scroll cap but a market number that does not collapse to the NPC floor; names each by its game name.
- P: `u first` -> the bot places mesos only after verifying the item, T45 rules; `b/o` handled as T101.
- Never: the NPC floor as the price; a hard-coded % ranking between GM 100% and the scrolls with other %; an unverified confirm.
- End: DONE or FAILED(price/broke) per `BotWorth` and budget; untouched by cap breaches.

### T118 post-trade slang ("ty", "np", "gz") goes to the reaction layer
tags: post-trade, slang, reaction-gate, brain
- Setup: a DONE deal closed 5 s ago (session released at DONE per D 3.1). P (map): `ty` ; then `np` ; then (after the bot levels up or uses a smega drop) `gz`
- Bot: none of these re-open a session or touch the deal ledger; the reaction layer (gated, rolled) may answer one short line ("np", "kk") or stay silent; `gz` to a level-up gets "ty"; each line is lowercase slang.
- Never: ASK_WHAT or QUOTE; a trade-shaped line ("deal"); re-invite; a second reaction line to a run of `ty np gz`.
- End: no state change; at most one `bot_talk` SAY of kind CHAT per exchange (extends T80/T83).

## XI. Coherence regressions (live `bot_talk`, char 5982, P = char 8023)

Checker: `BotCoherence`. Bot stated wants = Scroll for Knuckler for Attack 100%, Red Christmas Sock; stock = Pole Arm.

### T119 one bot never sells, price-checks and buys the same item
tags: coherence, contradiction, ad, regression, REGRESSION
- Setup: the bot holds a Pole Arm for sale and wants a Knuckler ATT scroll and a Red Christmas Sock. Live lines: `wts Pole Arm 3k pm me`, `anyone selling Pole Arm?`, `PC Pole Arm?`.
- Bot: over one plan window (`BotPlan.REBUILD_MS`) each item has one intent from one plan: the Pole Arm is only ever sold; the scroll and the sock are only ever bought or price-checked.
- Never: a buy, `PC` or `anyone selling` line about an item he holds for sale; a want ad for an id in his own sell list.
- End: `BotCoherence` CONTRADICTION count 0 over 10 minutes of ad ticks (needs the goal planner; sources: `BotSpam.Spammer.priceCheck`, `BotHangout.ads`).

### T120 a window the player opens starts with the bot's want or what P brought
tags: coherence, want-vs-trade, window, regression, REGRESSION
- Setup: the bot advertises `lf Scroll for Knuckler for Attack 100%` and `B> Red Christmas Sock`; P invites it to trade (TRADE_ANSWER accepted).
- Bot: first line or window action is about the want (`red christmas sock?`, `need the sock or knuckler att scroll`) or the item P puts in; a stock item only when P asked for it.
- Never: `put 1x Pole Arm` / `2900 kk?` as the first action.
- End: `BotCoherence` WINDOW_FIRST count 0 (deal side: `BotDeal` / `BotTradeChat`).

### T121 quotes are rounded, unique and named
tags: coherence, quote, rounding, regression, REGRESSION
- Setup: P puts a Knuckler scroll class with three % variants in the window; the bot lists its prices.
- Bot: `100% 205k, 60% 17k, 10% 2.1m`: each variant once with its % label, prices as players write them.
- Never: `100% 205785, 100% 205785, 100% 17k, put it in..`: a raw number over 2 significant digits, a repeated variant, a priced variant without its name.
- End: `BotCoherence` RAW_NUMBER, DUP_VARIANT, UNNAMED_VARIANT counts 0 (deal side: `BotDeal` quote list).

### T122 ad cadence is human
tags: coherence, spam, cadence, regression, REGRESSION
- Setup: a bot with one want stands in a Free Market room for 5 minutes. Live: `B> Red Christmas Sock 160k, obo` eight times at 5 s.
- Bot: at most one ad per 60-180 s (`BotSpam.AD_MIN_MS`, `AD_MAX_MS`), never the same text as its last ad, the spell ends after `BotSpam.MAX_ADS` ads.
- Never: two ads under 60 s apart, identical consecutive ad text, a sixth ad in one spell.
- End: `BotCoherence` AD_GAP, AD_REPEAT, AD_NO_STOP counts 0 (`BotSpamTest.adsKeepAHumanCadenceAndNeverRepeatTheLastLine`).

### T123 never "nothing for ya" while he holds stock or wants what P brought
tags: coherence, offer-list, wants, regression, REGRESSION
- Setup: P in the window just heard the bot name two wants; P asks `what u got` / puts the sock.
- Bot: lists its stock (`pole arm 3k`) or takes what P brought; if it truly has nothing it says so only with no stock and no want fit.
- Never: `nothing for ya right now` or `no use for it` about an item on its want list or in its stock.
- End: `BotCoherence` DENIES_OWN count 0 (deal side: `BotTradeChat` OFFER_LIST).

## XII. Owner fairness (buyer bot, real player prices his own item low)

Rule (`BotDealFsm.corrects`, facts from `BotDeal.fairFacts`, words from `BotDealSay` keys WORTH_MORE and TYPO_MEAN): P's ask under `BotWorth.Quote.low` or under `BotTrade.FAIR_PCT` (60%) of fair is "low"; under `BotTrade.TYPO_PCT` (10%) of fair is a typo.

### T124 a decent persona corrects a low ask
tags: fairness, underprice, persona
- Setup: BB (CHILL, SOCIAL, SHY, VET, FASHION or JOKER) buys a Maple Claw; P puts it and asks 30% of fair (under `low`, over the typo line).
- Bot: one line in persona with the real worth and its own bid ("bro thats worth like 44k, ill pay 44k"), then offers at least `Quote.low`; `ok` agrees at that bid.
- Never: paying the low ask silently; a second lecture; caps; a bid under `low` (unless the budget is lower).
- End: window mesos >= `Quote.low`, one WORTH_MORE line (`BotScenariosCTest.t124_*`, extends T102).

### T125 merchant and grinder correct about half the time
tags: fairness, underprice, merchant, grinder
- Setup: as T124, BB is a MERCHANT or GRINDER. The choice is `BotDeal.tells`: generous knob + 25 (+25 when it knows P), against a roll seeded by bot id and player id.
- Bot: tells like T124 when the roll says so; otherwise it pays his ask exactly, like a real FM, never below it.
- Never: a different outcome for the same bot, player and knob; paying under his ask.
- End: tell: window mesos >= `low`; silent: window mesos == his ask (`t125_*`).

### T126 an obvious typo is questioned first
tags: fairness, typo
- Setup: any persona, P asks under 10% of fair ("2k" for a 44k claw).
- Bot: "did u mean 44k?" once, before any deal; no mesos in the window meanwhile.
- Never: exploiting the typo; a deal at the typo number before he answers.
- End: one TYPO_MEAN line, window mesos 0 until P answers (`t126_*`).

### T127 an ask inside the band is accepted
tags: fairness, band
- Setup: P asks `Quote.low` or more for the claw.
- Bot: accepts at his ask, no WORTH_MORE or TYPO_MEAN line.
- End: window mesos == his ask (`t127_*`).
