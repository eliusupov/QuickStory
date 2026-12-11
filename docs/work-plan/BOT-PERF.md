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

Cause 2, the long tail (El Nath Snowy Hill 211000200 146, Ant Tunnel III 84, Orbis 20F 82, Ariant 69, Subway 52...): crowds. Reproduced only with 60 bots on one map (25 rows/180 s on 211000200, 0 with 8 bots): bots on the ground tier (plat 147) holding a target on tier 91/67 (BFS says reachable) and not closing 5 px in 5 s. Not a hitbox problem; it is route/camp behaviour on a crowded platform. Move/ nav territory, handed to the pathing agent (`BotStuckProbeTest -Dprobe.maps=211000200 -Dprobe.bots=60 -Dprobe.level=30` reproduces it).

## Level-of-detail scope (not implemented, owner decides)

Idea: FULL fidelity on maps with a real player (and portal-adjacent maps), COARSE statistical sim elsewhere, switch to FULL the moment a player can see the map.

| | FULL (today) | COARSE |
|---|---|---|
| CPU per bot | about 50 us per 16 ms tick live (11-20 us sim) | one update per bot per second advancing kills, exp, mesos, loot, rest, shop trips at rates recorded from FULL runs for that bot, map and level: about 2-5 us per bot-second, about 0.1 us per tick-equivalent (estimate, not measured) |
| 3,000 bots, 10% observed | 150 thread-ms per beat | about 15 + 3 = 18 thread-ms, about 1.3 ms per beat on 14 threads |
| projected max bots (CPU) | about 3,100 | tens of thousands; memory (a Character each), DB saves and map object count bind first |

Risks:
- Transition artefacts: on switch-to-FULL bots must appear at plausible foothold and spawn positions, with mobs, drops and HP/MP consistent with what COARSE credited; a player must never see 40 bots pop in on one foothold, so placement needs spread, and pop-in needs a delay or fade.
- Economy drift: COARSE rates must include potion and ammo use, deaths, repair, shop trips and sell value, or the economy inflates; rates must be re-measured per patch and per level band.
- Every FULL-only effect (KS events, party deals, player-visible chat) must still happen, so interaction with a real player forces FULL for that map first.
- Two sims to keep in step: every FULL behaviour change needs a COARSE rate re-measure.

Equivalence test of progression: run N bots per (job, level band, map) in FULL for M sim hours with `BotSim`, record kills/hour, exp/hour, mesos/hour, potions/hour, deaths/hour; run the same in COARSE; assert each rate within the FULL run's own seed-to-seed spread (measured over 5 seeds), plus a drift test over 24 sim hours on the economy totals (mesos in, mesos sunk, items in, items sunk).

## Handed to other agents

- shop/BotShopData.uses, BotShop.tick, BotItems.defScroll / exists (trade lead).
- move/BotNav.of get-first, `platformAt` primitive key, STUCK cause 2 (pathing agent).
- life/BotHangout cold-start `FITTING` build (spike only).
