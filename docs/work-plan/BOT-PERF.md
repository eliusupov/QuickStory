# Bot tick performance (2026-12-11)

Goal: 3,000 bots online, p95 tick <= 16 ms, nothing client-derived changed (attack timing, physics, cadence, reactions).
Method: `BotPerfSimTest` (headless, real WZ maps and Characters, live-shaped mix 39% fields / 19% towns / 17% FM / 22% FM rooms, one thread, C2) plus JFR on JDK 21 (`jfr` after the `MEASURE_START` line). Live numbers: `bot_event` kind 41 (PERF).

## Where the time goes

Live (kind 41, 2,300 bots): 946 ms of Bot.tick wall per bot per 5 min = about 50 us per bot-tick = about 7 of 14 pool threads busy on average. Fields 1561 ms, towns 705, FM 456. Worst single tick per bot averages 26 ms (GC, lock waits, first-visit route builds). tickAll runs ONE job per map, so the biggest map is the critical path: FM 910000000 (388 bots) is 9.4 ms of one thread per beat.

The "tick over budget" log timed only job submission (`wait=false`). It now times fire-to-last-job-end per beat and logs p95/mean/max, skipped map beats, biggest map and worst bot once a minute when p95 > 16 ms.

Sim hotspots, % of `Bot.step` (600 bots, 211 hunting, C2). Sim cost is 11-20 us CPU per bot-tick; live is 50 us, so live carries 2-4x contention the one-thread sim cannot show (CHM bin locks, fair inventory locks, GC, cache misses).

| hotspot | % | owner / state |
|---|---|---|
| BotEngage.tick (swing, fight, move) | 32 | fight/, mine |
| BotShop.tick | 19 | shop/, trade lead |
| BotHeal.drink (potion scan via 96 `getItem` locks; `fought()` getAllMonsters + platformAt) | 17 | fight/, scan fixed, `fought()` open |
| BotTarget.target (+ `claimed` O(mobs x bots)) | 15 | fight/, `claimed` fixed |
| BotShopData.uses -> Inventory.getItem (fair lock x 96 per tick) | 13.5 | shop/, trade lead |
| BotNav.of (`computeIfAbsent` bin lock, about 20 per bot-tick) | 9.4 | move/, pathing agent |
| BotNav.platformAt (boxed Long cache key) | 5.9 | move/, pathing agent |
| BotItems.exists -> defScroll -> getEquipStats | 5-7 | shop/, trade lead |
| BotMegaphone.tick (`computeIfAbsent` per tick) | 3.9 | fixed |
| BotAmmo.bag, BotBuff.nextBuff (loops all skills per tick) | 3.1 each | bag fixed, nextBuff open |
| BotHangout.ads/pick cold-start `FITTING` build | spike only | life/, other agent |
| Packets | 0.1 | not a target: `BotClient.sendPacket` is a no-op, building is cheap |

## Fixes landed (all behaviour-identical: same inputs, same results, fewer locks or scans)

1. `BotRoster.tickAll`: jobs sorted dearest map first (EWMA of each map's measured ns, LPT order) so the big map starts at t=0 instead of queueing behind small ones. Per-map job semantics unchanged (one thread per map, `GROUP`, `ticking` CAS). Real tick timing and p95 log.
2. `BotCache.get`: get-first before `computeIfAbsent`; a hit takes no bin lock. Applied to the per-tick WZ caches in fight/BotFight, BotHit, BotTiming, BotHazard, BotFarm, BotMagic, BotRanged, BotMobs, BotKeydown, physics/BotPhysics, life/BotMegaphone. Expected: removes cross-thread bin-lock contention on every bot-tick.
3. `Inventory.bySlot()`: one lock pass instead of one per slot. `BotHeal.drink` and `BotAmmo.bag` use it (96 fair-lock acquires per bot-tick down to 1).
4. `BotTarget.claimed`: the other bots' targets are read once per bot-step into a set (nobody else moves during one bot's step) instead of a scan of the whole group per candidate mob. Cost per bot-step from O(mobs x bots) to O(bots). Same predicate.
5. `BotTarget` hopeless hanging mobs (STUCK, below).
6. `BotNav.platformAt`: the boxed `Long`/`Integer` ConcurrentHashMap is a direct-mapped `AtomicLongArray` (x, y and the answer packed in one long): no lock, no allocation, same answer as `lookupPlatform` (`BotPlatformAtCacheTest`, 20k random points x 3 rounds, plus out-of-range coordinates).
7. Ice slide (STUCK cause 2, below): `BotBody.approach` brakes with the floor's real friction.

Equivalence tests (`BotCacheTest`, `BotClaimSimTest`, `BotRosterTickTest`): `BotCache.get` matches `computeIfAbsent`; `bySlot` equals `getItem` for every slot; the cached claim set equals the old scan over 200 random group states; every bot gets exactly one step per `tickAll` and the ring and per-map cost record. 37 tests green in one maven run with the existing BotAmmo, BotHit, BotTargetDamaging, BotCpu and ranged spacing tests.

A same-seed whole-sim checksum is NOT a usable gate: the sim is non-deterministic across identical runs (`tools.Randomizer` is an unseeded static, `ThreadLocalRandom` in BotPackets), so the unit-level checks above are the equivalence evidence.

## Measured before and after

One-thread sim, 300 bots, 3 alternated runs each: before 18.0 / 20.2 / 15.7 us per bot-tick (mean 18.0), after 19.7 / 15.7 / 21.6 (mean 19.0). Within noise (+-25% from other builds on the CPU). Honest result: the sim cannot show these gains because it has no thread contention; fixes 2-3 target exactly that. The 1,000-bot figure is 18-19 ms CPU per beat (sim), about 50 ms live-measured.

## Projection

Pool = 14 threads x 16 ms = 224 thread-ms per beat. At live 50 us per bot-tick: 4,480 bots at 100% pool use, about 3,100 at 70% (headroom for GC, game threads, spikes). So 3,000 is at the edge on average and NOT safe on the critical path: one map at 50 us per bot caps at 320 bots per 16 ms, at the FM rate of 24 us at 660 bots. Crowded FM at 3,000 total (about 600 on FM 910000000) is 14.5 ms on one thread, which is the binding limit, not the thread count.

To reach 3,000 with room:
- Land the open fixes in other agents' files: BotNav.of get-first and `platformAt` primitive key (about 15% of Bot.step), BotShopData.uses single pass or cache (13.5%), defScroll cache (5-7%). Together about 30% of Bot.step = 50 us down to about 35 us, 3,000 bots at about 47% pool use.
- Split a big map across threads. Not done: BotDeal FSM mutates the partner, and mob drive is shared per map; both assume one thread per map. Safe subset for later: maps with no mobs and no active deal (FM, towns) can split into bot slices with the deal partners kept on one slice.
- BotHeal.fought (getAllMonsters copy + platformAt per tick) and BotBuff.nextBuff are still per-tick scans (about 10% and 3%): cache per mob-count/skill-change.

## STUCK (E3)

Live, last hour of rows: 3,194 STUCK, 779 bots; 2,994 (94%) are the 5 s BotTarget drop, the rest dry/20 s follow. No off-platform rows (d is never -1).

Cause 1, 32% of rows: hanging mobs. Trixter (2230103, maps 22102xx/22103xx) has `lt/rb` y -183..-154, its body floats 154 px above its feet, past the jump apex, so no swing ever reaches it; the bot stands under it 5 s, drops it for 30 s, the mob respawns with a new oid and he does it again (6 rows per bot per 3 min in sim). 40 of 1,022 mob types hang that high. Fix: after the 5 s drop, a mob whose `BotHit.liftPx` > jump apex, same platform, within CLOSE_PX, is dropped for the rest of the map for that bot (no number invented: apex from `BotPhysics`, reach from Mob.wz). Sim, 4 bots 150 s on 221023700: 3 rows, was about 12 (8 bots 180 s: 48 rows). Expected live drop: about 85% of the 32%, so about 27% of all STUCK. Test: `BotStuckProbeTest.hangingMobCostsOneStuckPerBot`.

Cause 2, the long tail (El Nath Snowy Hill 211000200 146 rows, others): ice. Map.wz `info/fs` = 0.2 makes the floor slippery, the engine's coast deceleration is about 80 px/s2 there against `BRAKE_PX_S2` = 800, and `BotBody.approach` released the walk key as if it stopped within 8 px of a rope or takeoff. Bots overshot by 20+ px, turned back, overshot again for 2-5 s, and the 5 s target drop fired. Traced tick by tick in `BotStuckProbeTest` (60 bots on 211000200: coast -95 to -83 px/s over 3 samples with no key). Fix: `BotPhysics.brakePxS2()` returns the engine's own measured coast on a flat floor of the map's friction (cached per friction), `approach` uses it. `BotBrakeTest` fails before (overshoot 24 px at fs 0.2, limit ARRIVE = 8) and passes after. Sim, 60 bots 180 s on 211000200: STUCK rows 17-25 before, 0 after, kills 746 before, 790 after. Other `fs` maps get the same fix.

Combined projection: cause 1 about 27% of rows, cause 2 about 5-10% (ice maps; the rest of the tail was not reproduced in the sim and may be other causes). Re-count `bot_event` kind 5 on live after a day.

## Free Market idle bots

Sim of what a crowded FM costs (`BotFmPerfSimTest`: residents with an open stall in the rooms, residents loitering in the entrance, 200-600 bots, C2, steady state): stalled 2.3 us per bot-tick, loitering 3.5 us. No growth with the crowd (200 and 600 bots the same). Live shows 24 us wall per FM bot-tick, so about 7x of the live figure is not in the per-bot logic: it is the same code run 14 threads wide on a 16-thread CPU (SMT siblings, GC, game threads) plus the dearest map starting late; the first is not fixable in code, the second is what LPT ordering and the new tick log address. Steady-state FM bots are already near-free in code, so nothing more was cut there: an idle-bot cadence cut would save under 1 ms of thread time per beat for 500 stalls (under 0.5% of the pool) and changes reaction timing, so it is not worth its risk. The shared pre-layers (BotShop.tick, BotHeal.drink, BotWorld.tick) are the only visible cost and are in the table above.

## Level-of-detail plan (phased; owner decides each step)

Live CPU split (kind 41, bots x ms per 5 min): fields 898 x 1561 = 1.40M (64%), towns 448 x 705 = 0.32M (14%), FM entrance + rooms 901 x 454 = 0.41M (19%). So LOD pays on hunting maps; idle FM and town bots are already cheap per bot.

| phase | what | CPU gain | risk |
|---|---|---|---|
| 0 (landed) | lossless: lock-free caches, one-pass scans, per-step claim set, LPT roster, ice brake, real tick log | 10-30% of Bot.step live (contention), none visible in the one-thread sim | none: same results |
| 1 | `observed(map)` flag, computed once per beat: a real player on the map, or on a map one portal away. No behaviour change; every later phase reads it. Plus the check that proves nothing is skipped: counters of ticks run per observed state | none by itself | none |
| 2 | Stalled / sitting / AFK bots on unobserved maps tick every 4th beat (their state is static; a trade request or chat wakes them to full cadence the same beat). Measured gain: under 0.5% of the pool for 500 stalls (sim 2.3 us each) | negligible | reaction latency up to 64 ms on the first trade message; not worth it |
| 3 | Hunters on unobserved maps: coarse sim, one update per bot per second, kills / exp / mesos / drops / potion use / deaths at rates recorded from FULL runs per (job, level band, map). 0.1 us per tick-equivalent against 50 | up to 60% of all bot CPU | transition and economy drift, below |

Phase 1 is not implemented: it has no gain on its own and its only value is as the switch for phase 3, so it lands with phase 3. Phase 2 is measured above and rejected. The equivalence gate from the brief (kills, exp, mesos per hour inside the FULL seed spread) only makes sense for phase 3; it needs a COARSE model that does not exist yet, so nothing was switched on.

Phase 3 projected capacity: 3,000 bots, 10% on observed maps: 300 x 50 us + 2,700 x 0.1 us = 15 ms thread time per beat, about 1.1 ms on 14 threads. Max bots then bound by memory (a Character each), DB saves and map object count, not CPU: tens of thousands.

Phase 3 risks:
- Transition: on a player's arrival COARSE bots become FULL at plausible foothold and spawn positions, mobs alive and killed in proportion to what was credited, HP/MP and potions consistent, never 40 bots on one foothold; spread them and let them walk in, no pop-in.
- Economy drift: COARSE rates must include potions, ammo, repairs, deaths, shop trips and drop value, or mesos and items inflate. Re-measure per patch and per level band.
- Interactions (KS, party, trade, chat to a real player) force FULL for that map before they happen.
- Two models to keep in step: every FULL behaviour change needs a rate re-measure.

Equivalence test for phase 3: `BotSim` FULL runs per (job, level band, map), 5 seeds, M sim hours: kills, exp, mesos, potions, deaths per hour, mean and seed-to-seed spread. COARSE must land inside the FULL spread on every rate. A 24 sim-hour economy drift test: mesos in and sunk, items in and sunk, FULL versus COARSE within the same spread. A transition test: switch a COARSE map to FULL and assert bot positions are on footholds, spread, and mobs alive.

## Live profile (old jar, 2,300 bots, 5 min JFR)

The process burns about 7.5 cores in the 14 bot-tick threads (about 52 us per bot-tick); the FM sim says 2-4 us, so the gap is what the sim does not have. Layers (share of bot-tick samples): BotShop.tick 18, BotTrip.tick 18, BotEngage.tick 15.5, BotHeal.drink 12.4, BotMove.drive 11, BotWorld.tick 6, BotHurt.touch 4.7. Allocation is about 1.2 GB/s (Integer/Long boxing 33%), G1 young GC every 0.9 s at 8-12 ms, under 1% of wall time but each pause stalls every tick thread.

Gap causes found: (1) the sim keeps players out of `MapleMap.mapobjects`, live they are in it, so every `movePlayer` copied the whole map (600 players plus the shops) and scanned it again; fixed below. (2) The jar predates the platformAt, BotNav.of and USE-scan fixes (about 15% of samples). (3) Per-bot data is cold in cache at 2,300 bots (HashMap and lock hops), which a 300-bot sim hides.

Landed: `MapleMap.movePlayer` no longer copies the map (one membership pass under the read lock, ranged scan by type mask, no list when nothing is in range): 2x at 1,000 objects in C1, same visible set (BotMovePlayerEquivTest). `getMapObjectsInRange/Rect/Box` test types by bit mask instead of `List.contains`. `ItemConstants.getInventoryType`, `isUntradeableRestricted`, `isPickupRestricted` do one get instead of containsKey + get.

Not done, owners: fight/ (BotHeal.drink, BotLoot.nearestLoot, BotHurt.touch, BotTarget.farmable, `getCharacterById` scans the player list per drop); shop/ (`BotShopData.uses` rebuilt every tick, `BotShop.equips` Long boxing, `BotWorth.tracks` stream, `BotGear.score`); `BotTravelMap.route` builds a boxed list key per call.

## Fight-path round (fight/ only, sim 600 bots, JFR, us per bot-tick)

Same decisions on the same inputs; `BotFightPerfEquivSimTest` keeps the old algorithm as an oracle and compares on random states.

| hotspot | before | after | fix |
|---|---|---|---|
| Bot.step | 12.4 / 9.9 | 9.6 / 7.5-7.9 | all below |
| BotEngage.tick | 4.9 / 4.0 | 3.4 / 2.9 | |
| BotTarget.target | 1.8 / 1.3 | 1.2 | `BotMobSnap`: one `getAllMonsters` copy per map per ms per thread (key: map, BotClock ms, spawned counter) with lazy per-mob platform and bounds memo; `inBox` over it instead of `getMapObjectsInRect`; claims as an int array |
| BotEngage.swing | 1.8 | 1.0-1.1 | `BotTiming` keys as records, action-code HashMap, zero-roll move memo; `BotRanged`/`BotMagic` keys without string concat |
| BotHeal.drink | 1.5 / 1.3 | 0.9-1.0 | threat scan over the snapshot, defenses only when a threat exists, hp/mp read once, regen skips the skill read until the timer is due (`BotRegen.hpDue`), no `curable` when no disease, no packet array when nothing regenerates |
| BotHurt.touch | 0.5 / 0.3 | 0.3 | snapshot instead of a copy |
| BotLoot.nearestLoot | 7.5-8.5 us per call (40 drops, one bot, microbench) | 1.5-2.0 us | `BotItemSnap`: drop list per map per ms (key adds `getDroppedItemCount`), no scan on an empty map, owner-is-human memo per drop, geometry and cost tested before the pure predicates |

Equivalence tests: `BotFightPerfEquivSimTest` (snapshot/inBox/threat scan, action codes, zero-roll move grid, loot pick vs old scan with player, bot and null owners, regen due). Sim wall clock is noisy (other agents); the table is from JFR sample counts, two runs each.

Not done in fight/: `BotAmmo.bag` Inventory lock (needs an inventory change signal), `farmable` `damagedByOtherThan` lock (Monster internals), `getSkills()` copies in `BotMelee.swing` / `BotBuff.nextBuff` (need a skill-version counter on Character).

## Spikes (live JFR 2, 240 s, 2,300 bots, new jar)

Bot-tick threads used about 2.2 cores (7.5 before the perf work); the long beats are not CPU in the bot code. Causes by time lost on tick threads: (1) BotRouteLearn save on the tick thread, 24.8 s of socket reads, up to 770 ms each, with all 14 threads able to block at once, so queued map jobs never start and their beats are counted as skipped (the 154 s stall under disk saturation); fixed by moving it to a background thread. (2) The roster lock `Bot.class`: `changeChannel` took it even when the bot is already on the channel (always, with one channel), 5.3 s of waits in total, because tickAll and any bot spawn hold it; now a same-channel call returns before the lock. (3) `BotData.set` was a static synchronized DB write on the tick thread, and the first `row()` read ran inside `spawn`'s lock; the write now goes to one ordered writer when called from a tick thread (reads see the cache at once, `drain()` at halt), and the row is read at spawn before the lock. (4) First visit of a map builds its nav graph on the tick (one 1.8 s wait), WZ item data is parsed on first use (80 ms), BotRelation.ensure and BotLearn.flush hit the DB from ticks (shop/ and brain/ owners). (5) The machine was at 100% in 17% of the seconds with the server holding 18% of it: test forks of other agents starve the server.

The tick line now prints the biggest map's job time, to answer whether the FM job is longer than a beat.

Follow-up: BotRelation.get gives a tick thread NONE until the background read is in (changes still read the stored row); BotLearn.flush goes through the ordered bot_data writer (shutdown waits for it); BotMapLearn.save already goes through BotData. BotWarm builds the nav graph of the 593 walkable maps with mobs or @goto towns on a low-priority thread, and parses the item properties a pickup and a shop read, at server start. A tick that finds its map unbuilt asks the nav thread and stands still until it is ready. Heap of a graph: 138 KiB (12 platforms), 0.9 MB (159), 1.3 MB (93), so about 100-450 MB for all 593 (measured on 3 maps, extrapolated). A test-env build (C1) takes seconds to a minute per map; live (C2) 1-2 s.

## Handed to other agents

- shop/BotShopData.uses, BotShop.tick, BotItems.defScroll / exists (trade lead).
- BotNav.of get-first landed (1f27ae9bc); USE scan and defScroll cache landed (660de2971).
- life/BotHangout cold-start `FITTING` build (spike only).
- shop/BotSupply.curable: EnumSet plus 5 `hasDisease` locks per drink tick for a sick bot; and `junk` was 54% of `nearestLoot` per candidate (`getNumFreeSlot` + `BotValue.fate`).
- Character: a skills-version counter would let `BotBuff.nextBuff` and the `BotMelee.swing` skill loops cache.
- move/BotMove:257 `getAllMonsters` per tick: use `BotMobSnap.of(map)` (package-private in fight/; widen if wanted).

## "CPU spikes to 60-80%" (live, 2,300 bots, 2026-12-12): a Windows accounting artifact, plus one real GC burst

Measured: JFR 10 min (`profile`), 130 thread dumps, and `QueryProcessCycleTime` against `GetProcessTimes` once a second for 75 s.

- The spikes are not real. Windows charges thread time per 15.6 ms clock interrupt, and the 16 ms beat wakes all 14 `bot-tick` threads on that same interrupt for about 3 ms of work. When the burst straddles the interrupt every thread is charged a whole tick (12-13 "cores"), otherwise nothing. So `Get-Counter % Processor Time`, `Get-Process` CPU, JFR `jdk.CPULoad` and the `cpu=` of `Thread.print` read 0-1% and 60-80% in neighbouring seconds. Cycle time (exact) in the same seconds: 2.7-5.5 cores, steady (17-34% of 16). JFR `ThreadPark` agrees: every tick thread parks 11-13 ms of every 16, second after second. Measure this server with cycle time (Task Manager's Processes tab, or `QueryProcessCycleTime`), never with tick-sampled counters.
- Real, and the only periodic burst: G1 runs a concurrent mark cycle every 3 s (61 in 190 s, 480 ms each on up to 3 threads, about 1.5 cores while it runs: the 3.0 / 4.6 / 3.0 sawtooth in the cycle numbers). Cause: the heap sits at 1,920 MB committed (`-Xmx8g`, no `-Xms`), old gen is 830 MB live, and G1 starts marking at 45% of the committed heap = 864 MB, so it is always over the line. Fix is a launch flag, at the next restart: `-Xms6g` in `launch.bat` (mark threshold 2.7 GB; eden grows too, so young collections drop from one per 1.1 s to about one per 3-4 s). Machine has 32 GB, 13 GB free.
- Allocation is 0.9 GB/s, 93% from `Bot.tick`, and flat: Integer boxing 25% (map keys by oid / mob id), `Point` copies from `getPosition` 9.5%, no single site over 3.2% (`BotMobSnap.platformOf`), top 70 call chains = 50%. Young pauses cost 1.7 s of 190 s (median 6 ms). Not worth per-site edits for GC's sake once `-Xms` is set.
- `JFR.start` itself costs a real burst: about 10 s of C2 recompiles at 6 cores and one minute's tick line of p95 32 ms, max 693 ms, 43,819 skipped map beats.
- "Map beats skipped" (4-8 thousand a minute) is the timer, not load: a wake that lands one interrupt late fires two beats back to back and the second finds the map jobs still running. Under 0.3% of map beats.
- Rechecked later (2,300 bots): tick p95 7 ms of the 16 ms budget, G1 young GC about 40 ms every 2.5 s. Spikes of 60-85% for a few seconds are this accounting artifact, not a regression.
- No stall found: timer workers idle in 493 of 507 samples, nobody waits on the `Bot.class` lock, saves run about 45 a minute, spread.

Capacity: 3,000 bots is 1.3x of a steady 3.5 cores = about 4.6 of 16, beat p95 6-8 ms going to about 10 of 16.

Shop-list cost (`BotBrowse.wantedRoom`): one shared list of real players' shops, rebuilt at most every 10 s (one pass over the 22 FM rooms of one channel, shared by all bots); each bot's check reads only 3 sampled shops, so a check costs the same with 1 or 100 player shops.

## Timer threads, map choice, swim cache (2026-12-13, live, 3,000 bots, d9bee33dd)

Live JFR before: 27% of CPU samples sat on the 4 timer threads, not in bot logic. Landed, all same-result:
- `BotRoster.all()`: a roster array rebuilt only when the registry changes; the beat and `onOwnerHit` no longer walk the map (`onOwnerHit` asks the hitter's party members plus bots whose stored leader he is).
- Bot buff / disease / cooldown expiry runs on the bot's own tick every 1.5 s (`Bot.step`) instead of 3 timer tasks per bot: 9,000 fewer tasks in the server timer queue (`siftDown` 273 samples to 7).
- `BotOrders.open`: purge stops at the first live order (board is oldest first); answers shared per clock reading per map until the board changes.
- `BotSolo`: one bot count per choice (`loads()`), farm-item lookup once per mob per choice (`Market.memo()`); `BotSoloLoadEquivSimTest`.
- `BotSwim.dist`: int arrays instead of `Map<Integer, Integer>` per goal. This was 9.0M `HashMap$Node` (290 MB) plus as many boxed Integers; now 1.6M nodes in the whole heap.

Measured after (same roster, same flags): tick p95 7-8 ms to 6, mean 5-6 to 4-5, worst beat 55-225 ms to 26-47, skipped map beats 24k a minute to 7-10k. G1 pauses in 90 s: 1.33 s total, median 40 ms, to 0.41 s, median 13 ms (the swim maps were most of the live set G1 copied). Timer-thread samples in 90 s: 880 to 404. Process CPU by cycle time: 3.9 of 16 cores (no cycle-time reading of the old jar at 3,000 bots; the 2,300-bot figure above was 3.5).

What is left is 95% inside `Bot.tick`: BotEngage 28%, BotTarget 12%, BotHeal.drink 11% (`fought` 7.4%), BotMove.drive 11%, BotShop.tick 9%. Leaves: HashMap/CHM gets 14.5%, lock release (`Monster` lock, `Character.getParty`) 5.6%, `getAllMonsters` copies 4.2%. ZGC was considered for the 40 ms pauses and is not needed now (13 ms is under a beat).

## Locks and scans per tick (2026-12-13, live, 3,000 bots, 6f0abc9c1)

Landed, same-result: `MapleMap.monsters()` (read-only monster list kept until a map object is added or removed; used by BotMobSnap, BotTrip.meet, BotDeal), `Character.getParty` without the lock (volatile field), `Monster.damagedByOtherThan` over a volatile id array, `BotNav.floorGap` direct-mapped cache (as `platformAt`), `BotHeal.drink` returns at full HP and MP and reads a defense only against an attack above 0, `BotPath.route` fetches the map's learned rows once. Tests: `BotLosslessCpuEquivSimTest`, `BotFloorGapCacheTest`.

Measured: process CPU by cycle time 3.9 to 3.4 of 16 cores (one 90 s window each, so about +-0.3); tick p95 5-6 ms, mean 4, worst 27-29. No ERROR lines after the restart.

Skipped as not provably identical: `BotMobs.tick` / `drive` lookups (set order feeds the shared rng), `BotWorld.tick` and `BotMegaphone.tick` (one lookup per tick, needs a per-bot field), `movePlayer` visibility reads (shared with real players). Flaky on the previous build too, not from this work: `BotBeginnerShopHoldSimTest` (3 of 8 runs fail).

## Freezes (2026-12-20, live, 4,550 bots)

- Every start: `BotPace.load` read 200k LEVEL rows of `bot_event` (8.8 GB, 132M rows) on the first bot tick that asked, 11-43 s (perf schema: 68 runs, max 42.8 s), and every bot asking waited on it: the first tick line's `max 20-43 s`. Now read on its own thread; until it is in, the pace is unknown (`hoursTo` infinite, a level-up is not merged).
- `Bot.class` (the roster lock every beat takes) was held over DB work: `Bot.stop` -> `forceDisconnect` (a full character save) and `spawn` -> `BotSeed.clean` (a shop/drop query, ~250 ms). Live dumps caught `tickAll` BLOCKED behind both; a MySQL write stall (INSERTs up to 26-35 s recorded) froze every bot that long. Now the save runs after the lock, the query is read once before it, and `BotCreate` saves a new resident after the lock.
- Whole-server 26 s silence 2026-12-18 07:24: ad-hoc `bot_event` scans (48 s, 105 s; up to 17 min other days) starved MySQL. Do not scan `bot_event` on the live DB while the server runs.
- Follow-up: changeSet `bot-event-kind-cover-1` makes `idx_bot_event_kind` cover BotPace's read (11-43 s to 0.3 s; 4 min build). Server connections run with `sql_log_bin = 0` (no consumer; 75 GB of binlog in 30 days, most of a save's COMMIT) and `useLocalSessionState` (no read-only check round trip per statement).

## Slow beat on unwatched maps (2027-01-02)

The step itself is flat (no function over 15%), so the win is stepping less often where nobody looks.

- `BotRoster.tickAll`: a map with a real player on it (more characters than bots, `watched`) steps every 16 ms beat as before. Any other map steps every 6th beat (`SLOW_BEATS`, 96 ms), the maps spread over the beats by id. A player walking in puts the map back on every beat from the next one; nothing is switched, the same code runs on the same clock.
- Why it holds: physics still runs in the client's 30 ms steps inside one bot step, and a hop's keys are re-read every physics step (`BotBody.steer`). Two places held one key for the whole step and rocked at 96 ms: a plain walk to a spot (`BotMove.walk`, now steered per physics step and let go at the spot) and the run-up to a rope on his own floor (`BotRoute.hang`). `BotSwim`'s pause check and `BotLpqReach`'s first hop step follow the long step too.
- `BotBuff.tick` looks for a buff to cast every 300 ms, not every step (it was 13-17% of a step).
- Measured (`BotPerfSimTest` main, `-Dperf.stay=true -Dperf.step=16|96`, 600 bots, 39% hunting, one thread): 378 us of CPU per bot per second before, 304 at the 16 ms beat now, 78 at the 96 ms beat: 4.8x for an unwatched bot. Net of the sim's own map graph builds (JFR share): 343 to 52, 6.6x. Kills per hunting bot: 18.4 a minute to 17.7 (3-4% lower: each swing starts up to a step later).
- Checks: the whole bot suite run with every sim at a 96 ms step: 1968 tests, the only failures are the 7 that measure what a viewer sees (packet gaps, throw timing in a jump, px per tick, a seated pose), which a watched map never gets. `BotFluidMoveTest` now runs at the slow step (same missed hops at 50, 64, 96 and 128 ms), `BotEosTowerSimTest.theRopeJumpIsTakenAtTheSlowBeat`, `BotRosterTickTest.aMapWithNoPlayerStepsEverySixthBeat`.
- Live, first restart (2,500 bots): no gain, 3.5 cores by cycle time. A read-only probe showed 353 of 476 map groups (2,202 bots) counted as watched: a group is one map id, and bots spread a map over the 5 channels, which the check took for "between two maps". `watched` now counts characters against bots per map instance (`BotRosterTickTest`, bot 4 on a second channel). Live after this fix (2,500 bots, cycle time per thread, 60 s): process 3.52 to 1.15 cores, `bot-tick` 3.31 to 0.99; kind 41 tick time per bot per 5 min 460-590 ms to 133-150; skipped map beats 25-46 thousand a minute to under 10.
- Live JFR samples are phase-locked to the beat (timer threads 3,423 samples against 637 for `bot-tick`, which cycle time puts at 0.09 against 0.99 cores): use cycle time for totals and kind 41 for per-bot time. What both agree on: the once-a-minute shop check is the dearest single tick (worst tick per bot 9-14 ms of about 140 ms per 5 min). `BotSupply.sellDue` now values the bag (`sellList`, a scroll plan per bot) only when a tab is tight with nothing plainly least, or he is short of mesos: same answer, not measured live yet.
