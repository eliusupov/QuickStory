# Bot training-map choice: sweep and plan (2026-12-08)

Scope: how `BotSolo.choose` builds the **choice pool** per level and class, gaps, minimal generic fixes. The pool is what a bot may pick from; he then picks by his own preferences (fit, distance, crowd, taste). Bots are not meant to cover every map. No production code was changed.

Method: throwaway test over the real Map.wz / Mob.wz / String.wz. Per level (19 levels, 1..200) and family (warrior, mage, bowman, thief; beginner below 8-10), a real seeded character (`BotSim` + `BotSeed`, job by level: 1st job 10 (mage 8), 2nd 30, 3rd 70, 4th 120), `Fighter.of`, then the same filter as `choose` (reach from Henesys with warp+boat, `trainable`, `suits`). `BotSeed` equips the GM hat 1002140 (+999 all stats) in the sim; it was removed first. Seeded gear is shop gear, so a real resident (no gear yet) is at or below these numbers.

## Pool per band (eligible maps / capacity = sum of `BotZones.cap`)

`rel` = capacity on maps whose strongest mob is at least level-12 (maps that are worth it, not just survivable). W/M/B/T = warrior/mage/bowman/thief.

| Lv | eligible W / M / B / T | capacity W / M | rel cap W / M | notable |
|---|---|---|---|---|
| 1 | 13 (all) | 83 | 83 | Henesys HG I, Hill West, Lith thickets, Perion corner, Forest of Wisdom, Tree That Grew I. Includes Maple Road 50000 (wrong) |
| 3 | 20 | 133 | 133 | + Henesys HG II, Perion Rocky Road |
| 5 | 38 | 254 | 254 | + Ellinia forests, Kerning construction, Perion West |
| 8 | 51 / 41 / 51 / 51 | 346 / 312 | 346 / 312 | Hill East of Henesys eligible from lv 2-3 |
| 10 | 56 / 42 / 54 / 54 | 374 / 318 | 374 / 318 | |
| 15 | 74 / 53 / 67 / 66 | 469 / 379 | 461 / 371 | Kerning middle forest, Perion West, Deep Valley (Ant Tunnel I is "ahead" until lv 20) |
| 20 | 106 / 63 / 99 / 97 | 664 / 438 | 553 / 397 | Ant Tunnel, Kerning subway Line 1, Sleepywood |
| 30 | 199 / 106 / 192 / 174 | 1151 / 639 | 746 / 585 | Ludibrium, Orbis, Monkey Forest, Subway Line 2 |
| 40 | 309 / 132 / 288 / 256 | 1698 / 775 | 967 / 721 | Ludibrium toy factory, Omega, Mu Lung gate |
| 50 | 373 / 99 / 356 / 286 | 2035 / 543 | 757 / 479 | El Nath, Mu Lung, Herb Town, Omega |
| 60 | 417 / 70 / 375 / 326 | 2243 / 378 | 484 / 253 | |
| 70 | 420 / 39 / 393 / 330 | 2254 / 213 | 219 / 88 | Leafre forests, Sleepy Dungeon deep, Mu Lung high |
| 85 | 437 / 21 / 402 / 343 | 2319 / 125 | 88 / 0 | |
| 100 | 444 / 21 / 400 / 351 | 2332 / 125 | 60 / 0 | Leafre canyons, Dragon Forest |
| 120 | 471 / 39 / 432 / 390 | 2449 / 264 | 15 / 0 | Dragon nests (lv 105-113) |
| 150 | 485 / 39 / 445 / 405 | 2505 / 264 | 0 / 0 | nothing above lv 113 |
| 200 | 488 / 52 / 460 / 439 | 2514 / 340 | 0 / 0 | |

Supply by the strongest mob on a trainable map (531 maps, cap 2667): lv 0-9 28 maps / 160; 10-19 38 / 261; 20-29 66 / 340; 30-39 116 / 601; 40-49 94 / 487; 50-59 57 / 295; 60-69 46 / 215; 70-79 27 / 100; 80-89 21 / 82; 90-99 12 / 42; 100-109 20 / 63; 110-119 5 / 15; 120+ 1 / 6. Content thins fast above 70 and ends at 113 (v84 data). Reach is not truncated (794 of `MAX_MAPS` 1000; all 321 classic maps reached).

Present in this WZ and in the pool: Ant Tunnel, Kerning subway, Sleepywood dungeon, Perion/Ellinia/Henesys fields, Orbis, El Nath, Ludibrium (84 maps incl. Clock Tower area), Omega (12), Mu Lung (20), Herb Town (11), Leafre (38), New Leaf City / MesoGears, Zipangu, Singapore, Malaysia, Burning Sands, Magatia institutes, Ellin Forest, Rien. Temple of Time: only `270010100` (Memory Lane 1) is reachable. Aqua Road: 24 maps with mobs, all swim maps, excluded by `BotZones.walkable` (BotZones.java:106): a real v84 range (lv 22-110) bots cannot use.

## Gaps and root causes

**G1. Mages are starved from lv 30 up** (eligible 106 -> 21 at lv 85-100, classic maps 0 for mages at lv 85+; warriors 437). `BotTravel.Fighter.of` (BotTravel.java:66-79) and `swings` (BotTravel.java:379-384) rate every job with the melee formula; a magician's wand gives main stat = STR 4, so `score` is 0 almost everywhere (BotSolo.java:231). Check: giving the mage the warrior's attack numbers lifts lv 70 from 39 to 345 maps and lv 100 from 21 to 386; giving him the warrior's HP only reaches 56 / 39. Thief/bowman are also under-rated (basic attack at 100%, no ammo, no skill percent; `swings` passes pct 100) but stay close to warriors, so conservative only.

**G2. Maple Island is reachable from Henesys.** `GOTO_TOWNS` (BotTravel.java:97) takes every `GameConstants.GOTO_TOWNS` value (GameConstants.java:75-76 lists southperry and amherst), so reach has `GOTO:1000000 -> PORTAL:50000` and 1010000 (Maple Road, eligible at lv 1). The Shanks link is one way, so a bot there is stuck until lv 7 + 150 meso. Data rule: no goto target below map id 100,000,000 (Maple Island is continent 0), no list.

**G3. Low-level pool is tiny and the mob-ahead rule is a max, not a share.** `suits` (BotSolo.java:228) drops a map when any spawn entry is above level+min(8, 6+level/4). At lv 1 (limit mob lv 7) the Hill East of Henesys, Forest East of Henesys, Perion West, Kerning construction and 15 more classic maps are excluded by one lv 8-10 mob among many (`diag`: Hill East mobs 2,4,7,8). Using "at most a third of spawn entries above" instead: lv 1 13 -> 16 maps (83 -> 109), lv 15 74 -> 82, lv 25 145 -> 157, lv 40 309 -> 319; levels 3-8 do not change (the `score` / survive gate decides there). So at most ~16 maps / 110 slots exist for a fresh level 1: with 1000 fresh residents ~900 wait in town until the first level-ups (inherent to v84 content, not a filter bug).

**G4. Weight ignores what a map is worth, so the top band sprays over weak maps.** The weight (BotSolo.java:262) is zone-table fit x room x near x taste; `BotTravel.score` (exp per swing) only gates `> 0`. Past a zone's `hi` the fit is `OUTSIDE` 0.05 for every zone (BotZones.java:137-142), so a lv 150 bot's non-classic draws are uniform over ~480 maps with lv 30-90 mobs; only 12 classic maps (cap ~40) hold the real top content. Same effect for mages (no classic list entries at lv 85+ pass `survives`).

**G5. Non-classic maps are re-chosen on every level-up** (BotSolo.java:139-142: staying is only for `BotZones.classic(level, choice)`), so crowds re-shuffle constantly outside the 321-map list.

**G6. Caps.** `cap = spawns/5` clamped 3..12 (BotZones.java:114). 193 of 531 trainable maps sit on the floor 3 (97 maps have under 15 spawns), 22% of capacity. Total capacity is 2.7x the 1000 bots but thin per band: for lv 70+ only 15-220 `rel` slots, and the Leafre/Dragon maps are all cap 3-5. Not wrong, but the top band saturates first (G4 makes it worse).

**G7. Entry filter (owner point 1).** `trainable` plus the graph already drop: PQ / event / job-test / boss mobs, mini dungeons, swim/fly, and every portal whose script is not a pure `warp` (BotTravel.java:405-406, 428-440, so quest and item gated entries are not walked). Among the 531 trainable maps none has `onFirstUserEnter`, `fieldType`, `partyOnly` or `expeditionOnly`; the only map scripts are `explorationPoint` (harmless) and Maple Island's `go50000` / `go1010000`. WZ has no field that marks "quest-only", so nothing more can be filtered by data. Residual candidates to eyeball (plain portals, may be normal): Hidden Street An Empty House 100000002, Someone Else's House 100000005, Pig Park 100000003/4, Authorized Personnel Only 261020401, Sanctuary Entrance I 105090500 (field limit 64). `lvLimit` 15 on Leafre / Ludibrium / Wild Boar maps is unused by the server (no reference in `src/main`).

## Design check: "chooses like a player" (existing vs gap)

| A player asks | Now | Gap |
|---|---|---|
| Worth it for me (exp, drops) | `score` gate only (BotSolo.java:231) | weight by it (fix 3) |
| Empty or crowded | global claims `load()` / `room` (BotSolo.java:183-197, 239); real players' maps skipped (:208) | fine |
| Free spot on arrival | `byPlatform` minus strangers' platforms, no free mob for 45 s -> `solo.leave` -> map avoided 5 min (Bot.java:1687-1703, BotSolo.java:177) | check is slow (45 s); re-choice is global, neighbour only via NEAR_WEIGHT |
| Can I party here | none | add company term (fix 6) |
| Distance | binary: 8x weight within `WALK_LEGS` 3 (BotSolo.java:211-215, 262) | make it continuous |
| Stay until a reason | level-up (classic only), bored 20-40 min (BotSolo.java:32, 138), crowded, losing (Bot.java:1698-1703), supplies (Bot.java:974) | stay rule is classic-only (G5) |

## Fixes, in order (all generic, no per-map lists)

1. **Caster scoring** (G1): in `Fighter.of` / `swings` use the job's real main attack: for magician jobs the magic damage of the basic bolt (`BotFight.Caster` / `MagicSkill`, mad from gear + INT), for others add ammo watk and the main skill percent. Effect: mage pool lv 70-150 from 21-52 to roughly 350-400 maps, capacity 125-340 -> ~1900-2300; thief/bowman +10-20%.
2. **No warp into continent 0** (G2): filter `GOTO_TOWNS` to ids >= 100,000,000 at BotTravel.java:97. Effect: 50000 / 1010000 never chosen from Victoria; lv 1 pool 13 -> 12 real maps.
3. **Weight by worth, not zone table** (G4): in `draw` (BotSolo.java:262) replace `BotZones.training(level, m)` with a score-based weight: map exp per swing (sum, as `score` already gives) divided by (bots there + 1), bounded so a map at 30% of the best still gets drawn. Zones then only serve town choice. Effect: lv 100+ concentrate on the best ~40 maps and fill them to cap before spilling; low bands unchanged because score and fit agree there. Keep the `classic` share only as long as the list is kept.
4. **Mob-ahead by spawn share** (G3): at BotSolo.java:228 reject only when more than a third of spawn entries are above the limit (the survive and kill gates still reject deadly maps). Effect: +3 maps at lv 1, +5-12 maps at lv 15-40.
5. **Stay while still good** (G5): at BotSolo.java:139 stay on a level-up when the map is still `suits` and its score is within ~half of the best choice, not only when classic. Effect: fewer re-shuffles, crowds hold.
6. **Company and smooth distance** (design): `load()` also keeps the bot levels per map; multiply weight by 1 + 0.5 x min(2, bots within 5 levels already there) while room > 0; replace the 3-leg binary `near` with 1/(1 + legs/3) from the `reach(from, boat, false)` path sizes. Effect: similar levels group, neighbours preferred after a "no spot" leave.
7. **Keep as is**: cap floor 3 (lowering to 2 costs ~100 slots), fresh-start overflow (bots with no room do town life until a map frees), Aqua Road (needs swim support in `BotNav`, separate job).

Open question for the owner: the top band (lv 120-200) has no content beyond lv 113 in this WZ; accept that they crowd the Leafre / Dragon maps (cap ~3-5 each), or raise cap there.
