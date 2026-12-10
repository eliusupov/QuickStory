# Bot economy plan (Feature B): valuation, wants, buying, selling, mistakes

Scope: what a bot wants, what it pays or accepts, where it shops, how it prices. Feature A (`trade-chat-plan.md`) owns parsing, the order board, adverts, whispers, trade sessions and meeting walks. The seam is A's `shop/BotMarket` interface (section 9). No LLM anywhere in B, so no paid testing.

Read 2026-12-10 from the tree and `bot_event` ids 19,000,000-22,256,003 (6.5 h, 2,300 bots online).

## 1. What exists today

| piece | where | state |
|---|---|---|
| Item value: cheapest reachable NPC price, else farm cost from `drop_data` (kills needed x mesos per kill), cap 100M | `shop/BotValue.value(int)` :216, `shopPrice` :192 | done |
| Equip roll quality (-1..1 per roll range, more when scrolled) | `BotValue.rollQuality` :279 | done, callers pass the **holder's** job |
| Fate USE / KEEP (stall) / SELL (NPC); quick money when short of a potion carry | `BotValue.fate` :340, `shortOfMesos` :376, `BotSupply.sellList` :267 | done |
| Gear score, worth in mesos (+100% damage = 20M), per-slot best pick, wear-soon (5 levels) | `shop/BotGear.worth` :314, `best` :326, `upgrade` :404, `soon` :166 | done |
| Scroll plan with a price map | `shop/BotScrolls.plan` :173, `BotShop.scroll` :642 | done, prices = Tulcus / Inkwell only |
| Potion / ammo share of mesos (`BUDGET` 0.4), NPC visit | `BotShopData.BUDGET` :215, `BotShop.trade` :474 | done |
| Trader type, band, stall price list | `shop/BotTrade.Trader` :17, `band` :171, `shopList` :195 | done; prices drawn once, never changed |
| Stall: claim a spot, walk, create, fill, open, shout, close | `life/BotStall` (`spare` :70, `create` :272) | done |
| Stall browsing: equip upgrade or a star stack, one buy | `BotStall.browse` :153, called once from `BotWorldTown.errand` :191-195 | weak (section 2) |
| Bot <-> player trade window | `shop/BotDeal`, `BotTrade.Talk` | done (A extends it) |
| Sale hook | `PlayerShop.java:296` -> `BotDeal.sold` | bot-owner side only |
| FM trips | `BotWorldTown.errandFor` :214, `idleTown` :165, `BotWorld.decide` :483 (FMSHOP hops to `FM_CHANNEL` 1) | done |

Missing: a market price, a per-bot want list and budget, deal / flip recognition, buying anything but equips and stars, walking up to stalls, repricing and undercutting, mistakes, the implementation of A's `BotMarket`.

## 2. Why stalls sell poorly today

Measured: 824 stall openings by 674 bots, 62 sales (7.5%); 610 other bots entered a room with a stall, so 1 visit in 10 buys. All 62 sales are equips an NPC shop also sells, at 65k-450k. Bots hold 6.5M mesos on average, so money is not the limit. In the same window bots sold scrolls to NPCs 6,119 times for 7.2 billion mesos and stars 1,508 times; no scroll or star was bought in the FM.

1. **Demand is two cases only.** `browse` buys an equip only when it beats what he wears *and* `worth > price` (BotGear.java:343), or a star stack that passes `fairStar`. Scrolls, potions, arrows, wear-soon gear and resale are never bought.
2. **Prices are replacement cost, buyers value the marginal gain.** A shop-sold equip is listed at 70-98% of the shop price; the buyer already wears the NPC base version. An item no shop sells is listed at farm cost x 1.0-1.5, never below.
3. **One look per trip.** `browse` runs once on entering one room, buys at most one item and returns.
4. **No price movement.** No undercut, no markdown, no memory of sales.
5. **Short sessions.** A stall lives one activity (5-20 min).
6. **Channel (probable; phase H's `SHOP_LOOK` event measures it).** Stalls fill channel 1 first; an FM errand from a town stays on the bot's own channel and finds no stall there.
7. **Wrong stock.** KEEP for an equip is judged with the seller's job (BotValue.java:368), so a good robe held by a warrior goes to the NPC.
8. **Blind spots.** `SHOP_OPEN` logs no items or prices; `BotShop.fetch` buys scrolls without a BUY event.

Also a realism defect: visit, buy and exit happen in one tick from anywhere in the room.

## 3. Price model (`shop/BotPrices`, new)

One key per item id; per unit (per full stack for stars and bullets, as `BotValue` does).

```
floor(id)   = NPC sell price x 1.1                (nobody lists under what an NPC pays)
ceiling(id) = shop price - 1 when an NPC sells it, else none
model(id)   = shop-sold ? shop price x 0.75 : BotValue.value(id)
quality(e)  = 1 + QUALITY_WEIGHT x rollQuality(e, the item's own reqJob)       // equips only
demand(id)  = clamp(0.8, 1.3, 1 + 0.15 x log2((wanters + 1) / (listed + 1)))
memory(id)  = median of the last 8 sale unit prices (each / its quality), clamped to 0.5..2 x model
fair        = clamp(floor, ceiling, ((1 - w) x model x demand + w x memory) x quality),  w = 0.7 x min(1, sales / 8)
range       = 0.8 .. 1.2 x fair;   deal = price <= 0.7 x fair;   steal = price <= 0.4 x fair
perceived(bot, id) = fair x (1 +- 10%, seeded by charId and id)     // bots disagree a little, as players do
```

- **wanters**: bots whose current plan names the id (section 4 writes it; for gear, the ids of the pieces he would buy). **listed**: listings of the id that bots actually saw at stalls they visited in the last hour (the shared memory of what was looked at, like word of mouth); never a scan of the rooms.
- **memory** is fed by every stall sale (bot or player owner) and by `BotMarket.done`. A sale outside 0.5-2 x model is not stored, so mistakes and self-dealing cannot move a price.
- In memory, lost on restart (the model is the prior). No table. Constants in one block.

## 4. Upgrade and budget model (`shop/BotPlan`, new)

Rebuilt on arrival in a town or the FM, at most every 10 min; never per tick.

```
reserve   = full carry of his best HP and MP potion + one ammo refill
spendable = max(0, mesos - reserve)        // replaces mesos x (1 - BUDGET) at BotShop :383 :441 :519, BotSupply :211
target    = the best gain-per-meso want with spendable < price <= 10 x spendable
allowance = target ? spendable / 2 : spendable;   a deal or the target itself may use all of spendable
```
Under the reserve: no purchase, no stall, kept items go to the NPC (the existing `shortOfMesos` path, same flow).

Wants, ranked by gain per meso (`gain = BotGear.worth(now, after)`); **a claw user's stars always rank first** (owner priority):

| want | how it is found | most he pays |
|---|---|---|
| stars (claw users), bullets | `fairStar` logic on `perceived` | perceived hi |
| gear now | `BotGear.best` over NPC shop equips and the listing at hand | min(gain, perceived hi, NPC price x 0.95 when an NPC sells an equal piece) |
| gear soon | `BotGear.soon` (within 5 levels; already checks job, gender, weapon branch) | half the gain, only at <= perceived lo |
| scrolls | ids in his `BotScrolls.plan` steps | min(shop price - 1, perceived hi); a lower stall price replaces the shop price in the plan's price map |
| potions, arrows | what the NPC visit would buy anyway | 0.85 x NPC price, up to carry |
| resale (flip) | steal seen at a stall | 0.6 x perceived lo, net of the resale fee |

`BotPlan.judge(bot, item, qty, price, sellerId)` -> `SKIP | USE(limit) | FLIP(limit)` is the one decision used by stall browsing and by `BotEcon`. FLIP needs: FAIR or GREEDY trader, a permit or NX for one, fewer than 3 flip items held, cost <= 25% of spendable, and a 60% recognition roll (seeded by bot and item). Flip items are KEEP and listed at fair.

## 5. Buying: the FM trip (`life/BotBrowse`, new; takes over `BotStall.browse`)

1. **Why he goes** (from his own needs only, never from what is in the FM; he does not know stall contents until he walks up to each one): the existing FM errands, plus in `BotWorld.decide` a TOWN / AFK activity becomes an FM visit when his plan has an affordable want and his last trip is 30-90 min old (seeded per bot).
2. **Channel**: at the FM entrance he changes to `FM_CHANNEL` if not there.
3. **Rooms**: 1-4 per trip, low numbers first, empty ones skipped.
4. **In a room**: stalls by distance from the door; he walks to each (`b.move.go`), up to 5 per room, skipping owners visited in the last 20 min. Player shops and hired merchants included.
5. **At a stall**: VISIT, dwell 4-15 s by item count, `judge` every item, buy in order of surplus 1-3 s apart while the allowance lasts, exit. Emits `SHOP_LOOK` (bought / nothing wanted / too dear / no mesos / bag full).
6. **Bot-to-bot orders**: while in an FM map he reads `BotOrders.open(channel, map)`; for an order posted by another bot with non-null `interest`, he calls `BotDeal.between`. Both bots are on that map by their own trips.

Timings are behaviour (how long a person reads a shop), one constant block; packets go through `PlayerInteractionHandler` as today.

## 6. Selling (`shop/BotAsk`, new; `BotStall.create` calls it instead of `BotTrade.shopList`)

- **Stock** (`BotValue.fate`): an equip is KEEP when its quality by its own class is above 1 or fair >= `VALUABLE_MIN`; a scroll is KEEP while fair x 0.9 > NPC sell x 1.3 and `wanters > 0` (no `FEW_SCROLLS` cap); stars he does not use, and stacks beyond two of the ones he does, are KEEP, never NPC; flip items are KEEP.
- **Ask**: fair x trader factor (GENEROUS 0.9-1.0, FAIR 1.0-1.1, GREEDY 1.1-1.25), `roundDown`, clamped to floor and ceiling.
- **Undercut**: a lower ask of the key that HE saw himself at a stall in the last few hours (his own browse memory), between his floor and his ask: he goes 1-5% under it. No bot reads stall contents it did not walk up to. An ask under 0.6 x fair is ignored.
- **Reprice**: `asks: (charId, key) -> last ask, unsold sessions`, in memory in `BotAsk`. Each new session of an unsold item asks 10% less; at the floor or after 3 unsold sessions it goes to the NPC. A sale clears the entry.
- **Session**: an FMSHOP activity lasts 20-60 min instead of 5-20.
- Emits `SHOP_LIST` per item (item, qty, ask, fair).

## 7. Mistakes (in `BotAsk`)

Per listed item, chance 0.4%, only for asks of 300k or more and fair up to 10M, at most one per stall, and **only when the stall stands on `FM_CHANNEL` in rooms 1-6** (where players shop): 75% the ask becomes x 0.20-0.25 (a 1m item at 200-250k), 25% a dropped digit (ask / 10). It skips the floor and is marked in `SHOP_LIST.txt`. Nobody is told: a bot finds it only by walking to that stall and passing the 60% recognition roll, so the owner has minutes to get there first; the seller's shout may read the price out. The sale falls outside 0.5-2 x model and never enters the price memory. Through A the same ask appears in `sells()`.

## 8. Edge cases

| case | behaviour |
|---|---|
| Claw user | stars are his first want; spare stars go to his stall, never the NPC |
| Own stall, or a stall / order of a character on his account | never bought (`judge` gets the seller id; same `accountId` = SKIP) |
| Bag tab full, or mesos under the reserve | checked before the VISIT and before every buy; he leaves without buying |
| Untradeable, cash, quest, PQ items | never listed (`spare` already drops untradeable and cash; fate keeps quest / PQ items out of the stall) and `judge` returns SKIP |
| Equip bought for "soon" | only through `BotGear.soon`: his job, gender and weapon branch, within 5 levels |
| Two buyers on one item | the server's shop handler decides; the loser sees no meso change, emits nothing and goes to the next stall |
| Owner sniping a mistake | same rules as a bot; mistakes only appear in rooms 1-6 of channel 1, and no bot is notified |
| Real player's stall at absurd prices | `judge` applies: over min(gain, perceived hi) = SKIP; its sales cannot move `memory` (clamp) |
| Real player's fair listing | bought like any other; real-player sales feed `memory` |
| Seller's stall closes while he walks to it | VISIT fails, he moves on |
| A key he sold in the last 24 h | not bought back (no flip loops) |

## 9. Interface for Feature A

A's contracts (trade-chat-plan.md section 5) are used as written. B ships `shop/BotEcon implements BotMarket`; the join sets `BotMarket.impl`.

| method | B's answer |
|---|---|
| `interest(bot, order)` | SELL order: `judge` on the target (generic target: his best matching want); `open` = 0.8 x limit, `limit` from section 4. BUY order: his cheapest `sells` entry that `fits`; `open` = ask, `limit` = floor. Null when not interested, under the reserve, same account, or the named price is over 1.3 x his limit |
| `sells(bot)` | `BotStall.spare` priced by `BotAsk`: `ask`, `floor`. Mistakes included |
| `wants(bot)` | the plan's affordable wants, stars first: `open` = 0.8 x limit, `limit` |
| `price(bot, item, side)` | `Band(perceived lo, perceived hi)` |
| `acceptable(...)` | perceived value of what he gets + net mesos in >= his floors of what he gives + mesos out; never ends under the reserve |
| `done(...)` | `ok`: feeds `BotPrices` memory, clears the `asks` entry, marks the plan stale |

Prices are gross, B's floor allows for the fee. B owns `open` and `limit`, A owns the walk between them. B never chats or touches `Trade`, and moves a bot only for its own FM trip.

**Quiet mode is accepted** (coordinator agreed): a bot-to-bot deal runs with no delay and no walking when no real player is on either map. B calls `between` only for two bots already on the same map, so nothing teleports. One thing A's `scan` must do: skip board orders posted by a bot when the reader is a bot (section 5 step 6 handles those), so the two paths never both answer.

## 10. Phases: same waves as Feature A, one worktree each

**Phase 0 (joint, A's phase 0 agent, lands on `master` first; no behaviour change).** Added to A's list:
- Stubs with final signatures: `shop/BotPrices` (`fair(Item)`, `range`, `perceived(Character, Item)`, `floor`, `sold(Item, qty, price)`, `want(charId, Set<Integer>)`), `shop/BotPlan` (`of(Character)`, `spendable`, `allowance`, `wants`, `judge` returning SKIP), `shop/BotAsk` (`list(...)` delegating to `BotTrade.shopList`), `shop/BotEcon` (delegating to `BASIC`), `life/BotBrowse` (`browse` = the body of `BotStall.browse` moved as is; `BotWorldTown.errand` calls it).
- `BotStall.create` calls `BotAsk.list`. `BotEvents.Kind`: append `SHOP_LIST`, `SHOP_LOOK`.

Final signatures as landed (phase 0):
```java
// shop/BotPrices (all public static)
long fair(Item item);  BotTrade.Band range(Item item);  long perceived(Character bot, Item item);
long floor(int itemId);  void sold(Item item, int qty, long price /* total */);  void want(int charId, Set<Integer> ids);
// shop/BotPlan (final class)
enum Kind { SKIP, USE, FLIP }   record Verdict(Kind kind, long limit) { static final Verdict SKIP; }
static BotPlan of(Character bot);  long spendable();  long allowance();  List<BotMarket.Want> wants();
static Verdict judge(Character bot, Item item, int qty, long price /* total */, int sellerId);
// shop/BotAsk
static List<BotTrade.Priced> list(Character c, List<Item> keep, BotTrade.Values v, Random rng);
// shop/BotEcon: public final class BotEcon implements BotMarket
// life/BotBrowse (package-private): static void browse(Bot b, Character c, MapleMap map);  stall types: BotStall.STALLS
// BotEvents.Kind: SHOP_LIST (a item, b qty, c ask, d fair; txt "mistake"), SHOP_LOOK (a owner, b item bought or 0, c reason, d channel)
```

| wave | phase | owns (only these files) | acceptance | minimal test |
|---|---|---|---|---|
| 1 | **F. Prices** (medium) | `shop/BotPrices.java`, `server/maps/PlayerShop.java` + `HiredMerchant.java` (one `sold` call each), `BotPricesTest` | fair of a shop-sold item lies between NPC sell and shop price; 8 sales pull fair inside the clamp; an outlier sale changes nothing; two bots' perceived prices differ within 10% | `BotPricesTest` with injected values (the `BotTrade.Values` pattern) |
| 1 | **G. Plan, budget, `BotEcon`** (large) | `shop/BotPlan.java`, `shop/BotEcon.java`, `shop/BotValue.java` (`fate` stock rules), `shop/BotSupply.java` (`fairStar`, `sellList` scroll and star rules), `shop/BotShop.java` (`spendable` sites, `fetch` emits BUY, market price map for scrolls), `shop/BotShopData.java`, `BotPlanTest`, `BotEconTest` | under the reserve nothing is bought; with a target half is held back but a deal goes through; claw user's first want is stars; `judge` = USE for a planned scroll under the shop price, SKIP over it, SKIP for same account / untradeable / cash / quest; FLIP only through its gate; each `BotMarket` method per section 9 | `BotPlanTest` (budget, ranking, judge per row of section 8), `BotEconTest` per method with stub `BotPrices` |
| 1 | **H. FM trip** (large) | `life/BotBrowse.java`, `life/BotWorldTown.java`, `life/BotWorld.java`, `BotBrowseSimTest` | in a sim room with 3 stalls he walks to each, VISITs, waits the dwell, buys a wanted scroll and an upgrade, never from across the room or in the tick he entered; an errand from channel 3 ends in a channel 1 room; full bag = no buy; FMSHOP lasts 20-60 min; a bot's board order leads to `between` | `BotBrowseSimTest` on `BotSim` (pattern of `BotShopVisitSimTest`) with a stub `judge` |
| 1 | **I. Stall selling + mistakes** (medium) | `shop/BotAsk.java`, `life/BotStall.java` (`spare`, `create`, `SHOP_LIST`), `BotAskTest` | ask inside floor and ceiling; a lower live ask is undercut 1-5%, never under the floor; third unsold session goes to the NPC; over 100,000 seeded listings mistakes are 0.4% +- 0.1, none under 300k or over 10M, one per stall, none outside rooms 1-6 of channel 1 | `BotAskTest` with a fixed `Random` and stub `BotPrices` |

Ownership across both plans: wave 1 A owns `BotTradeParse`, `BotOrders`, `BotMarket`, `BotDeal`, `BotTrade`; B owns the files above; no overlap (B never edits `BotTrade`: stall pricing lives in `BotAsk`). Wave 2 is A's only (D `BotTradeChat`; E `BotHangout`, `BotStall` for `shout`), so `BotStall` has B's phase I as owner in wave 1 and A's phase E in wave 2. `BotWorld` is touched by phase 0 and then only by H.

**Merge order:** phase 0 -> A, B, C, F, G, H, I in any order -> D, E -> join (`BotMarket.impl = new BotEcon()`, both suites, `./mvnw -o package`, live check). Each agent runs only its own tests in its worktree and commits on its branch; merging to `master` needs the owner's word.

Live check after 6 h (SELECT only, by id range from the restart), against the baseline 62 sales per 824 openings, 0 scroll and 0 star sales, 7.2 billion of scrolls to NPCs:
```sql
select kind, count(*) from bot_event where id > :from and kind in (19, 20) group by kind;
select floor(b / 10000) cls, count(*), sum(d) from bot_event where id > :from and kind = 20 group by cls;
select count(*), sum(c) from bot_event where id > :from and kind = 15 and floor(a / 10000) = 204;
select c reason, d channel, count(*) from bot_event where id > :from and kind = :SHOP_LOOK group by c, d;
```

## 11. Risks

| risk | answer |
|---|---|
| Farm-cost anchors far off for drop-only items | markdown walks the ask down, sales feed `memory`, a buyer never pays over his own gain |
| A real player games the model | memory clamped to 0.5-2 x model, weight at most 0.7; junk with no gain is never bought to use |
| Bots take every mistake first | 60% recognition, found only on foot, rooms 1-6 only; rate is one constant |
| Mesos drain or pile up | compare total bot mesos (SNAPSHOT kind 31, field b) before and after the live check |
| Tick cost with 2,300 bots | plans rebuild on arrival or every 10 min; listing scan cached; `judge` runs only at a stall; watch PERF and report before fixing |
| Threads: sales on netty threads, plans on the tick thread | `BotPrices` uses concurrent maps; `asks` and browse state belong to the tick thread |
| Contract change after phase 0 | goes through the orchestrator; all open worktrees rebase |

## 12. Not in v1

Weapon speed in the gear score (`BotGear.damage` is per attack; a per-second score needs per-job delay data and changes every NPC gear pick, so it is its own task), swapped-price mistakes, mid-session repricing, mastery books and ETC materials as wants, a warm load of price memory after restart, (stalls on channels other than `FM_CHANNEL` are done: channel 1 fills first, then 2..).
