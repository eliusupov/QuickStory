# Trade chat between players and bots (Feature A) - plan

Scope: parsing trade chat, the order board, bot adverts, the whisper conversation, the trade session, safety.
Feature B (second plan) owns what a bot wants, what it pays, whether a deal is good.
Read from the tree 2026-12-10. Paths are under `src/main/java/` unless said otherwise. Plan only: nothing here is built.
Owner's direction: the minimum that finishes the features solidly; built by parallel agents in separate git worktrees.

## 1. What exists today

| piece | where | state |
|---|---|---|
| Haggle engine, sell side | `server/bot/shop/BotTrade.java` (`Trader`, `Talk.move`, `band`, `ask`, `Memory`) | Done, tested. Every limit is in code. |
| Text -> one move, reply wording | `shop/BotTradeText.java` (`read`, `readKeywords`, `mesosIn`, `say`, `numbersOk`, `template`) | Done. LLM words the reply; a changed number falls back to the template. |
| Trade window session | `shop/BotDeal.java` (`invited`, `heard`, `changed`, `confirmed`, `offer`, `sweep`, `completed`) | Done for "player buys from bot", on one `bot-deal` thread, through the real `PlayerInteractionHandler`. |
| Server hooks | `server/Trade.java:111,198,227,364,497`, `PlayerInteractionHandler.java:560` | Done. |
| Trade packets | `server/bot/BotActs.java:131-186` | Done. `tradeMeso`, `tradeDecline` exist, never called. |
| Bot starts a trade | `life/BotWorld.java:372-413` (`social`) -> `BotDeal.offer` | Done: canned line, instant invite. |
| Chat routing | `BotHooks.onChat` (`BotHooks.java:86`) from `GeneralChatHandler:67`, `MultiChatHandler:85`, `WhisperHandler:109` | Done; everything goes to the LLM brain. |
| FM stall shout / town chatter | `life/BotStall.java:248` (`shout`), `life/BotHangout.java:52` (`LINES`) | Shout: one fixed wording. `LINES` holds fake adverts ("S> steelys 1m") backed by nothing. |
| Value, fate, wants | `shop/BotValue.fate/value`, `BotSupply.fairStar`, `BotShop.upgrade` | Done; Feature B builds on them. |
| Calm spot | `move/BotNav.calmSpot` (:84), `mobPlatforms` (:67), used by `fight/BotRest` | Done for resting, not for trading. |
| Travel | `life/BotTravel.to(mapId)`, route legs in `life/BotTravelMap` | Done. |
| Item names | `ItemInformationProvider.getAllItems()` (:164); `wz/String.wz/{Eqp,Consume,Etc,Ins}.img.xml` | Done. |

## 2. What is missing

1. **No parser.** Item matching is `BotDeal.match` (:281): word overlap with names in the bot's own bag.
2. **No order board.**
3. **Public trade chat and trade whispers go to the LLM brain** as small talk (`BotBrainLlm.java:60`: trading is "say, never a fake action").
4. **No whisper negotiation**: haggling exists only inside the trade window.
5. **No buy side.** `BotDeal.ready` (:259) only handles "my items, their mesos"; `BotDeal.confirmed` (:132) takes whatever the player puts in as a gift. The bot never pays.
6. **No check of the player's side of the window** (item id, quantity, stats), no slot / meso / fee checks.
7. **No safety.** `BotDeal.invited` (:62) accepts at once; `Bot.think` (`Bot.java:305`) never looks at `getTrade()`, so the bot keeps attacking with the window open.
8. **Adverts are not tied to stock or wants.**

## 3. Architecture

Four new files in the existing package `server/bot/shop/` (same package as `BotTrade.Talk` and `BotTradeText`, which are package-private), plus edits to `BotDeal`, `BotTrade`, `BotHangout`, `BotStall` and three one-line hooks.

| new file | role |
|---|---|
| `shop/BotOrders.java` | contracts (`Side`, `Cat`, `Target`, `Order`) + the board |
| `shop/BotMarket.java` | the interface Feature B implements + `BASIC`, the default from today's code |
| `shop/BotTradeParse.java` | lexicon + parser: text -> `List<Order>`, no LLM |
| `shop/BotTradeChat.java` | `heard` (chat hook), `scan` (bots answer orders), the whisper conversation |
| `src/main/resources/bot/trade-slang.tsv` | curated slang table (ships in the jar) |

```
chat handler -> BotHooks.onChat -> BotTradeChat.heard: parse -> BotOrders.post; true = the brain never sees it
resident tick -> BotTradeChat.scan: BotOrders.open(map) x BotMarket.interest -> whisper the poster
whisper to a bot -> BotTradeChat: parse + BotTrade.Talk decide -> BotTradeText.say words it
agreed -> BotDeal.meet(terms) -> safe spot -> invite / accept -> window -> confirm
hangout / stall -> BotHangout.advert: BotMarket.sells / wants -> line -> map chat + BotOrders.post
```

Threads: `heard` runs on the handler thread (parse + map put only). Anything that may call the LLM runs on the existing `BotDeal.run` executor.

## 4. The parser (`BotTradeParse`)

1. **Normalize:** lowercase, collapse letters repeated above two, protect `c/o` `s/b` `a/w`.
2. **Gate:** public chat needs an intent token, else no order. Whispers to a bot need none.
3. **Split into clauses** on intent tokens, then `,` `/` `|` `+` and " and "; the side carries over (`S> ilbis 8m, steelys 1m B> gfa 60` = 2 sells + 1 buy).
4. **Numbers first, then the item** from what is left. Unresolved text -> `Cat.UNKNOWN` with `raw` kept, so the bot can ask "what item?".

| intent | tokens |
|---|---|
| SELL | `s>` `s)` `sell` `selling` `wts` `for sale` |
| BUY | `b>` `b)` `buy` `buying` `wtb` `lf` `looking for` `need` `anyone selling/got` |
| TRADE | `t>` `wtt` `trading` |
| PRICE_CHECK | `pc` `price check` `how much` |
| price modifiers | `c/o N`, `offer(s)`, `obo`, `nego`, `ea` / `each` |

Not orders (stop list on the target): `lf party`, `lf pq`, `need help`, `my pc broke`, `buy me a drink`.

| number form | meaning |
|---|---|
| `5m` `500k` `1.2m` `2b` `3mil` `5,000,000`, bare number >= 10,000 | price |
| `x100` `100x` `100 <noun>`, bare number < 10,000 before an item | quantity |
| `10 30 60 70 100` with or without `%`, next to a scroll word | scroll success rate |
| `+7`, `7 att`, `10 wa`, `clean` | equip spec, kept as text in `Target.spec` |
| `lv50` `lvl 50` | level filter for a category |

**Item resolution, first hit wins:**
1. **Slang table**, about 150 rows `phrase <tab> kind <tab> value`, longest phrase first. Kinds: `scroll` (`gfa` -> `glove:att`), `stat` (`wa` `att` `ma`), `slot` (`ohs` `bw` `pa` `claw`), `name` (`ilbis` -> `ilbi throwing-stars`, `wg` -> `work gloves`, `cs` -> chaos scroll, `ws` -> white scroll), `cat` (`pots` `elixirs` `stars` `scrolls` `gear` `ores`), `job` (`sin` `mage` `warrior`). Values are names or kinds, resolved against WZ at load; a row that resolves to nothing fails the test.
2. **Scroll grammar.** Scrolls are never matched by name (six ids are all "Scroll for Gloves for ATT"). Every 204xxxx id is indexed by target and stat (from "Scroll for X for Y") and success (`Item.wz info/success`). `gfa` -> 6 ids, `gfa 60` -> 1 id, `60% wa` -> all 60% weapon-attack scrolls.
3. **WZ names:** token -> ids over `getAllItems()` (no Cash, no Pet), singularized; best share of name tokens present; ties return all ids ("work gloves" -> 7 colours).
4. **Typos:** an unknown token within Damerau-Levenshtein 1 (length 4-7) or 2 (length 8+) of a vocabulary token; cached; only after the gate.
5. **Category:** `Cat` + job + level, a predicate on the item id ("lf lvl 50 warrior gear").

**Corpus:** `src/test/resources/bot/trade-corpus.tsv`, 150-200 rows `text <tab> side <tab> target <tab> qty <tab> price`, target written as a name, `scroll:glove:att:60` or `cat:POTION`. Mix: scrolls, named equips, potions / ammo, categories and class gear, multi-item lines, typos, price forms, about 30 negatives. Sources: the owner's lines in `bot_event` CHAT_IN (SELECT by id range), `BotHangout.LINES`, lines in the style of v83 FM chat. `BotTradeParseTest` gates: side 95%, target 85%, price 100% where present, negatives give zero orders. A miss is fixed in the slang table first.

## 5. Contracts (phase 0 lands these; nobody changes them after)

Landed as written, all inside `public final class BotOrders` (`BotOrders.Side`, `.Cat`, `.Target`, `.Order`); every static below is `public`, `Target.fits` is `public`. No `PriceKind`: `each` / `openToOffers` cover it.
Hooks as landed: `BotHooks.onChat` calls `heard` right after the bot-speaker return (bots post adverts with `post(Order)`, never through chat); `Bot.think` gate right after `hurt.touch`; `BotWorld` calls `scan` every resident tick after the `if (!leashed(b)) social(...)` block, so `scan` itself applies the leash rule of section 8.

```java
// shop/BotOrders.java
public enum Side { BUY, SELL, TRADE, PRICE_CHECK }
public enum Cat { NONE, POTION, ELIXIR, SCROLL, STAR, BULLET, ARROW, ORE, BOOK, EQUIP, WEAPON, ARMOR, UNKNOWN }
/** ids non-empty = those items; else the category with its filters (0 = any). */
public record Target(Set<Integer> ids, Cat cat, int job, int level, int percent, String spec) { boolean fits(int itemId); }
public record Order(long id, int posterId, String posterName, boolean bot, Side side, Target target,
                    int qty, long price, boolean each, boolean openToOffers, int channel, int mapId, long at, String raw) {}

static List<Order> post(Character poster, String text);      // parse + store; empty = not a trade line
static void post(Order o);                                   // a bot's advert
static List<Order> open(int channel, int mapId, long now);   // what someone on that map can read
static void close(long id);

// shop/BotTradeParse.java
static List<Order> parse(String text, boolean publicChat);   // poster / place fields left 0

// shop/BotMarket.java  (B implements; impl defaults to BASIC; callers use BotMarket.impl.get(), the join calls impl.set(new BotEcon()))
public interface BotMarket {
    BotMarket BASIC = new Basic();                            // final class Basic implements BotMarket, nested here
    AtomicReference<BotMarket> impl = new AtomicReference<>(BASIC);
    Interest interest(Character bot, Order o);                // null = not interested
    List<Offer> sells(Character bot);
    List<Want> wants(Character bot);
    BotTrade.Band price(Character bot, Item item, Side side); // also answers price checks
    boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet);
    void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok);
    record Interest(Side side, Item item, int itemId, int qty, long open, long limit) {}
    record Offer(Item item, int qty, long ask, long floor) {}
    record Want(Target target, int qty, long open, long limit) {}
}

// shop/BotDeal.java
public record Terms(Side side, int itemId, int qty, long price) {}      // side = what the bot does
public static boolean owns(Bot b, MapleMap map, Point pos, long now);    // true while a deal holds the tick
public static void meet(Character bot, Character partner, Terms terms);  // agreed in whispers: go trade
public static boolean between(Character botA, Character botB, Terms termsOfA);  // Feature B's bot-to-bot deal
public static boolean free(Character bot);                               // may start a deal now (section 8)

// shop/BotTradeChat.java
public static boolean heard(Character speaker, String text, BotBrain.Chat chat, Character target);
public static void scan(Bot b, Character c, long now);   // skips orders posted by a bot when c is a bot: B's FM path (between) answers those
// life/BotHangout.java
static String advert(Character bot, Random rng);                         // also posts the order; null = nothing to say
```

- **Board:** in memory only, keyed by channel + map (map chat reaches one map; whispers are not posted). Expiry 10 min; 5 live orders per poster, 200 per map. A repeat post (same poster, side, target) keeps the order's `id` and refreshes `at` / `price`, so FM spam stays one order.
- **A / B split:** B owns the two numbers `open` and `limit` (first ask and floor when selling, first bid and ceiling when buying); A owns the walk between them (`BotTrade.Talk`). B never chats, moves the bot, or touches `Trade`. A calls `BotValue` / `BotGear` only inside `BASIC`.
- **`BASIC`** (today's logic only): `sells` = the `keep` list of `BotDeal.talk` priced by `BotTrade.ask` / `band`; `wants` = stars for a claw user (`BotSupply.fairStar`); `interest` = `BotShop.upgrade` for equips, `fairStar` for stars, a `sells` item that `fits` a BUY order; `acceptable` = value out <= value in.
- **Trade fee:** `Trade.getFee` (`server/Trade.java:89`) cuts the mesos a side receives: 0.8% from 100k, 1.8% from 1m, 3% from 5m, 4% from 10m, 5% from 25m, 6% from 100m. Chat prices and `open` / `limit` / `ask` are gross (what is typed in the window); `acceptable` and `done` get the net, so B sees what the bot really keeps.
- **Bot-to-bot (`between`)**: one code path through the real handler. A real player on either bot's map: paced like a human deal (section 8 safety, both bots walk together, seconds between steps). Nobody watching: the same steps with no delay and no walking. Never any LLM. B gets the result through `done`.

## 6. Adverts

- Where: FM entrance and rooms, the Kerning PQ lobby (`BotKpq.kerning()`), the hangout towns (`BotHangout.NPCS`); only bots already there.
- What: one entry of `sells` / `wants`, filtered by `tradeable` (section 7). Nothing to offer = no advert. The fake trade lines leave `BotHangout.LINES`; `BotStall.shout` uses the same builder.
- Wording from a parts table, no LLM: prefix (`S>` `selling` `wts` / `B>` `buying` `wtb` `lf`) x item form (official name / slang phrase from the table) x price form (`5m`, `5m ea`, `offer`, none) x tail (`pm me`, `@@`, none); style seeded per bot.
- Every advert must parse back to the order the bot posts (one round-trip test).
- Rate: reuses the hangout chat timer (`CHAT_MIN_MS`..`CHAT_MAX_MS`, 2-6 min per bot) and the stall shout timer; a bot never says the same line three times running.

## 7. Conversation (`BotTradeChat`) and the window (`BotDeal`)

```
IDLE -> TALKING (bot whispered a poster, or a player whispered the bot)
     -> AGREED -> BotDeal.meet(terms) -> section 8 -> window -> DONE / FAILED
```

Code decides, the LLM only words the line (`BotTradeText.say`: numbers checked, template when the model is down or slow).

| event | what code does |
|---|---|
| a player's order on the bot's map matches `interest` | one whisper after 5-25 s with the item and the opening number; at most one bot answers an order |
| generic order ("selling scrolls", "lf pots") | "which ones?" or up to 3 items from `wants` / `sells` |
| player whispers a bot | parse; order -> `interest`; price question -> `price`; "what do you have / need" -> `sells` / `wants`; not trade and no conversation open -> `BotBrain` as today |
| offer / counter / accept / reject | `BotTrade.Talk.move`; new buy mode: bid starts at `open`, rises by the trader's `concede` per round, never above `limit`, stops at `maxRounds` |
| agreed, same map | `BotDeal.meet` |
| agreed, other map | the player comes ("im in fm 3 ch1", bot waits 5 min doing its thing): always works. The bot goes instead ("omw") only when it is free, on the same channel, the meeting map is a town or FM, and `BotTravelMap` gives a route of at most `MEET_MAX_LEGS` legs (constant set from trip times in `bot_event` so a trip stays under about 2 min). Other channel: it asks "cc 3?" |
| silence for 60 s, or the partner leaves | conversation dropped |

Window (`BotDeal`), when a deal has `Terms`: no second haggle; the bot places its side. Buying: it waits for the player's item, checks id and quantity (equips: `acceptable` sees the real stats), then `tradeMeso(price)` and confirm. A wrong item: one line, no mesos, exit after 30 s. The old gift path stays only for a deal with no terms where the bot gives nothing.

**Edge cases, one behaviour each:**

| case | behaviour |
|---|---|
| bot buys | before yes and before confirm: `mesos >= price` and `InventoryManipulator.checkSpace` for the items; else "not enough mesos rn" / "inv full" and no deal |
| bot sells | before yes and before confirm: the item is still in that slot with the quantity, not equipped, not in its own open stall, and `canHoldMeso(price - fee)` (2,147,483,647 cap); else "sold it already, sry" |
| untradeable items | one predicate `tradeable(Item)`: false for cash, pets, quest / party-quest, drop-restricted, unmerchable, one-of-a-kind (`isPickupRestricted`), `isUntradeable()`. Never advertised or offered; B's `sells` is filtered through it; a player asking for one gets "cant trade that one" once |
| partner disconnects, leaves the map, closes or declines | `Trade.cancelTrade` already returns everything; deal FAILED, conversation dropped, `done(ok = false)`, no re-invite; that player must speak first for the next 10 min |
| several bots, one player | bots start at most 1 open conversation per player and 3 whispers per 10 min (the `BotSocial` window); whispers the player starts are always answered |
| two whispers to one bot | one conversation per bot; the second speaker gets "1 sec, trading" once and is answered when the first ends |
| price typo ("5" for 5m) | an amount with no `k` / `m` whose x1,000 or x1,000,000 reading lands in the bot's band is not an offer: the bot asks "5m?" and waits for yes; it costs no haggle round |
| lowball / highball spam | under the floor goes through `Talk` (counter, then decline at `maxRounds`); after a decline one more "no", then silence and the pair backs off (`BotSocial.BACKOFF_MS`) |
| wanted item at a crazy price | the bot still whispers once, with its own bid from `open` ("too much, 900k?"); never silent on first contact |
| same S> line every 30 s | the board keeps one order with the same `id`; each bot answers an order id once |

## 8. Safety first, and when a bot defers

Rule: a bot never fights with a trade window open and never opens one inside mob reach.

- **One gate in `Bot.think`**, right after `hurt.touch` (`Bot.java:309`): `if (BotDeal.owns(this, map, pos, now)) return;`. True from the invite to the end of the deal, so `engage`, `solo`, `BotWorld`, `shopper` do not run; `heal.drink` and `hurt.touch` stay above it.
- **Invite to a bot** (`BotDeal.invited`): no accept yet. Trade invites live about 3 min (`InviteCoordinator.runTimeoutSchedule`).
- **Getting safe:** a map with no monsters and no spawn points is safe as is. Otherwise `BotNav.calmSpot(map, here, pos)`, walk there with `b.move.go`, drop the target (`engage.fighting = false`); one line while walking ("1 sec, mobs").
- **Then** `tradeAccept` (or `tradeCreate` + `tradeInvite` when the bot starts it; `BotDeal.offer` takes the same path).
- **No calm platform, or not there in 20 s:** `tradeDecline` and a line naming the map's return town ("too many mobs, meet in henesys?"). Never accept unsafe.
- **Window open:** no move, attack, skill or loot. A mob reaching his platform, or a hit: he leaves the window, says so, gets safe again, invites again once.

| situation (`BotDeal.free` is false) | behaviour |
|---|---|
| in a PQ / event instance (`getEventInstance() != null`) | no trading, no answers to orders; a whisper gets "in pq, after"; invites declined |
| a boss alive on his map (`Monster.isBoss()`) | "bossing, sec"; invites declined until it is dead |
| following a real player, told to stay, or camping (`BotWorld.leashed`, `life/BotWorld.java:353`) | starts no conversations and does not travel; accepts a trade on his current map (leader, party member or stranger) after getting safe; following resumes when the window closes |
| dead, on a shop run, low HP with no potions, already in a window | "busy, 1 sec"; a stall owner answers "check my shop" |

## 9. Phases: parallel agents, one git worktree each

Rule: no two phases of one wave edit the same file. Every phase depends only on the phase 0 contracts. Each worktree has its own `target/`, so each agent may run its own tests (`./mvnw -o -q test -Dtest=...`). Each agent commits on its branch; merging to `master` needs the owner's word (repo rule).

**Phase 0 - contracts and wiring (one agent, small, lands on `master` first).** No behaviour change: every body is a stub (empty list, `false`, `null`).
- New: `BotOrders.java`, `BotMarket.java` (interface, `impl`, empty `BASIC`), `BotTradeParse.java`, `BotTradeChat.java`, all as in section 5.
- `BotDeal.java`: `Terms`, `owns`, `meet`, `between`, `free` stubs. `BotHangout.java`: `advert` stub.
- The three hook lines, so later phases never touch these files: `BotHooks.onChat` (first line: `if (BotTradeChat.heard(...)) return;`), `Bot.think` (the `owns` gate), `BotWorld` resident tick beside `social` (:286) (`BotTradeChat.scan`).
- Feature B's stubs and wiring too: `bot-economy-plan.md` section 9, phase 0 (`BotPrices`, `BotPlan`, `BotAsk`, `BotEcon`, `BotBrowse`, `BotStall.create` -> `BotAsk.list`, kinds `SHOP_LIST` / `SHOP_LOOK`).
- Check: compiles, the full existing bot suite is green.

| wave | phase | owns (only these files) | depends on | acceptance | minimal test |
|---|---|---|---|---|---|
| 1 | **A. Parser** (large) | `shop/BotTradeParse.java`, `resources/bot/trade-slang.tsv`, `test/resources/bot/trade-corpus.tsv`, `BotTradeParseTest` | phase 0 | corpus gates of section 4; every slang row resolves | corpus run + negatives |
| 1 | **B. Board + BASIC** (small) | `shop/BotOrders.java`, `shop/BotMarket.java`, `BotOrdersTest` | phase 0 (parser stubbed: tests post `Order`s directly) | replace keeps the id, expiry and caps hold; `BASIC` returns real sells / wants for a seeded bot | post / replace / expire with `BotClock`; `BASIC` on a test character |
| 1 | **C. Trade session + safety** (large) | `shop/BotDeal.java`, `shop/BotTrade.java`, `BotDealTest`, `BotTradeTest`, new `BotDealSafetySimTest` | phase 0 (`BotMarket` stubbed in tests) | section 8 whole; buy side with terms, item check, fee netted, sell / buy checks, failure = nothing lost and no re-invite; `between` in both paces; town trades as before | invite during a fight -> zero attack packets while `getTrade() != null` and accept on a platform outside `mobPlatforms`; `buysFromPlayer`, `wrongItemNoMesos`, `fullBagDeclines`, `partnerLeaves`, bid never above `limit` |
| 2 | **D. Conversation** (large) | `shop/BotTradeChat.java`, `BotTradeChatTest` | A, B, C merged | "S> ilbis 8m" beside an interested bot -> one whisper -> price agreed -> trade completes safely; trade lines never reach `BotBrain`; LLM off gives the same outcome; every row of the section 7 edge table | script tests with a stub `BotMarket` and a direct `BotDeal.run`: full deal, generic post, repeat post = one whisper, second whisperer waits, "5" asked back, bot in PQ refuses, short trip taken / long one not |
| 2 | **E. Adverts** (small) | `life/BotHangout.java`, `life/BotStall.java`, `BotAdvertTest` | A, B merged | every advert is backed by a `sells` / `wants` entry, is on the board, and parses back to its order; fake lines gone | round trip of all part combinations; no line three times running |

**Merge order:** phase 0 -> A, B, C in any order (disjoint files) -> D and E in any order -> join.
**Join (orchestrator, with Feature B):** set `BotMarket.impl` to B's class, run both suites, rebuild the jar, owner's 2-minute live check (sell to a bot, buy from a bot, trade request during a fight). D may start in wave 1 against the stubs to save time, but it merges after A, B, C.

## 10. Risks

| risk | answer |
|---|---|
| Ordinary chat read as an order | the gate, the stop list, the negative corpus at 100%; a bot whispers only when `interest` is non-null |
| Scams against bots | window check of id / quantity before any mesos; `acceptable` is the last word; the price is always the bot's own agreed number |
| Bots look like bots | 5-25 s delay, one bot per order, per-bot style, `BotSocial` backoff |
| LLM slow or down | wording only; template fallback; decisions never wait on it |
| Trade packets `tradeMeso` / `tradeDecline` never used live (`// unconfirmed` in `BotActs`) | phase C checks them against `logs/client-truth.log`; the real handler reads them either way |
| No calm platform on a map | decline and name a town; covered by the sim test |
| Contract change after phase 0 | not allowed inside a wave; a needed change goes through the orchestrator and all open worktrees rebase |
| The two plans drift | `BotMarket` is the only seam; `BASIC` keeps A testable alone |

## 11. Not in v1

Megaphones, bots travelling to mob maps or changing channel for a deal, auctions (`c/o` is parsed, bots answer it as a plain offer), non-English chat.
