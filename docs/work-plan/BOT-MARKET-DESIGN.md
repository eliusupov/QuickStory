# Bot market design: value, shops, buying, merchants, balance

Design only, no code yet. Scope: what an item is worth, where and how bots buy and sell (NPC shops, stalls, hired merchants, Owl, Free Market rooms), budgets, flippers, and the meso balance of 2300 bots. The conversational side (ads wording, whispers, haggling, the trade window, scams, etiquette) is `BOT-TRADE-INTERACTION-DESIGN.md`; section 9 holds the interfaces both docs share, with identical text.

Read 2026-12-11 from branch `fix/2026-12-10` (head 86db98d90), the `cosmic` database (SELECT only) and the WZ tree. Paths are under `src/main/java/server/bot/` unless noted. There is no `BotFm` class; Free Market logic lives in `life/BotStall`, `life/BotBrowse`, `life/BotWorld`, `life/BotWorldTown`, `life/BotSpam`.

## 0. What was measured, and the rules the design follows

Last live hour in `bot_event` (2350 bots, levels 10-39):

| fact | number |
|---|---|
| mesos looted (FARM) | 241m / h |
| NPC sales (SELL) | 87,363 rows, 472m / h |
| purchases (BUY, NPC and stall) | 10,049 rows, 512m / h |
| stall listings (SHOP_LIST) | 32,732 rows by 1,298 bots, asks sum 27.9b |
| stall looks (SHOP_LOOK) | 12,316 by 973 bots |
| stall sales (SHOP_SALE) | 232 (1.9% of looks) |
| stall openings (SHOP_OPEN) | 206 |
| mesos held, level 10-19 / 20-29 / 30-39 | avg 0.38m / 1.27m / 7.2m; max 3.5m / 7.8m / 17.7m |

So bots earn about 300k mesos an hour each, list 28 billion mesos of asks against a total meso stock of about 2.8 billion, and close 2% of looks. The market is not short of goods or visits; asks are detached from what buyers hold and want.

Server data the design leans on: Tulcus 1052104 sells 375 scrolls (70k-2m; 100% stat scrolls 500k, weapon ATT 100% 140k and 69-70k at three town NPCs, glove ATT 60% 1m, 10% 1.5m). Inkwell 9000069 (Henesys and the FM entrance) sells Chaos 60% at 1m, White Scroll at 2.5m, Work Gloves 1082002 (5 slots) at 100k and Brown Work Gloves 1082149 (7 slots) at 5m. Trade fee is 0.8% to 6% by size (`Trade.getFee`). A character under level 15 cannot move more than 1m mesos by trade (`Trade.java:356`).

Design rules:

1. **Every price has an anchor in server data.** NPC sell price is the floor, the cheapest NPC or craft route is the ceiling of anything reproducible, and what buyers actually hold bounds the rest. No free multiplier decides a price.
2. **One value function.** Every class that needs a number calls it. No class computes its own price.
3. **Bots know only what they saw.** A stall's content is known by walking up to it or by an Owl search; nothing scans rooms.
4. **Behaviour constants are few, named, and listed in section 11.** Game numbers come from WZ, the DB or the handlers.
5. **Real players come first**: a seat, a spot, a bargain and foot traffic.

## 1. Audit of the current code

Verdicts: KEEP (unchanged), FIX (same design, named defect), REDESIGN (replaced; the class may survive as a thin part).

| class | verdict | what changes, and why |
|---|---|---|
| `shop/BotValue` | REDESIGN | Keep the data index (`shopPrices`, `cheapest`, `crafts`, `dominated`, drops, `starValue`) and `fate`. Replace `base()`: farm cost (kills x mesos per kill) is an upper bound, not a price, since a drop is a by-product of training. It gave the 3.8m clean Brown Work Glove. `dominated()` demands as many slots, so a 7-slot item is never capped by a 5-slot NPC twin; the new substitute rule prices the extra slots instead. `CAP` 100m, `QUALITY_WEIGHT`, `W_*`, `VALUABLE_MIN`, `SCROLL_FAIR/NPC`, `NPC_SHARE` go: they become outputs of `BotWorth`. `fate` keeps its shape, reads `BotWorth`, and gains the NPC-or-list rule of 4.1. |
| `shop/BotScrolled` | REDESIGN | `DEAD_SLOT` 0.5, `PERFECT_X`, `LUCK` are three free knobs. Replaced by the crafter's zero-profit schedule (2.4), which needs none. `typical`, `gamble`, `withScrolls`, `tuc`, `touched` are kept as helpers. |
| `shop/BotPrices` | REDESIGN | `SHOP_SHARE` 0.75 prices every shop item at three quarters of NPC for no reason; `pressure` (sqrt of wanters over listings, clamp 0.5-3) is a formula with no clearing meaning; memory is 8 sales per id, in RAM, lost on restart, with no weight for who traded. Replaced by the ledger (2.8): persisted, decayed, counterparty-weighted, with a clearing price from real reservations. `perceived` stays as the persona noise, with a width per persona. |
| `shop/BotAsk` | FIX | Keep undercut-what-he-saw, markdown per unsold session, mistakes (rooms 1-6, channel 1). Fix: the first ask comes from `Quote` (fair for the seller's persona), the floor is `Quote.low` or his cost, three unsold sessions end in the NPC only when 4.1 says so, and a fast sale raises the next ask one step (today prices only fall). State moves from RAM to `bot_data` so a restart does not reset every ask. |
| `shop/BotMerchant` | FIX | Keep the persona (8% of bots), cost floor, tied-stock limit. Fix: `LOWBALL` 0.65 and the 110-125% ask are the "lowball and creeping offers" failure; his bid and ask become `Quote.low` and `Quote.high` of his own (tight) view, his margin is the real spread (2.9, section 6). `wants()` reads the ledger's liquid items, not "has ever changed hands". Cost map persisted. |
| `shop/BotPlan` | REDESIGN | Keep `judge` as the one buy decision, `reserve`, `sameAccount`, `tradeable`, no-buyback. Replace the budget: `spendable = mesos - reserve` with half of it as allowance makes every bot either broke or unconstrained. New budget by purpose (5.1). `OPEN/LO/HI/DEAL/SHOP_CAP/POTION_CAP/FLIP_*` go; limits come from `Quote.useValue` and the band. Wants gain ETC, ores, potions in bulk and saving targets beyond NPC gear. |
| `shop/BotEcon` | FIX | Stays the implementation of `BotMarket`. Reads `BotWorth`; `TOO_DEAR` 1.3 becomes "outside the band"; `acceptable` adds the under-level-15 1m rule and the reserve check per purpose. `done` feeds the ledger with counterparty and venue. |
| `shop/BotMarket` | FIX | Interface kept (it is the seam to the interaction side). Add reason codes and the haggle inputs of section 9. `Basic` is deleted (dead since `BotEcon`). |
| `shop/BotOrders` | FIX | Keep the board and `Target.fits`. Add standing buy orders with a price, an expiry and a budget hold (5.4); add ETC and ore categories by id list. |
| `shop/BotCraft` | FIX | Keep the EV maths (`chance`, `profit`). Fix: one project per bot in RAM becomes persisted; crafting volume is bounded by demand (he starts a project only when the ledger shows the finished kind sold, or a standing order asks for it), which is what stops an NPC-scroll meso sink with no buyer. Chaos and White gambling added (2.6). |
| `shop/BotGear` | KEEP, one FIX | Gear score and `worth` are the use value. Fix: `MESOS_PER_FULL_DAMAGE` 20m is a flat knob that prices a damage point the same for a level 12 and a level 120. Use value becomes hours of farming saved (2.3). `soon`, `canWear`, `best`, `upgrade` unchanged. |
| `shop/BotScrolls` | FIX | Plan kept. Fix: a scroll is planned only on gear he will still wear after the next 10 levels (keeper rule, 5.3), and its price map comes from `BotWorth` (stall prices he saw first, then NPC). This is the direct fix for "mesos sunk into NPC 100% scrolls". |
| `shop/BotSupply` | FIX | Potions, ammo, cures unchanged. `sellList`/`junk`/`least` read the NPC-or-list rule; `fairStar` reads `Quote`. |
| `shop/BotShop` | FIX | NPC run unchanged. `scrollStock`/`scroll` step obeys the scroll budget; a BUY event is emitted for scroll purchases (missing today). Prized items are never sold here (4.1). |
| `shop/BotShopData`, `BotPotion`, `BotRecipes` | KEEP | Data and potion logic; no price decisions inside. |
| `shop/BotItems` | KEEP | The removed-items filter. One addition: `useless(stat)` so DEF, HP and MP count as zero in every value (owner: DEF is useless here). |
| `shop/BotTrade` | FIX | Trader types, rounding, `Talk` (haggle state) stay; they belong to the interaction doc. The pricing parts (`band`, `ask`, `shopList`, `shouldOpenShop`, `OPEN_MIN`, `Values`) are deleted; callers use `BotWorth` and 4.2. |
| `shop/BotAdLog` | KEEP | Decision log per ad. Adds the `Quote` (fair, band, basis) to each line so a wrong price is visible. |
| `shop/BotDeal`, `BotTradeChat`, `BotTradeParse`, `BotTradeText`, `BotRequests` | interaction doc | Not designed here. They call section 9 only. |
| `life/BotStall` | FIX | Spot finding, real handler packets, shout: kept. Fix: place choice (channel 1 room 1 first) becomes the distribution of 4.6; stock and asks come from 4.2; `SHOP_SLOTS` list is chosen by expected sale, not by value. |
| `life/BotBrowse` | FIX | Walk-up, dwell, buy pacing: kept. Fix: 1-4 rooms from the low numbers becomes the trip of 5.2; entering goes through the one gate (4.4); `REAL_WEIGHT` 2.5 stays; the old `browse()` static (one-tick visit, buy, exit) is deleted. |
| `life/BotWorld`, `BotWorldTown`, `BotLife` | FIX | `FM_CHANNEL = 1` is why a player in room 12 or off channel 1 is alone. Replaced by 4.6. `FM_CAP` scales with residents. |
| `life/BotHangout`, `BotSpam`, `BotShopNames` | KEEP | Text and standing; wording belongs to the interaction doc. `BotHangout.advert` takes its item and price from `BotMarket.sells`. |
| `life/BotLook` | FIX | `permit()` kept. Adds the hired merchant as a purchase for bots that qualify (4.3). |
| `server/maps/HiredMerchant`, `PlayerShop` | FIX | One visit gate each (4.4); `OwlWarpHandler` calls it instead of `addVisitor`. Sale hook reports every sale, any owner, to the ledger. |
| `OwlWarpHandler`, `UseOwlOfMinervaHandler`, `FredrickHandler`, `RemoteStoreHandler` | KEEP | Used by bots through their own packets (4.3, 4.5). |
| new `shop/BotWorth` | new | The value API (section 2). |
| new `shop/BotLedger` | new | Price discovery and trends (2.8, section 3), table `bot_price`. |
| new `shop/BotBudget` | new | Budget by purpose (5.1), split out of `BotPlan`. |
| new `life/BotShops` | new | The one way a bot enters and leaves any shop; room and channel choice (4.4, 4.6). |
| new `life/BotHired` | new | Hired merchant life cycle and Fredrick (4.3). |
| new `life/BotOwl` | new | Owl search and warp (4.5). |

Config: `USE_ERASE_PERMIT_ON_OPENSHOP` stays off (289170a8d made the permit reusable); the design assumes a permit and a hired merchant are both reusable.

## 2. Item value

### 2.1 The API

```java
// shop/BotWorth
static Quote quote(Item instance, Character viewer);   // viewer null = the market's own view
record Quote(long fair, long low, long high, double confidence,
             long npcSell, long npcBuy, Basis basis, long useValue) {}
enum Basis { NPC, CRAFT, SUBSTITUTE, FARM, TRADES }
```

All mesos are totals for the instance and its quantity. `fair` is where a deal between two informed traders closes; `low`..`high` is the band a deal can close in (a patient seller gets `high`, a seller in a hurry `low`); `confidence` 0..1 says how much real trade stands behind it; `npcSell` is what an NPC pays for it; `npcBuy` what the cheapest reachable NPC or craft route charges (-1 none); `useValue` is what it is worth to this viewer in use (0 with no viewer or no use).

Invariants, each a unit test: `npcSell <= low <= fair <= high`; `high <= npcBuy - 1` for an untouched, average-or-worse item with an NPC route; an item that is no better than a cheaper NPC item never exceeds that item's price; the same instance gives the same market view to every caller within a ledger tick.

### 2.2 Clean worth: three anchors

```
floor   = npcSell x 1.1                                   (nobody lists under what an NPC pays)
ceiling = min( cheapest NPC price or craft cost of the item,
               cheapest NPC item no worse in every useful stat and requirement  -- BotValue.dominated, slots excluded
               + extra slots priced as in 2.4,
               farm cost (kills needed x mesos per kill)   -- an upper bound only )
prior   = the geometric mean of the substitute bound and the ceiling, or the ceiling x NEAR when the item is consumed and NPC-sold
fair    = prior blended with the ledger's price by confidence, clamped to floor..ceiling, then to the liquidity ceiling (3.2)
```

`NEAR` is the one convenience discount: an NPC-sold consumable changes hands under its NPC price by the cost of the trip saved. It is not a constant: it is `1 - travel fee / price` where the travel fee is what the taxi or the walk time (at his meso rate) costs from the Free Market to the selling NPC, floored at the trade fee. Potions in a town with a shop: about nothing off, so nobody stalls them. A Tulcus scroll (Swamp of Despair II, far): a few percent to 15% off.

Use value never raises a price above the ceiling (anyone can go to the NPC); it decides who buys and how hard he bids (section 5).

### 2.3 Stats, jobs and use value

- **Useful stats** per item are the ones a class that can wear it uses: attack (PAD or MAD), main stat, secondary stat, then accuracy (it lands hits). Owner, 2026-12-28: stats are only about damage, so DEF, HP, MP, avoid, speed and jump count zero (`BotItems.useless`).
- **Point price** of a stat on a slot kind = the cheapest expected NPC cost of one point there: `min over NPC scrolls that fit of price / (success x gain)`. Glove attack: 1m / (0.6 x 2) = 833k a point by the 60% scroll; 5m a point by the 10% one. Claw attack: 69k a point by the 100% scroll, 417k by the 60%, 2m by the 10%. A stat no NPC scroll gives on that slot (speed on a cape with no such scroll in stock) has no point price and is valued by use only.
- **Use value** for a viewer = hours of farming the upgrade saves over the levels he will wear it, in mesos: `(damage gain share) x (his measured mesos per hour, from his FARM rows) x (hours to outlevel it, from his level rate)`. This replaces `MESOS_PER_FULL_DAMAGE`. A level 12 values +5% damage at a few thousand mesos, a level 70 at millions, with no table.
- **Market demand per job**: the ledger keeps a census (hourly, from the roster and the players seen): how many characters per job branch and level band, and their shopping budgets. The weight of a stat on an item is the budget-weighted share of the wearers who use it. LUK on a common overall is worth more when thieves are many and rich; a warrior-only item's price follows the warriors' budgets. This is also what moves fashion (3.3).

### 2.4 Equip instances

An equip is `body + slots left + points`:

```
clean      = body + tuc x slot                        slot = (clean - body) / tuc,  body = floor (it is junk without slots or stats)
perPoint   = (clean + tuc x scrollPrice) / (tuc x p x gain)        -- a crafter's zero-profit price of one point of each scroll in the mix
mix        = the cheapest scrolls whose gains add up to the points in k successes (+6 from 5 of 5 = one 60% + four 100%)
rarity(k,u)= 1 + m x (1 / P(Bin(u, p) >= k) - 1)                   -- k successes in u used slots; m = one reprice step (BotAsk.MARKDOWN, 10%)
value      = body + left x slot + sum over the mix of points x perPoint (x rarity, the joint odds, for the scrolls that can fail)
```

Why this shape: a crafter buys the clean item and `tuc` NPC scrolls, so in expectation finished items cannot sell for more than that (bots with `BotCraft` would make them until they do not). To own one k-of-u item he must make `1 / P` of them and resell the rest, paying one markdown step on each: that is the luck premium. No `DEAD_SLOT`, `LUCK` or `PERFECT_X`.

Base rolls (**godly** and poor items): each useful stat rolls base +- min(ceil(10%), 5) (`ItemInformationProvider.getRandStat`). Points above base are priced at `perPoint` like scrolled points but use no slot, and their rarity is the exact tail of the roll distribution enumerated from `getRandStat`. Points below base are subtracted, never below `body`. A godly clean item is therefore worth more than a scrolled one of equal stats by its free slots.

Worked examples (this server: 10x mesos, NPC scrolls):

| item | reading | fair |
|---|---|---|
| Clean Brown Work Gloves, 7 slots | substitute: Work Gloves 100k for 5 slots = 20k a slot, 140k for 7. Ceiling: crafter's expected sale minus 7 scrolls = 2.3m, under farm cost 3.8m and Inkwell's 5m | band 140k - 2.3m, fair 570k (geometric mean) until trades say otherwise |
| 5-attack BWG, 2 slots used, 5 left | perPoint = (570k + 7m) / 8.4 = 901k; rarity(2,2) = 1 + 0.1 x (1/0.36 - 1) = 1.18; slot = 81k | 5 x 901k x 1.18 + 5 x 81k = 5.7m |
| 10-attack BWG, 5 of 7 | rarity = 1 + 0.1 x (1/0.42 - 1) = 1.14 | 10.3m |
| 12-attack BWG, 6 of 7 | rarity 1.53 | 16.5m |
| 14-attack perfect BWG, 7 of 7 | P = 0.028, rarity 4.47 | 56m, shown as the liquidity ceiling while no buyer holds that much (today 17.7m) |
| 0-slot failed BWG, 0 attack | body only | NPC price x 1.1; goes to the NPC |
| Perfect claw 1472054 (28 attack, 7 slots), 7 of 7 with 60% (+14), clean taken as 3m | perPoint = (3m + 3.5m) / 8.4 = 774k; rarity 4.47 | 48m |
| Same claw, 2 of 7 with 10% (+10), no slots left | perPoint = (3m + 7m) / 3.5 = 2.86m; P(>=2 of 7 at 10%) = 0.15, rarity 1.57 | 45m |
| Same claw, 7 of 7 with 100% (+7) | sure scrolls: 7 x 69k on top of clean, rarity 1 | 3.5m |

The old code's numbers for comparison: clean BWG 3.8m (farm cost taken as price), and scrolled values from three hand-set multipliers.

### 2.5 Scrolls

| tier | anchor | fair |
|---|---|---|
| 100%, NPC-sold | ceiling NPC price - 1, floor NPC sell (30k) | NPC price x NEAR: about 425-475k for a 500k Tulcus scroll; the 69k weapon ATT 100% is not worth a stall slot |
| 60% and 10%, NPC-sold | same ceiling | NPC price x NEAR, then demand: the ledger's clearing price (2.8) between floor and ceiling. A 60% nobody's gear takes falls to the floor and is NPC'd; glove ATT 60% stays at the ceiling |
| 70% and 30% | dark scrolls are removed from drops; where Tulcus still stocks one (600k / 1m) it is priced as above, else it does not exist for bots (`BotItems.exists`) | |
| Chaos 60% | Inkwell sells it at 1m in Henesys and at the FM entrance | at most 999,999; about 900k-1m. Never to an NPC (NPC pays 100k: the known failure) |
| White Scroll | Inkwell 2.5m | at most 2,499,999 |
| drop-only scroll (no NPC route) | no ceiling | use value of the points it gives at the best track's `perPoint`, times success, then the ledger |

Chaos and White carry a premium over other scrolls only if Inkwell stops selling them. That is an owner decision (section 10); the model handles both cases with no change, because the ceiling simply disappears.

### 2.6 Chaos and White gambling

- **Chaos value of an item**: each useful stat above 0 moves U{-5..5} (floored at 0) on a 60% success. The expected change is slightly positive because of the floor and the option to stop. `BotCraft` computes the exact EV by enumeration of one step and applies it only when `E[quote(after)] - quote(before) > 1m + fee`. This is the gamblers' sink and the source of "chaos'd" items; their value is the same `points x perPoint x rarity` with rarity from the chaos distribution.
- **White Scroll** is worth using when `(1 - p) x (value of the slot it saves) > 2.5m`: only on items whose slot is worth millions (a 6-of-6 going for 7). Everything else never uses one, so demand for White is thin and its price sits under Inkwell's.
- AGGRESSIVE and CAREFUL play types (`BotGear.Play`) keep deciding who gambles; the EV rule decides on what.

### 2.7 Stackables, ETC, ores, rare items

| kind | value |
|---|---|
| potions, arrows, NPC ammo | NPC price x NEAR; bought at stalls only in bulk under the NPC price |
| stars and bullets | `BotValue.starValue` kept: NPC stack price x 1.5 when sold by an NPC, else by attack. The ledger corrects it |
| ores and plates (401x-402x) | ceiling = NPC price where sold; else the craft link: the cheapest crafted item that needs it, minus fee and the other materials, divided by quantity. Demand = crafters' projects and quests |
| monster ETC | floor NPC sell. Above it only when a quest, a crafting recipe (`BotRecipes`) or an exchange NPC asks for it; then value = (reward value - other inputs) / quantity. No use: NPC |
| mastery books, skill books | Sly sells 172 books at 5m: ceiling. Drop-only books: use value to the jobs that learn them x census, then ledger |
| boss and rare drops (Zakum-era and v84 equivalents, no NPC route, no substitute) | basis FARM as the upper bound, substitute by the next best item of the slot plus the stat difference at `perPoint`, liquidity ceiling. Confidence starts near 0, so bots quote a wide band and say so ("not sure, offer?") |
| Gachapon and event items | as drop-only: FARM with the gachapon ticket cost over the odds as the bound |
| chairs, cash, quest, untradeable | outside the market: never quoted, listed or bought (`BotPlan.tradeable`) |

### 2.8 Price discovery: the ledger

`shop/BotLedger`, one row per item id (equips: per id for clean value; scrolled and godly instances contribute through their `perPoint`), table `bot_price(item, price, weight, closes, trend, updated)` written every 10 minutes and read at start.

- **Input**: every close: stall and hired merchant sale (any owner), completed trade with one item against mesos, a filled buy order. Also two weak signals: an NPC dump of an item by a bot that tried to stall it (evidence of no demand at the last ask) and unsold listing-hours.
- **Normalised price**: the close divided by the item's quality factor, so a 5-attack glove's sale updates the clean glove's row and the point price.
- **Update**: an exponentially weighted mean with a half-life of 24 hours of play; `confidence = weight / (weight + 8)` (eight independent closes make the ledger weigh as much as the model: `BotPrices.MEMORY` kept).
- **Anti-manipulation**: a pair of accounts counts once a day per item; same-account and same-IP pairs never; a close outside `low / 2 .. high x 2` is stored as an outlier and ignored for price (mistakes, gifts, RMT-like transfers); closes with a real player on one side weigh the same as bot closes (no player can move a price alone faster than one close a day per bot he trades with); a single counterparty can never supply more than a quarter of an item's weight.
- **Clearing price** (replaces `pressure`): for an id, sort the current buyers' limits (their `judge` limits, which are bounded by budgets) high to low; with S units listed as seen by walkers in the last hour, the clearing price is the S-th highest limit, or `low` when S exceeds the buyers. The prior moves toward it with the same half-life. Flooded items sink to the floor, scarce ones rise to what the keenest buyers can pay, and nobody chose a multiplier.

### 2.9 What each bot knows

The market's view is one number; each bot sees it through his persona (seeded, stable):

| persona | share | error on fair | band he quotes | notes |
|---|---|---|---|---|
| noob (level under 30 or casual habit) | about 30% | +-25%, and he prices by NPC memory: an unknown item is "whatever the NPC gives x 3" | wide | overpays, underprices; the source of bargains for players and flippers |
| regular | about 60% | +-10% (today's `PERCEIVED`) | fair +-20% | |
| merchant | 8% | +-3%, and he reads the ledger's trend | tight: buys at low, sells at high | section 6 |

Error shrinks with his own closes of that item (he learns), stored in his `bot_data` notes; items he never saw keep the wide error. Low ledger confidence widens everyone's band.

## 3. The economy over weeks

### 3.1 What moves

| force | effect | how the design follows it |
|---|---|---|
| Bots level up | level 10-20 gear loses its buyers, level 50+ gear gains them | the census (2.3): demand per level band is recomputed hourly, so the clearing price of outlevelled gear falls to the NPC floor and it gets NPC'd instead of listed |
| Mesos accumulate | 2350 bots net about +200m an hour today | NPC-anchored goods cannot inflate (ceiling). Unanchored goods (rare drops, good scrolled and godly items) rise with budgets through the clearing price and the liquidity ceiling |
| New items enter (first boss kills, first level 70 drops) | no history | band from substitute and FARM bounds, confidence 0, wide quotes, fast learning: the first eight closes set the price |
| New content raises demand (third job, a new training map needing accuracy) | stat fashion | use value is computed from the mobs a bot trains on (`BotGear.me`), so accuracy gear gains use value the day bots move to high-avoid mobs |
| Supply shock (a player dumps 50 of an item) | price falls | S jumps by 50, the clearing price drops to the 50th buyer's limit or to `low`; merchants absorb at `low` up to their stock limit; as stock sells the price recovers with the half-life. One player's 50 closes count as at most a quarter of the weight, so the dump moves the price through supply, not through fake closes |
| Demand shock (a player buys every Ilbi) | price rises | listings seen fall to 0, clearing price = the keenest limit; sellers who see nothing listed ask `high`; bots holding spare stock list it (4.1 expected-sale rule) |

### 3.2 Liquidity ceiling and the price index

- **No liquidity ceiling on a copy** (owner): a scrolled copy is quoted at its full luck premium (2.4) whatever the bots hold; 7 of 7 at 60% (1 in 36) multiplies the scroll points by 4.5. Only the starting price of a clean item no store sells is capped at what the median bot has (`BotLedger.median`), and a quick sale of an equip (`BotPlan.resale`: strip and sell, trade-in) counts on no more than that.
- **Index**: the ledger logs once a day the cost of a fixed basket (20 liquid unanchored items) and total mesos held. Inflation is visible as one line in the `[market]` log and a `MARKET` event row; nothing reacts to it automatically. Section 7 gives the bounds the owner watches.

### 3.3 Trends and fashion

`trend` in `bot_price` is the 7-day slope of the normalised price. Merchants read it (they stock rising items and clear falling ones first); regular bots do not. A price check answer can carry it ("going up lately"), wording by the interaction doc.

## 4. Shops

### 4.1 NPC shops: buy, sell, and NPC-or-list

Buying from NPCs is unchanged (`BotShop`, `BotSupply`): potions and ammo from the supplies reserve, gear and scrolls from the shopping budget (5.1).

Selling: one rule for every spare item, in `BotValue.fate`:

```
expected stall net = P(sale within his next stall hours) x ask x (1 - fee) 
P(sale)            = from the ledger: closes of the id per listing-hour seen, capped at 1; no history = confidence-weighted prior by census demand
list it  when  expected stall net > npcSell  and  he has (or will soon have) a permit or merchant  and  a stall slot is free for it
quick-sell to a merchant bot or a standing buy order at Quote.low  when  he is short of his supplies reserve and npcSell < low / 2
NPC  otherwise
```

So Chaos at 100k NPC against 900k market is never NPC'd; grey level-15 armour with no buyers always is, at once, instead of filling 16 stall slots. Every NPC sale of an item with `low > 2 x npcSell` emits a REJECT-style warning row: it should be zero.

### 4.2 Player stalls (permit; the bot sits there)

- **Who**: a bot with a reusable permit, spare goods passing 4.1 with total expected net above one hour of his farming income (replaces `OPEN_MIN` 200k), and a play session with at least 30 minutes left.
- **Stock**: up to 16 slots, ranked by expected net per slot-hour; consumables in bundles sized to what buyers take (a full stack of stars; scrolls singly).
- **Ask**: `Quote.fair` through his persona and trader type, undercut of what he saw (kept), floor `max(low, his cost + fee)`.
- **Repricing**: unsold after a session: one step down; sold within 10 minutes of opening: next listing one step up; three unsold sessions: re-run 4.1 (usually the NPC).
- **Session**: 30-90 minutes (was 20-60; 2026-12-13, owner: more shops), ends early when sold out: then the bot leaves for his next activity, never standing at the entrance with nothing to list.

### 4.3 Hired merchants (no bot does this today)

The shop that stays while the owner trains or is offline; in 2005 most FM shops were these.

- **Who**: merchants first, then any trader-type bot whose stall sold at least 5 items; needs the hired merchant cash item (bought with his own NX, after the permit; `BotLook`).
- **Opening**: through `PlayerInteractionHandler` create (the same packets as a stall, item id of the merchant), fill, open; then he leaves and plays.
- **Where**: 4.6. A merchant prefers the room where he saw the fewest listings of his main item.
- **How many**: at most one per bot (server rule). World target: a quarter of trader bots with NX hold one; with 2300 bots that is about 150-250 open at a time, spread by 4.6.
- **What**: stock that passes 4.1 with a slow but real sale rate (scrolled gear, scrolls, stars, ores): things worth waiting days for. Fast cheap goods stay in stalls.
- **Initial price** `Quote.fair` at the high side of his persona band (time is on his side). **Repricing** at each maintenance visit (once per play session, by walking there and entering as owner, which the server treats as maintenance): unsold 24 hours of open time: one step down; sold out fast: next lot one step up; an item at its floor for 3 visits is taken out and goes through 4.1.
- **Closing**: sold out, or 24 hours without a sale, or he needs the stock back. Through the handler's own close.
- **Fredrick**: items and mesos of a merchant that closed while he was away wait at Fredrick. He goes to the FM entrance NPC on his next town visit and collects with `FredrickHandler`'s own calls, paying its fee; a bot with a pending Fredrick lot cannot open a new merchant (server rule), so collection is the first step of his next FM errand.
- **Owner maintenance and visitors**: entering as owner closes the shop to visitors (server behaviour); he does it only when no real player sits in it.

### 4.4 The visitor cap, enforced in one place

Server side: `HiredMerchant.visitShop` and `PlayerShop.visitShop` are the only ways in. `OwlWarpHandler` calls `hm.addVisitor` directly today (skipping the open and blacklist checks and the visit log); it must call `visitShop`. `addVisitor` becomes private. A full shop always answers with mini-room error 2 (already so in `visitShop`).

Bot side: `life/BotShops.enter(bot, shopObject)` is the only caller of the visit packet for bots (today: `BotBrowse.walk`, `BotBrowse.browse`, later Owl and snipes). It returns the shop only when the server seated him (`c.getHiredMerchant() == m` or `c.getPlayerShop() == s`), and `BotShops.leave` is called from every exit: dwell over, map change, channel change, logout, death, a deal taking over. Leaving is what frees the seat; a bot that changes map while seated is the leak to test first.

Courtesy rules in `enter`: a bot never takes the last free seat of a real player's shop; when a real player is refused for a full shop (the `visited(chr, 0, "no free seat")` hook), the longest-seated bot leaves at once; at most 2 bots sit in one shop.

### 4.5 Owl of Minerva

- **Players searching**: the server's handlers already list bot stalls and merchants. Nothing to do but keep prices honest, since the Owl shows the cheapest first: this is where a player meets the market.
- **Bots searching** (`life/BotOwl`): a bot with a saving target or a merchant with a buy list uses an Owl (2310000, from the drop table or a stall) through `UseOwlOfMinervaHandler` and `OwlWarpHandler`, then goes through `BotShops.enter`. What he reads there is "seen", the same as walking up. Usage is bounded by Owls owned; regular bots mostly walk.
- **Value of an Owl**: use value = the saving it finds on his target (expected best-of-N price against his own seen price); it is a cheap consumable with real demand from merchants.

### 4.6 Free Market rooms 1-22 on all channels

Today: `BotWorld.FM_CHANNEL = 1`, stalls fill room 1 first, browsing takes 1-4 rooms from the low numbers. A player in room 12, or on channel 2 or 3, sees nobody.

- **Shares**: channel c of C gets weight 1/c, room r of 22 gets weight 1/r (the way real servers looked: channel 1 room 1 packed, the far rooms thin but never dead). The server runs 3 channels now (`config.yaml`): channel 1 holds 55% of FM bots, channel 2 27%, channel 3 18%; the rule reads the channel count, so 10 channels need no change (34% / 17% / ... / 3.4%). Within a channel: room 1 27%, room 4 7%, room 12 2.3%, room 22 1.2%.
- **Population**: FM share of online bots stays what `BotLife` gives (FM_CAP scaled: 920 for 2300). With about 250 sitting stalls and 200 hired merchants: channel 1 has about 245 shops (room 1 full at its spot capacity, overflow to the next rooms as today, room 12 five or six, room 22 three), channel 2 about 120, channel 3 about 80 (room 12 two, room 22 one).
- **Stall placement**: a bot draws channel and room from those weights among rooms with a free spot (`BotStall.spot`), then claims on arrival as today. Low-level and noob bots draw from the same weights; merchants pick by competition (4.3).
- **Presence for players**: any FM room on any channel where a real player stands, or where a real player's stall or merchant is open, gets a floor: two browsing bots within 3 minutes and then one every few minutes (the existing `REAL_WEIGHT` applied to room choice on every channel, plus the hop), and the next two stall openers that draw that channel take that room. The bots arrive by the door, walk and browse; nobody teleports in view.
- **Browsers**: a trip draws its channel from the weights (hop at the entrance), then visits rooms by `open shops x REAL_WEIGHT`, any room number.
- **Entrance**: spammers and standers stay at 910000000 on every channel by the channel weights (interaction doc owns the text).

## 5. Buying

### 5.1 Budget by purpose

```
supplies reserve = 30 minutes of his own potion burn + one ammo refill + the taxi home          (BotPlan.reserve, from his COMBAT rows)
gear fund        = what his next NPC upgrades cost within 5 levels (BotGear.best), saved toward at a third of income
shopping budget  = mesos - supplies reserve - gear fund already saved                              (never negative)
```

A purchase is paid from the fund of its purpose: potions and ammo from the reserve, an upgrade from the gear fund plus shopping, anything else from shopping only. The reserve is never spent on anything else, and scrolls are never bought from the reserve or the gear fund. This is the structural fix for "too broke to buy": today scroll purchases at NPCs eat everything above ten minutes of potions.

Expected budgets (from income 300k an hour at level 10-30, rising with meso per kill):

| level band | mesos held (target range) | supplies reserve | shopping budget | player-market buys per play hour |
|---|---|---|---|---|
| 10-19 | 0.2-0.6m | 30-60k | 0.1-0.4m | 0.3 |
| 20-29 | 1-3m | 60-150k | 0.5-2m | 0.5 |
| 30-49 | 5-15m | 150-400k | 3-10m | 0.7 |
| 50-69 | 20-60m | 0.4-1m | 10-40m | 0.8 |
| 70+ | 60m and up | 1-3m | 40m and up | 1 |

These are outcomes to check (section 7), not settings.

### 5.2 Browsing

- **Why he goes**: a want he can pay for (below), a saving target, stock to sell, or idle time in town (the existing FM errands). Never because of what is listed; he does not know.
- **The trip**: channel and rooms by 4.6; in a room up to 5 shops by weight, walk up, `BotShops.enter`, dwell 4-15 s by item count (kept), `judge` each listing, buy by surplus 1-3 s apart, leave.
- **What he remembers**: asks seen (for undercutting and for his own price knowledge), who had what (so a later want sends him back or makes him whisper the owner; interaction doc).

### 5.3 Wants, upgrades, flips: `BotPlan.judge`

| kind | found by | most he pays |
|---|---|---|
| need now (potions out, ammo out, weapon after a job change) | supplies logic | NPC price x NEAR, any stall under it |
| upgrade now | `BotGear.gain` on the listing | use + resale, under the store price or 1.2-1.5x worth (below) |
| upgrade soon (by play hours, not levels) | `BotGear.aheadShare` (`BotPace`) | `Quote.low`..`fair` x share = `1 / (1 + hours / 3)`; one piece per slot; under share 0.5 only from spending money |
| saving target | the best use value per meso he cannot yet pay, up to 10 x shopping budget | he saves; an Owl or a whisper when he can pay |
| scrolls | `BotScrolls.plan` on **keeper** gear only: a piece he will still wear after 10 more levels (no better NPC piece within them), ranked by use value per meso; never 100% scrolls on gear he replaces soon | `min(Quote.fair, npcBuy - 1)`, from the shopping budget, at most half of it per session |
| gamble (Chaos, White) | 2.6 | EV rule |
| flip | section 6 | `Quote.low` of his view minus fee |
| quest and craft inputs (ETC, ores) | open quests, `BotRecipes` projects | 2.7 value |

**What makes a bot buy at a player's stall**: the same `judge` as anywhere. In practice: the item is a need, an upgrade or a plan scroll; the price is inside his band (a noob's band is wide); he has the budget for that purpose; a bag slot is free. A player who prices at or under fair sells within minutes in a visited room; over `high` nobody buys and the look is logged DEAR. Because players get 2.5x the visits and the presence floor (4.6), a fairly priced player shop in any room sells.

**What a piece is worth to its wearer** (owner, 2026-12-28: a player also asks what it is worth, not only how hard he hits):
- Pays (`BotPlan.useLimit`): the damage gain by his own wealth, plus what he can sell the piece for again, as far as a quarter of his money (`PARKED`) and the resale of the piece it replaces go. No upgrade = 0.
- Wears or sells (`BotGear.dear` / `shed`): a piece goes to his stall when its resale, less that of what he would wear instead, is over 1.5x (bag) or 2x (worn) of its use + a quarter of his wealth. Worn gear is checked once a minute, in town only. Never his only weapon, a project, a set piece, under 100k, or what nobody bought; clothes only with something else to put on.
- Shops around (`BotPlan.elsewhere`): an item seen cheaper at another stall in the last 3 hours, measured against each copy's own worth, caps what he pays; tired, up to 1.5x that. Two pieces for one slot on a stall: the better buy only.
- Damage counts half by hits to kill (`BotGear.attacks`) with the attack he last used, half as plain damage.
- Sells: short of potion money his stall asks 12-15% less (chat 25-30%). Worth 100k+ and twice the NPC price: never thrown to an NPC after 7 unsold sessions (held at the last price until the 24 h entry ends) nor from a bag with a free slot. A copy worth 25% more than the one given up on starts afresh.

**Offers** (`BotPlan.opening`): on a listing above his limit a bot offers 85-97% of its worth to him, only with interest and mesos, never under 75% of that worth and never under the NPC price; no offer when the ask is over twice its worth. Near store alternatives price alike (`BotValue`): a listing is worth a no-worse store item's price plus a premium for the few stats it lacks.

**Shop traffic**: bots browse bot shops at random, also in downtime (owner: it shows traffic). A real player's shop draws more: always on a browsing bot's round, and a bot who wants what it sells is sent to its room (`BotBrowse.wantedRoom`). One shared list of real shops, rescanned at most every 10 s; a bot's check looks at 3 shops sampled from it, so the cost stays flat with many player shops. Each bot's view of a player's shop is logged (`BOT-LOGS.md`).

### 5.4 Buy orders (B>)

- A standing order is `BotOrders.Order` with a price, a quantity, an expiry (his session) and a **budget hold**: the mesos are set aside from the shopping budget so ten orders cannot promise the same money.
- Who posts: a bot with a saving target or a need unmet after one FM trip; merchants for their buy list (at `low`). Price: his `judge` limit, opened lower by the haggle inputs of section 9.
- Where: the FM room or entrance he stands in; a merchant's hired shop title can carry it. Wording and cadence: interaction doc.
- Filling: a seller bot who passes by and whose 4.1 rule prefers the order over his stall (`price x (1 - fee) > expected stall net`) deals through `BotDeal.between`; a real player answers through the interaction side. A fill is a close for the ledger.
- Retired when filled, expired, or when the poster's budget for it is gone.

## 6. Merchants and flippers

- **Who**: `BotMerchant.is` (8% of bots: FAIR or GREEDY traders by seed) are full-time: they spend most town time in the FM, own a hired merchant, and know prices to +-3%. Any FAIR or GREEDY bot with a permit flips opportunistically (at most 3 items, kept from `BotPlan`).
- **Margin**: buys at or under `Quote.low`, lists at `Quote.high`; his profit is the band minus fee, minus markdowns. The band is the market's own spread (wide for thin items, narrow for liquid ones), so margins are large on rare items and thin on scrolls with no constant set.
- **Sniping**: an ad or a stall price under `low x 0.8` is a snipe. Ads: the first merchant on the map who parses it answers within 3-8 seconds, typing and walking included (existing fast path, 1ad91812d; the crowd rule is the interaction doc's); stalls: only when he walks up or finds it by Owl. One merchant per bargain: the others see it gone. A real player's obvious mistake (a dropped digit, under a third of `low`) is bought by at most one bot and only after a human-scale delay of 20-60 s, so players can snipe each other first; the owner may prefer "never" (section 10).
- **Hoarding limits**: stock at cost at most 40% of his net worth (`TIED`, kept), at most 6 kinds, at most the ledger's weekly close count of one item (he cannot corner what trades 3 times a week by holding 10), and never more than 2 slots of his hired merchant on one item.
- **Adapting**: he stocks what the ledger shows rising and liquid, drops what he marked down twice, and moves his merchant to the room where he saw the fewest competitors. An item he lost money on is off his buy list for a week (`bot_data`).
- **Crafters** (`BotCraft`, 10% of greedy traders): buy clean bases (from NPCs or stalls at `low`) and NPC scrolls, scroll, sell finished items. They are what keeps scrolled prices on the schedule of 2.4, and they are the main buyers of clean drops such as the 7-slot glove.

## 7. Economy balance

### 7.1 Sources and sinks (per hour, 2350 bots, today and target)

| flow | today | target |
|---|---|---|
| source: mob mesos | 241m | as is (server rate) |
| source: NPC sales of loot | 472m | lower, about 350m: goods with buyers go to players instead (not a meso source then, a transfer) |
| sink: NPC potions, ammo, taxi | part of 512m | 35-45% of income; set by the game, not by us |
| sink: NPC gear | | 10-15% |
| sink: NPC scrolls | large (the "broke" failure) | at most 15% of income, by the keeper rule and the scroll budget |
| sink: trade and merchant fees, Fredrick | about 0 | 1-2% of traded volume |
| transfer: player-market purchases | 232 stall sales an hour | 1000-1500 closes an hour (0.5 per bot play hour), of which stalls and merchants 800+ |
| net saving | about +200m an hour | 20-30% of income: wealth grows with level, which is the table in 5.1 |

Other targets: close rate above 8% of looks (today 1.9%); listings under 16 per stall and total asks listed under 3x the mesos held by buyers in that band (today 10x the whole world's stock); zero NPC sales of items with `low > 2 x npcSell`; median stall ask within +-20% of `fair`; no bot under its supplies reserve for more than 10 minutes of play.

### 7.2 Why it holds without tuning

- **Floors and ceilings are the NPCs.** Reproducible goods are boxed between NPC sell and NPC buy. No feedback loop can leave the box.
- **Unanchored prices are bounded by budgets.** A clearing price is some buyer's limit, a limit is bounded by a budget, a budget by income. Prices of rare goods therefore grow with wealth and cannot run ahead of it.
- **Supply self-limits.** An item without buyers fails the NPC-or-list rule and leaves the market through an NPC (a meso source of its NPC price only). Crafters stop when finished goods stop selling.
- **Demand is need.** Wants come from gear score, supplies burn, scroll plans on keeper gear, quests and recipes. Nobody buys because a price is low, except flippers, who are bounded by stock limits and must resell.
- **Inflation has one valve**: net saving. If mesos per bot outrun the table in 5.1 at a given level, the cause is a source (drop mesos, NPC sell prices) and the fix is a server rate, an owner decision, never a bot multiplier.

## 8. Division of work between the two docs

Agreed with the interaction designer over two rounds. Every aspect has one owner.

| aspect | owner |
|---|---|
| Item value, traits, trends, ledger, liquidity ceiling, price index | market |
| NPC-or-list, stall and hired merchant stock, asks, repricing, Fredrick, Owl, storage | market |
| FM rooms, channels, spots, visitor cap, seats | market |
| Budgets, wants, the buy decision, buy-order content (item, price, quantity, expiry, partial fills) | market |
| Flippers, crafters, hoarding limits, relationship discounts as numbers | market |
| Meso balance and its targets | market |
| Sessions, intents, phases, the haggle path between `open` and `walk`, the trade window, verification before confirm | interaction |
| Ad wording, cadence, channel, crowd (who answers a player's ad and when), megaphone reading | interaction |
| Whispers, price-check wording, shop chat, "fm 7 ch 3" meeting and channel hops for a deal | interaction |
| Etiquette lines (spot disputes, "dont block my shop"), scams, begging, gifts, drop-trade refusal, reputation | interaction |
| LLM use | interaction |

Disagreements and how each was settled:

| point | decision | reason |
|---|---|---|
| When is `acceptable()` asked | Once, when the bot is about to say ACCEPT. At confirm the interaction side only checks the window against the frozen terms | A second ask after a ledger tick is the "bot undercut after acceptance" failure |
| Stability of numbers | `quote` and `haggle` are pure per (viewer, instance signature, ledger tick); noise is seeded, never re-rolled; within a day a bot's bounds for one player move only in the player's favour | Creeping offers |
| Relationship discounts | Numbers are the market's; the interaction side passes `Relation`. A discount never takes a seller's `walk` under `max(cost + fee, low x 0.9)`; a negative score moves `open` only | One place for every number; a disliked player still gets a fair deal |
| Circular discovery (bots confirming their own anchor) | Anchors bound every price; a close with a real player weighs 1, bot to bot 0.25 and at most half an item's weight; the clearing price from listings and budgets is the main mover; a real player's refusal at a price is a weak censored observation | 2300 bots must not drown a handful of player trades |
| "Cheapest listing" for leverage talk | `cheapestSeen(bot, item)`: his own memory only, under 60 minutes | No bot scans rooms |
| Snipe speed on chat ads | 3-8 s, typing and walking included | Faster reads as a bot |
| Stall haggling | Allowed; the owner bot answers from `haggle(..., Venue.STALL).walk` and reprices through `relist`. Phase 0 checks the handler allows it on an open shop; if not, stalls are firm in v1 | 2005 players asked stall owners for a better price |
| Hired merchant owner absent | No reprice by whisper; he fixes it at his next maintenance visit or trades directly | The owner is not there |
| No-history items | Under confidence 0.3 a seller does not name a price first, a buyer never bids above a conservative `walk`; `haggle` returns a `walk` at any confidence | A wide band is honest; a made-up number is not |
| Under level 15 | The cap is on the receiver: a character under 15 cannot receive more than 1m a day by trade (`Trade.java:356`). `capRoom(receiver)` is the one helper | Read from the handler |
| Mules, storage | No bot mules; storage is overflow for stall stock only | One character, one economy |
| Who confirms first | Free order; the invariant is "confirm only after verify" | The market side asked for "bot confirms last"; rejected, because two bots or a bot and a careful player would wait forever, and the add-only window makes the order harmless |
| Crowd on a player's ad | The interaction doc's responder counts are maxima over bots really on that map with `interest() != null`; a steal is judged per bot from his own `quote` | A fixed script answers in an empty room; only bots who know prices see a steal |
| A cheaper listing seen during a haggle | `BotPlan` raises it, the session ends FAILED(found_cheaper) with one line, and he buys at the stall | Honest log, sensible buyer |
| Megaphones | Bots read a player's megaphone as a world-wide ad; bots buying megaphones is an owner decision | NX |
| Guild and buddy sales as a feature | Out of v1; the buddy and guild discount exists through `Relation` | Scope |

## 9. Shared interfaces

This block is identical in `BOT-TRADE-INTERACTION-DESIGN.md`.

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

- **Instance signature**: item id, useful stats, slots left, successes, quantity. A change between AGREED and SETTLE is `wrong_item`; nothing is re-priced.
- **The item in the window is the subject**: once an item is in a trade window, `haggle` and `acceptable` are called with that `Item` instance, never with an id built from chat words; words only cross-check. (A bot agreed 58k for "work gloves" from the words and then refused the real item.)
- **Haggle**: `patience` is 1 to 4; the bot counters at most 3 times; `target` is a hint; `walk` is never passed. It is fetched once per session, refreshed only after 10 minutes without a line from the partner, and for the rest of that day only in his favour or equal (per bot, player and instance signature).
- **Confirm**: the bot confirms only after its verify of the window passes; the order of placing and confirming is free, because the window is add-only and the swap is atomic.
- **Price checks**: 0-2 bots answer, each from `quote(item, thatBot)`; a bot never gives a deliberately wrong price check.
- **Scam strikes** come only from a server-verified event (an item with another signature placed after AGREED), decay after 30 days, and never from chat reading alone.
- **Insult**: an offer to a seller below `walk x 0.7` is noted as LOWBALL once per session; `done()` with reason `price` from such a session is ignored by the ledger. An offer above the bounds is never an insult.
- **Deal phases** (interaction doc owns): CONTACT (subject unknown) -> HAGGLE (subject and bounds known) -> AGREED (terms frozen) -> SETTLE (window open, filling and verifying) -> LOCKED (bot confirmed) -> DONE | FAILED(reason). Place beside it: APART / NEAR / INVITED / WINDOW / SHOP (not the `Venue` above). FAILED reasons: price, sold, cancel, scam, flake, wrong_item, no_show, gone, cap, broke, bag_full, not_wanted, busy, found_cheaper.
- **Logging**: DEAL rows live in `bot_talk` (kind DEAL, a = phase before, b = phase after, c = standing total). `bot_event` keeps SHOP_LIST (txt gains venue STALL / MERCHANT / ORDER), SHOP_LOOK (reason 6 = FULL added), SHOP_SALE, TRADE, BUY, SELL, and gains QUOTE (sampled when a quote decides something: a item, b fair, c low, d high; txt basis, confidence) and MARKET (daily index, supply shocks). Every row a deal caused carries `deal=<id>` in its text.

## 10. Open decisions for the owner

1. **Inkwell sells Chaos at 1m and White Scroll at 2.5m.** Keep (their market price is capped just under that, no premium) or remove them from Inkwell (they become rare, premium goods)? The model handles both.
2. **Bots sniping a real player's obvious pricing mistake** (a dropped digit): one bot after 20-60 s (the design), or never?
3. **Bots buying megaphones** with their NX.
4. **Market-wide scam reputation** (three bots with a server-verified scam strike on a player make every bot wary), with a 30-day decay: on or off? The owner's own account should be exempt either way.
5. **Hired merchant NX**: the merchant item must be on sale in the cash shop at a price bots can reach from NX cards; if it is not, either put it on sale or give merchant-persona bots one at creation.
6. **Agent tier**: the repo `CLAUDE.md` says agents are Opus only; this plan is sized for Sonnet agents as asked. Value core (phase 1A) and ledger (1B) are the two pieces that would gain from a stronger model.
7. From the interaction doc: may a stall owner bot lower a listed price in shop chat (needs `relist` on an open shop), or are stalls firm; may a buyer bot put mesos first after 20 s for players who are not wary; do watched bot-to-bot FM deals speak in map chat; a different model for intent reading.
8. **Meso sources**: if wealth per level outruns the table in 5.1, the fix is a server rate (mob mesos or NPC sell prices), not a bot setting. Nothing to decide now; the MARKET row will show it.

## 11. Migration, phases, tests

### 11.1 Keep, change, delete

- **Keep**: every packet path (bots act through the real handlers), `BotGear` scoring, `BotScrolls.plan`, `BotSupply` supplies, `BotShop` NPC run, `BotStall.spot`, `BotBrowse` walk and dwell, `BotAsk` undercut and mistakes, `BotMerchant` persona and cost floor, `BotOrders` board, `BotItems`, `BotAdLog`, the `BotMarket` seam, the event kinds.
- **Change**: section 1, class by class.
- **Delete** (after phase 2, when nothing calls them): `BotMarket.Basic`; `BotTrade.band / ask / shopList / shouldOpenShop / Values / OPEN_MIN`; `BotPrices.pressure / SHOP_SHARE / model`; `BotValue.CAP / QUALITY_WEIGHT / VALUABLE_MIN / SCROLL_FAIR / SCROLL_NPC / NPC_SHARE / rarityValue as a price`; `BotScrolled.DEAD_SLOT / PERFECT_X / LUCK / value()`; `BotGear.MESOS_PER_FULL_DAMAGE`; `BotPlan.OPEN / LO / HI / DEAL / SHOP_CAP / POTION_CAP / FLIP_*`; `BotMerchant.LOWBALL / ASK_LO / ASK_SPAN / HOLD`; `BotBrowse.browse()`; `BotWorld.FM_CHANNEL`.

Behaviour constants that remain (all others are derived): reprice step 10% (`BotAsk.MARKDOWN`, also the rarity margin of 2.4); ledger half-life 24 play hours and 8 closes for half confidence; persona error widths 25 / 10 / 3%; merchant share 8%, crafter share 10% of greedy; stock limit 40% of net worth; room and channel weights 1/r and 1/c; `REAL_WEIGHT` 2.5; dwell and pacing timings of `BotBrowse`; mistake chance 0.4%.

### 11.2 Phases

Agents work on one branch; each owns its files for the phase and edits no others. Only one agent at a time runs Maven (`target/` is shared): agents write and read code and tests, the orchestrator runs the bot test suite at the end of each phase. DB changes are new Liquibase changeSets (never an edited one); file deletions use literal absolute paths.

**Phase 0, one agent (contracts; everything else compiles against it).**
- New `shop/BotWorth.java` with the section 9 records and `quote` / `traits` / `trend` as a facade over today's code (`BotPrices.fair`, `BotValue`), so behaviour is unchanged.
- `shop/BotMarket.java`: add `haggle`, `relist`, `cheapestSeen`, `cost`, the new `done` signature (default methods delegating to today's logic); delete `Basic`.
- `BotEvents.java`: QUOTE, MARKET kinds; SHOP_LOOK reason FULL.
- New changeSet: table `bot_price`.
- New `life/BotShops.java`: `enter` / `leave` wrapping today's visit and exit packets; no caller changed yet.
- Check and report: can an owner reprice an item of an open `PlayerShop` through the handler (decides stall haggling)? Is the hired merchant on sale for NX (decision 5)? Which of the four visit paths can seat a fourth visitor or leave a seat taken after a map change?

**Phase 1, four agents in parallel.**

| agent | owns | delivers |
|---|---|---|
| 1A value | `shop/BotWorth`, `BotValue`, `BotScrolled`, `BotItems`, `BotGear` (use value only), tests `BotWorth*Test`, `BotValue*Test`, `BotScrolledTest` | sections 2.2-2.7: anchors, substitute rule, zero-profit schedule, base-roll rarity, traits, scroll tiers, ETC and ore links |
| 1B ledger | new `shop/BotLedger`, `BotPrices` (reduced to persona noise and the seen-listing memory), `BotAdLog` (quote in the line), tests `BotLedger*Test`, `BotPricesTest` | 2.8, 2.9, 3.2, 3.3: persisted discovery, weights, clearing price, census, liquidity ceiling, index, trend |
| 1C venues | `life/BotShops`, `life/BotStall`, `life/BotBrowse` (entry, rooms), `life/BotWorld`, `life/BotWorldTown`, `life/BotLife` (FM cap), `server/maps/HiredMerchant`, `server/maps/PlayerShop`, `OwlWarpHandler`, tests `BotStallSimTest`, `BotFmSimTest`, `BotBrowse*Test`, new `BotShopsGateTest` | 4.4 one gate and seat rules, 4.6 rooms and channels, presence floor |
| 1D budget | new `shop/BotBudget`, `BotPlan`, `BotSupply`, `BotShop`, `BotScrolls` (keeper rule), tests `BotPlanTest`, `BotSupplyTest`, `BotShopTest`, new `BotBudgetTest` | 5.1, 5.3, 4.1 on the NPC side, the scroll budget and BUY event |

1A and 1B meet only through `BotWorth` (1A owns the file; 1B exposes `BotLedger.price(id)` and `BotLedger.confidence(id)`, which 1A calls). 1C and 1D meet only through `BotPlan.judge`, whose signature does not change.

**Phase 2, three agents in parallel.**

| agent | owns | delivers |
|---|---|---|
| 2A sellers | `shop/BotAsk`, `BotMerchant`, `BotCraft`, `BotEcon`, `BotOrders`, `BotTrade` (delete the pricing parts), their tests | 4.1 list side, 4.2 asks and repricing, 5.4 orders with budget holds, section 6, `haggle` / `relist` / `cost` real implementations |
| 2B hired merchants and Owl | new `life/BotHired`, new `life/BotOwl`, `life/BotLook`, `life/BotStall` (stock choice only), tests `BotHiredSimTest`, `BotOwlSimTest` | 4.3, 4.5, `cheapestSeen` |
| 2C sims and report | tests only: `BotMarketSimTest`, new `BotEconomyWeekSimTest`, `tools/` report query | 11.3 sim targets, the weekly run, the SQL for section 7's table |

**Phase 3, one agent.** Delete the dead code listed in 11.1, update `BOT-FEATURES-AND-RULES.md` (market section) and `BOT-LOGS.md` (QUOTE, MARKET), then one live hour and the section 7 table from `bot_event`.

The interaction design's phases touch `BotDeal*`, `BotTradeChat`, `BotTradeParse`, `BotTradeText`, `BotRequests` and `Trade.java` hooks; none of those files is owned above. Its agents need phase 0 only.

### 11.3 Tests

Unit cases (free, no server; item data injected as today's `Source` / `Env` pattern):

| case | expect |
|---|---|
| clean BWG 1082149 | 140k <= low, high <= 2.3m, fair 570k +-5%; never 3.8m |
| Work Gloves 1082002 clean | high <= 99,999 |
| 5-attack BWG, 2 used, 5 left | 5.7m +-5% |
| 10 / 12 / 14-attack BWG, no slots left | 10.3m / 16.5m / 56m +-5%, strictly increasing and convex |
| 0-attack BWG, 0 slots | fair = npcSell x 1.1; fate SELL |
| any equip: one more failed slot | value never rises |
| any equip: one more success, same slots used | value rises |
| godly clean (+3 attack over base) vs the same stats by scrolls | godly worth more by its free slots |
| below-average roll | under clean, never under body |
| NPC-sold 100% scroll | fair in (npcSell, npcBuy - 1]; a 69k scroll fails the list rule |
| Chaos 2049100 | fair <= 999,999; fate never SELL while npcSell < low / 2 |
| White 2340000 | fair <= 2,499,999 |
| filtered items (DEF, HP, MP, dark scrolls not sold by an NPC) | not quoted, not listed, not wanted |
| DEF-only difference between two equips | same value |
| ledger: 20 closes between one account pair at 3x fair | price moves as one close, capped |
| ledger: close outside low / 2 .. high x 2 | ignored |
| ledger: 8 independent closes at 1.2x prior | fair within 10% of the ceiling-clamped 1.1x; confidence 0.5 |
| ledger: restart | same price and confidence after reload from `bot_price` |
| clearing: 50 units listed, 12 buyers | price = low |
| clearing: 0 listed, 12 buyers | price = the highest limit, capped by the ceiling |
| liquidity ceiling | no quote above the richest 1% of holders |
| persona: noob, regular, merchant on one item | errors within 25 / 10 / 3%, stable across calls |
| quote stability | same (viewer, signature, tick) gives the same Quote |
| budget: mesos = reserve + 50k | potions bought, no scroll, no stall purchase over 50k |
| scroll plan on gear replaced within 5 levels | no scroll planned |
| NPC-or-list: grey armour with no demand | NPC at once |
| buy orders: three orders over one budget | holds sum <= shopping budget |
| merchant: bid and ask | bid <= low, ask <= high, never the old 65% lowball |
| hoard | stock at cost <= 40% of net worth; <= weekly closes of the item |
| gate: fourth visitor | refused with error 2; `getHiredMerchant()` stays null |
| gate: seated bot changes map | seat free |
| gate: real player refused as full | the longest-seated bot leaves within a tick |
| gate: one free seat left in a player's shop | a bot does not enter |
| rooms: 3 channels, 450 shops | shares 55 / 27 / 18% +-5; every room 1-22 of channel 1 has a shop |
| presence: a player stands in room 12 of channel 3 | two bot visitors within 3 sim minutes |
| under 15: receiver gets 1.2m | `acceptable` false; `capRoom` = 1m - traded |

Sim targets (`BotMarketSimTest`, `BotEconomyWeekSimTest`: 300 bots, a compressed week, no LLM, no paid calls):

| target | pass |
|---|---|
| closes per bot play hour | 0.4-0.8 |
| close rate of looks | above 8% |
| median ask / fair | 0.8-1.2 |
| listed asks total / buyers' mesos | under 3 |
| NPC sales of items with low > 2 x npcSell | 0 |
| NPC scroll spend / income | under 15% |
| bots under their supplies reserve for 10+ minutes | under 2% |
| mesos held by level band | inside the table of 5.1 |
| basket index over the week | moves less than total mesos held (no runaway) |
| supply shock: 50 of one item listed by one seller | price at `low` within an hour, back within 20% of the old fair in 3 sim days |
| demand shock: one buyer takes every listing of an item | asks rise to `high`, spare stock gets listed |
| player shop priced at fair in room 12, channel 3 | first sale within 30 sim minutes |
| player shop priced at 2x high | no sale; looks logged DEAR |
| level-up wave (all bots +20 levels) | asks for level 10-20 gear fall to the floor and the items are NPC'd |

Live check after phase 3 (free): the section 7 table from one hour of `bot_event`, the daily MARKET row, and the owner opening a shop in room 12 on channel 3.
