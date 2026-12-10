# Live bot monitor, 2026-12-10 (07:26 to about 08:30)

Source: `bot_event` (SELECT only). Live jar is about master~4 (38661695b), fresh level-1 bots. Monitor only, no fixes.

## Healthy

- 1830 bots active in any 3 min, 285k events in 45 min, level-ups 4124 (max level 9).
- Buying works outside Kerning/Perion: BUY 4975, SELL 5992. First shop run averages 34 s (max 55 s).
- 30% female, skin mix, class-free names, 12 slots / 96 storage: ok.
- FM and PQ chat: S>/B>/WTS lines (Iron Axe, scrolls) and "anyone want to pq?", "lf party", "need 1 more for kerning pq" in bursts. 373 lines, 94 bots, all channel 0.
- Scrolled-item asks (SHOP_LIST, FM map 910000000): 2044403 asks 87M/78M/70M vs fair 93.9M (haggle ladder below fair); 1412002 8400/7500/6700 vs fair 8250. Sane.
- Chaos scroll (2049100): 2 uses of 4 SCROLL events. Not over-bought (little data).
- CASH_BUY 8, ERRAND 15 (13 salon, 1 pet, 1 gacha): fashion/salon works at low volume.

## Bugs (sent to main, one message each)

1. Kerning/Perion starters (834 bots) never reach a shop or training map: no MAP or TRAIN_PICK after login. Root cause not located; no sim repro; no culprit commit found (no per-class data difference).
2. Level-1 training slots: about 38 maps x cap 3-4 x 5 ch (about 660) vs 940-1090 pickers; the rest rest-in-town.
3. Frozen under attack: 723 COMBAT minutes with dealt=0, taken>0; 338 bots; 11794 HP pots burned.
4. NPEs at BotSolo.java:284 and 315 (`o.bot` null). Fixed on master (64a4f8480), not live.
5. STUCK 3808 / NAV_FAIL 276 in 45 min. Geometry: 102040000 platform 262 (y -728, 170 rows, 38 bots, 117 distinct x) and 100000002 platform 43 (y -115, 154 rows, 48 bots) have mobs on tiers with no usable edge. Suspect BotNav/BotRoute edges, BotTarget.farmable. NAV_FAIL 120010000 24->25, 24->12; 211000102 10->5.
6. Potion restock never reruns: six bots (6124, 6375, 6478, 7052, 7372, 7385) bought once at 07:18, then 21-40 deaths each with 0 HP pots and 30k+ mesos. Suspect BotSolo.pick cancels the shop trip (BotShop phase 4 held up to TRIP_MS) plus the `visited` cooldown. Likely shares a root cause with bug 1.

## Verdicts

- works: names, gender/skin, slots/storage, potion buying outside KP, KPQ lobby spam, FM spam, early level rate, scroll asks, chaos use, salon/fashion at low volume.
- broken: Kerning/Perion idle (1), frozen under attack (3), potion restock loop (6), STUCK hot spots (5).
- no evidence yet (bots are level 1-9): SHOP_OPEN 0, SHOP_SALE 0, SHOP_LOOK 0, TRADE 0, WANT 0, merchants/haggling, crafters, star prices, real-player shops, pets and permits.
- unclear: MOVE rows always have climbs=0 and flips=0 (BotStats.java:67), so jump-in-place and rope checks cannot be read; avg 28 jumps/min while fighting. Emotes and regen have no event.

## Left unfixed

Everything above except 4 (on master).

## After 09:17 restart (09:17-09:40, 23 min)

- Kerning/Perion login bots: 191; with BUY 142, with TRAIN_PICK 129 (before 0/834).
- Deaths 86 (24 bots); 3+ deaths: 4 bots (before 23); max 44 deaths on one bot (before 6 bots at 21-40); 14 bots died with 0 pots then BUY again.
- Frozen minutes (a=0, b>=100): 583 bot-min, 322 bots, 8131 pots (before 723/338 in ~40 min).
- STUCK 2743 (before 3808 in ~45 min); top maps 103000101 346, 800010000 233, 100040003 208, 100040004 205.
- ERROR rows 1 (NullPointerException in client.Character); console "Exception" lines 1 (InventoryType.ordinal() type null); "bot is null" 0 (before 2).
- Level-ups 1139.

## After 09:44 restart (death-on-route fix), 20 min window
- Deaths 33 (20 bots), down from 86 in 23 min; errors 0, console exceptions 0; 899 level-ups; 5772 buys by 1486 bots; 2309 active.
- Open: STUCK still ~2500 per 20 min (cause unconfirmed; lead: immobile hovering mobs on 102040000 platform 262 near drop takeoffs).
- Open: char 8013 (level 1, 137 mesos, no pots) dies to pigs on 100020000 on the way to 100030300, 12 times; poor level-1 bots with no potion money.
- Open: BotSimTest.goPlatformUpperGoesThereAndStays flaky since f6b701ff8 (seed change), companion order only.
