# Bot money: shops, value, gear, scrolls, trade, cash, pets (phases 4-5 groundwork)

Facts from the DB (`shops`, `shopitems`, `drop_data`, `drop_data_global`), WZ XML and code, read 2026-12-07. Code: `server/bot/BotValue`, `BotGear`, `BotSupply`, `BotTrade`, `BotActs`, `BotPet`, `BotLook` (pure logic + packet builders, not wired yet; wiring at the end).

## Shops a bot uses

A gm 0 bot cannot run `@goto` (rank 1) or `!scrollshop` / `!masteryshop` / `!gmshop` (rank 2). It calls what the command calls: `ShopFactory.getInstance().getShop(id)` then `Shop.buy(c, index, itemId, qty)` / `sell` / `recharge` (no NPC distance check), and `chr.changeMap(map, map.getRandomPlayerSpawnpoint())` for travel.

| shop | where | sells | prices |
|---|---|---|---|
| town stores (~45) | every town (table in BotShop / `potionShop`) | potions, ammo, Return Scrolls | White 2000002 320, Mana Elixir 2000006 620, Reindeer Milk 5600, Sunset Dew 10200; stars 500 / bullets 600 per full stack, arrows 1 each |
| weapon/armor stores (~40) | `xxx000/xxx001` NPC pairs per town | equips | 50-450,000 |
| Tulcus 1052104 (`!scrollshop`) | Swamp of Despair II 107000100 | 373 scrolls, all 16 weapon types; no chaos/white/clean slate | 100% 70k-500k (weapon ATT 140k); 60% 500k-1M; 70% 1.2M; 30% 2M; 10% 200k-2M |
| Inkwell 9000069 | Henesys 100000000, FM 910000000 | 71 equips (capes, gloves, belts, bow-ties, rings, shoes, hats), Chaos 60% 1M, White Scroll 2.5M, Onyx Apple 10M, Power Elixir 10k, All Cure 1k | 100k-100M; only weapons = 8 wands + 8 staves, mage-only (changeSet 185, deliberate); 1102040 listed at 5M and 3M |
| Sly 2080001 (`!masteryshop`) | Leafre 240000002 | 172 mastery books (4th job + Evan), 3 cash books | 5M; cash books 250k-500k |
| Never used by bots, never used for value | GM shop 1337, Mu Mu 1338, Poch 9999992-9 (no NPC in any map, price 1: 1-meso GM scrolls sell for 750k) | | |

Owner: non-mage endgame weapons come from drops and NPC shops (Inkwell stays mage-only).

NPC sell side (`Shop.sell` -> `ii.getPrice`): WZ `info/price`; stars/bullets price + ceil(qty x unitPrice). Scrolls are custom (`ItemConstants.scrollSellPrice`): 100% 30k, 60% 100k, 70% 150k, 10% 250k, 30% 400k, GM scrolls 750k. Typical NPC sell/buy 0.5.

## Item value (`BotValue`)
- Shop-sold: cheapest price among shops a real player can reach (NPC placed in a map), outliers dropped (e.g. Bronze Arrow 2800 at 1061001 vs 10).
- Not sold: rarity on this server = `drop_data` chance x `MapleMap.dropMultiplier` (the drop code's own function: equips x3 / boss 0.3, scrolls x4 / 0.4 except Chaos 60% x1, stars/bullets x4 / 0.4, books x2 / 0.5, cards x6 / 1, etc x2 or 0, arrows 0, filtered 0, meso 1.5 / 0.15) x world drop rate (boss rate for bosses) + global drops; value = expected kills x mesos per kill of the easiest dropper, never below the NPC price, capped.
- Equips: x roll quality in the stats that matter for the class (attack first, then main stat). Drops roll base +- min(ceil(10%), 5) (+-10 def/HP/MP); shop equips are base.
- Stars, bullets and scroll-shop scrolls are always valuable. Fate: USE (fits his worn gear / his consumables), KEEP (valuable, to sell to players), SELL (to an NPC). No storage.

## Scrolls on this server (`ItemInformationProvider.scrollEquipWithId`, config.yaml)
- Odds from Item.wz `info/success` / `info/cursed`: 100/65/60/15/10% never curse; 70% and 30% dark scrolls curse 50% (destroyed). Tablets 2047xxx use per-level tables.
- Chaos (`info/randstat`; only Chaos 60% 2049100 is obtainable: Inkwell 1M, global drop 0.2%, 32 mobs): success 60, no curse; each stat above 0 moves U{-5..5}, floored at 0 (a stat at 0 stays 0 forever); zero stats never change; slot used on success and failure. So an item with no attack takes an attack scroll before chaos.
- White Scroll 2340000 (Inkwell 2.5M, global 0.1%): keeps the slot on failure, consumed either way, does not stop the curse.
- Which scroll fits which item: `ScrollHandler.canScroll` (public for the bots, no behaviour change) + `getScrollReqs`.

## Cash shop, pets, looks
- NX only from NX cards on pickup (4031865 +1000 at 0.2%, 4031866 +2500 at 0.05% per kill, nxCredit). Owner: bots earn it all; seeded bots start plain.
- A bot cannot leave the cash shop (needs a client reconnect), so it buys instantly on its map with the handler's own calls (`CashItemFactory.getItem(sn)`, on sale + price check, `gainCash`, `toItem`, into the normal inventory). Parity: equivalent, no packet.
- Priority: pet (4,900-20,000 NX, 90 days then permanent) -> Meso Magnet 1812000 + Item Pouch 1812001 (2,400 each; pet loot needs them) -> Store Permit 5140000 (SN 50100000, 1,800, level 16; FM shop) -> looks (clothing 1,000-6,000, hair/face coupons for the Henesys salon scripts).
- gm 0 pets get hungry (`GM_PETS_NEVER_HUNGRY` covers GMs only): fullness drops by the pet's `hungry` every `PET_EXHAUST_COUNT` (3) one-minute procs; at 5 the pet goes home.

## Trade and Free Market
- Trade gate: `Trade.inviteTrade` blocks gm 2 humans <-> gm 0 bots today; the fix (skip the GM checks when either side is a bot) is the many-bots lead's.
- A trade invite to a bot is dropped (`BotClient`); the bot polls `InviteCoordinator.hasInvite(TRADE, id)` and accepts with VISIT.
- Player shop: FM rooms 910000001-022 only, permit 514xxxx in CASH, not within 120 px of a portal or near another shop; items `perBundle x bundles <= 2000`, price > 0.
- Trader type per bot (`BotTrade.Trader`, separate from the play type): GENEROUS / FAIR / GREEDY, constants in one block; every type prices shop-sold items under the shop price and never below its floor.

## Packets never recorded from the real client
Built to the handlers' read order, marked `// unconfirmed` in `BotActs`. Matched to real bytes: NPC shop buy (13 bytes, trailing int 2 unread), PET_LOOT (28), PET_AUTO_POT (19), MOVE_PET header + first fragment (its 9-byte trailer is unknown). Emotes: 1-7 in Face.wz order (hit, smile, troubled, cry, angry, bewildered, stunned), 8+ = cash 5160000+; the owner's 47 recorded emotes are all 0, so the key-to-id mapping is unconfirmed.

Owner checklist (2 minutes, after a server restart so `BotTruth` logs these opcodes in full):
- equip and unequip one item (double-click); equip one cash item; drag an item to another slot; drop an item
- use a scroll on an equip, then one with a white scroll
- sell one item and buy one at an NPC shop; recharge stars or arrows
- sit on a chair item and stand up; sit on a map bench
- press F1-F7 emotes, then one cash emote
- summon a pet, walk, let it loot, feed it, unsummon it
- trade with another character: put an item, mesos, chat, confirm; then open one and cancel it
- player shop in an FM room: add an item, open, buy from it with another character, close

## Behaviour constants (owner-tunable; each in one block at the top of its file)
- `BotValue`: OUTLIER 5x median, CAP 100M (top reachable shop price), quality weights attack 3 / main 2 / secondary 1, QUALITY_WEIGHT 0.5, VALUABLE_MIN 50k.
- `BotGear`: MESOS_PER_FULL_DAMAGE 20M (what +100% damage is worth when pricing a scroll or item), SURVIVAL_WEIGHT 0.25, WHITE_MIN_LEVEL 3; play types CAREFUL (no cursed scrolls, wary chaos), AGGRESSIVE (dark scrolls when EV > 0, dumps chaos), LAZY (60%+ only, no white).
- `BotSupply`: POTION_KILLS 200, AMMO_BELOW_PCT 50.
- `BotTrade`: GENEROUS / FAIR / GREEDY (20/60/20% of bots by seed): floor 60/70/85% of value, FM band 70-90 / 80-95 / 90-98% of shop price, regulars up to 20/15/5% off, gift caps 20k-50k / 10k (30k buddies, party) / buddies 10k only; shop-sold always under shop price.
- `BotPet`: FEED_AT 50 fullness; follow lag/idle radius (pet step 140 px from MOVE_PET samples).

## Wiring plan (after the many-bots merge; each piece independent)

| # | piece | files it touches later |
|---|---|---|
| 1 | Town visit: sell `BotSupply.sellList`, buy `BotSupply.plan`, then wear `BotGear.best` via `BotActs` item move | per-bot `BotShop`, `Bot` |
| 2 | Scrolling in town: `BotGear.plan` -> `BotActs` scroll packets through `ScrollHandler` | `Bot` |
| 3 | Cures and pills in the drink loop: `BotSupply.cure` / `paysOff` | `BotPotion` caller in `Bot` |
| 4 | Trade: `BotBrain` action "trade" -> `BotTrade` moves; invite poll + VISIT/SET_ITEMS/SET_MESO/CONFIRM via `BotActs`; deal memory in the bot's notes | `BotBrain`, `Bot` (Trade gate: many-bots lead) |
| 5 | Free Market shop: town choice opens a shop when `BotTrade.shouldOpenShop`, prices `shopList`, sits, closes | `Bot` |
| 6 | Cash: after an NX pickup, `BotLook.nextBuy` / `buy`; pet spawn, feed (`BotPet`), follow and loot via `BotActs` | `Bot` tick |
| 7 | Trader type and style seed stored per bot | many-bots per-bot record |
| 8 | Parity table rows: cash shop "equivalent, direct calls"; new opcodes | `BOT-COMPANION.md` |
