# Bot route failures

Source: `BotRouteSweepTest` (`@Tag("sim")`, `./mvnw -o test -Dtest=BotRouteSweepTest`, grep `[route-fail]`). 29 maps, 30 seeded random reachable platform pairs each (target width >= 60, source >= 40), bot placed on a random spot of the source platform, driven by `BotRoute.toward` / `busy` exactly like `Bot.go` (replan every grounded tick), 30 s sim, pass = standing on a foothold of the target platform. Each failure is re-run from 2 other start x; failing in 2 or 3 of 3 = real, 1 of 3 = fluke.

Result (first round, historical): 431 / 867 pass (50%). 436 failed, 24 flukes dropped, 412 real. Each real failure is counted once under its primary cause below (many rows also carry a second cause).

Root pattern behind most causes: a "platform" is a connected foothold chain walls included, and edges / `step()` are keyed by x only. One platform id can span several tiers (steps, 35-300 px walls) and several y at the same x.

| # | cause | rows |
|---|---|---|
| 1 | `platformAt` names a ledge up to 30 px above the feet | 148 |
| 2 | DROP edge spans >= 600 px, client down-jump is disabled | 71 |
| 3 | walker blocked by a 34-35 px wall inside its own platform, never jumps | 59 |
| 4 | walking to a takeoff, falls off a tier edge (unplanned fall) | 29 |
| 5 | edge executed from another tier than it was built for | 26 |
| 6 | rope / ladder bottom is out of jump reach from the tier the bot stands on | 17 |
| 7 | dead end: wrong landing / fall ends on a platform with no way back | 36 |
| 8 | JUMP / DROP lands on the tip column of the target and overshoots or misses | ~20 |
| 9 | unexplained | ~5 |

## 1. platformAt misidentifies the platform (148)
`BotNav.platformAt` (BotNav.java:270) probes `findBelow(x, y - 30)`, so any foothold within 30 px above the feet wins. Bot standing on the lower ground believes it is on the stair / ledge above, plans an edge from the wrong platform, presses DOWN on plain ground ("never left"), or after a landing on the true target `platformAt` still says another id (counted as a miss, replans from the wrong id).
- 100000000: bot at (488,274) on ground fh131 (plat 238), fh122 (y257, stair, plat 123) is 17 px above. Plan `DROP 123->238 x491 land 491,274` forever, "never left platform" (5 rows). Stair walls fh117/119/121/123 at x425..492, steps 24 px.
- 102010000: ledges fh143 (y1700, plat 145) / fh147 (y1725, plat 148) / fh149 (y1761, plat 149) 25-37 px apart. `JUMP 149->148 x-732 land -772,1727` lands correctly on fh147 but `platformAt` says 145, miss x19/20.
- 105040301: `DROP 30->25 x38 land 38,1995`: bot is already on plat 25 (fh16/17, y1995), `platformAt` says 30, it down-jumps off plat 25 to plat 97 (y2295), x4/4.
Fix: resolve the platform from the foothold the body stands on (`phys.foothold()` -> platformOf) when grounded, not from a y-30 probe.

## 2. DROP of 600 px or more never leaves (71)
`BotPhysics.java:668` enables down-jump only when the foothold below is `< 600` px away. `BotBody.keys` DROP presses DOWN/DOWN+JUMP at the takeoff forever. `BotNav.addMoves` emits DROP for any depth.
- 100040100 `DROP 24->280 x760 land 760,247`: from y-442, dy 689.
- 105040302 `DROP 90->104 x445 land 445,1695`: from y1095, dy 600 exactly (fails).
- 103020000 `DROP 193->77 x2650 land 2650,575`: from y-25, dy 600.
Fix: no DROP edge with dy >= 600 via down-jump (walk off an end instead, or route through ropes).

## 3. Walker blocked by a low wall inside a platform (59)
Steps of 34-35 px (vertical wall footholds) are part of the platform id; `BotBody.keys` only holds LEFT/RIGHT toward the takeoff, never jumps over the wall (apex is 79 px). No same-platform edge exists. Bot presses into the wall for 30 s.
- 100000000 plat 238: wall fh147 x938 y300..334 (height 34). Bot at (938,334) never reaches `JUMP 238->257 x80`.
- 100010000 plat 35: wall fh32 x186 y390..425 (35). Bot stuck at (186,425) for `JUMP 35->116 x965`.
- 100020000 plat 94: walls fh61 x39 and fh103 x1041 y240..275 (35). `LADDER 94->37 x-125` / `x1118` never left.
Fix: when blocked by a wall <= ~70 px tall in the direction of travel, jump (hold JUMP + direction), in `BotBody.keys` walk branches.

## 4. Unplanned fall while walking to the takeoff (29)
Same tier problem: bot walks toward the edge x along one tier, reaches the tier's end and falls to the next, never "intended". `BotRoute.busy` then reads the stale `plan`.
- 100020000 `LADDER 94->37 x1118` (rope y67..207): bot walking right on the y215 tier falls off at x846 to the y275 tier (fh108), lands (883,275). 
- 102000000 `ROPE 260->182 x2260 land 2260,885`: falls at x1910,y814 to y1244.
- 101000000 `DROP 885->825 x953`: falls at x218,y-1922.
Fix: tiers need their own platform ids (split the chain at walls), or `step()` must pick edges whose source y matches the body y.

## 5. Edge executed from another tier than built (26)
Edges carry x but no source y; `BotNav.step` (BotNav.java:310) picks the nearest x on the whole platform id.
- 105070001 `DROP 873->761 x1881 land 1881,-250`: plat 873 spans y-306 (fh777) to y+121 (fh794..796) at x1881. Bot takes off at y122, falls to plat 834 (fh829 y328), x8/8.
- 102020000 `JUMP 158->88 x607 land 587,1537`: plat 158 tiers y1965 / y1905 / y1605 joined by walls (fh153, fh156/159 at x517, fh90..155 at x607 up to 300 px). Edge built at y1605, bot is at (517,1965), 60 px wall at x517 blocks it.
- 103000000 `JUMP 201->194 x478 land 458,-486`: takeoff y-394, target 92 above, apex 79.
Fix: store source y in Edge, filter by y in `step`.

## 6. Rope / ladder bottom out of reach (17)
Rope edge is generated against the platform id, but the bot may stand on a lower tier of that id. Bottom hangs more than 79 px above its feet, `UP` in the air never grabs.
- 103000101 `LADDER 244->73 x778` (rope y15..176): bot on fh150 y323 (plat 244 also holds fh215 y198). Bottom is 147 px above, never grabs x21/22. Same for x1626 (`LADDER 244->88`), x2714.
- 101000000 `ROPE 404->1004 x-772` (rope y-2822..-2507): bot on fh403 y-2374 (also fh543 y-2486 on plat 404). 133 px, x31/32.
Fix: same tier fix as 4/5, or add a jump-up edge between tiers.

## 7. Dead ends (36)
Graph is directed; DROP-only platforms have no way up, or the bot lands off the graph.
- 102010000 plat 51 (y2055, x-1328..2318): 0 out-edges. "no route from platform 51" x9 rows (bot at 298,2066 / 983,2055 / -686,2055).
- 100040100 plat 265 (y612, x-39..91): after wrong DROP 193->280 landing, no route to target.
- 101010000 start spots with `platformAt = -1` (-427,2259; 497,2500 below the last foothold): 2 rows, likely spot / physics artifact.
Fix: add up-edges (rope or jump) to bottom floors, or return-to-spawn fallback in `Bot.go` when `toward` returns -1.

## 8. Edge ends on the tip column of the target (~20)
`BotNav.addMoves` samples landing x down to the last column of the target (`x+dx` steps of 20 px, DROP at x = lo / hi). Bot keeps ~125 px/s in the air and `BotBody.keys` air branch (BotBody.java:118) steers with deadband 4, so it overshoots 20-25 px or parks 4 px outside the span.
- JUMP overshoot: 101040000 `JUMP 108->196 x1980 land 1960,1657` (fh191 starts x1960, h 68): back on fh113 at x1936, x22/22. 101020000 `JUMP 934->946 x-781 land -801,-1612` (fh942 starts x-803): lands x-823, x18/18. 101010000 `JUMP 329->7 x-295 land -275,1503` (fh7 ends x-270): lands x-251, x18/18. 102040000 `JUMP 247->80 land -4104,54` (fh75 starts x-4114): lands x-4125.
- DROP edge: 100040100 `DROP 153->166 x512 land 512,818` (fh155 starts x512 next to wall fh154): bot at x511 falls past to plat 200, x6/6. 103010000 `DROP 244->108 x620 land 620,1146` (plat 108 ends x620, wall fh108): bot at x624 has no foothold below, down-jump disabled, never leaves.
Fix: keep landX / DROP x >= 25 px inside the target span (`addMoves`), and stop air steering earlier.

## 9. Unexplained (~5)
- 101020000 `DROP 768->646 x-36`: bot stops at (222,262) / (173,249) walking left on slope fh635 (156,242)-(201,260), no wall near.
- 100040000 `DROP 278->619 x-608`: stops at (345,984) in a tangled fork fh276/277 at (334..347,984..992).
Needs a physics trace.

## After the fixes (796 / 854 pass, 93%)
Done: platforms split at walls (jump edges between tiers, `h >= 1`); `platformAt` probes 3 px above the feet (30 px only as fallback); no x-sampled DROP edge when the floor below is >= 600 px (client down-jump rule) or not the same platform at takeoff +-8 px; JUMP landing needs the target platform 25 px past landX; walk-off-end DROP only at the platform's real ends. Sweep: time budget = 20 s + 2x the planned walking time (long routes are not failures), start spots must hold on the integer spot in physics.

## Round 2 (858 / 858 pass, 100%; before 795 / 854, 93.1%)
Full sweep (`-Dbot.sweep=full`), 16 ms ticks like `Bot.TICK_MS` (it was 50 ms; 6 px per step hid or caused takeoff-at-the-end misses). Fixed, by root cause:
- Platform = the foothold the body stands on: `BotNav.platformOf(phys, p)` (grounded: `phys.foothold()` -> platform; the y probe only in the air). Used by `Bot.go` and the sweep. Removes the FROM-MISID rows (a tier 1 px above / below read as the wrong platform).
- Fork tiers: a foothold that links to `o` while `o` does not link back and continues on that side with a branch of a different slope (> 0.5) is its own tier (`BotNav.forkBranch`). 101020000 plat 222 / 101000000 plat 404 were two tiers (lower tier ends, upper tier continues) of one id: the bot planned an x on the tier it was not on and walked off. Twin chains that merge one step later (slopes equal) stay one floor.
- Takeoff at a wall: a floor end where the run is stopped by the wall (103000000 `JUMP 209->213 x532`, run-up 55 px) jumps from standing (`BotBody.jumpKeys`, `still` at the platform end).
- Takeoff at a platform end: keys come every ~2 px, so waiting for `x <= takeoff` walked off the end first (100040100 `JUMP 122->127 x512`). The jump now leaves `LEAD` = 4 px early.
- Rope stubs: a rope is grabbed only from `grabY` (its bottom + 5) up (`BotNav.Edge.grabY`, `BotBody.keys` air branch). 105040302 has a 3 px rope (x-414, y372..374) 62 px above the floor that caught the jump and let go at its top, 14 px under the real ladder (x-415, bottom y358). Holding UP only from the real rope's bottom skips it; the real ladder is reached at the jump apex (apex 79, grab needs y-5 <= 358).
- Map side walls: `BotPhysics.Field.reaches(x)` (wallL/wallR = outermost foothold -+ 25, VRLeft/VRRight). A walk-off end or a takeoff x beyond them is unreachable (102030000 `DROP 113->51`, the floor ends at x2882, the wall stops him at x2878). No edge is built there.
- Floors ending in a wall: walking off is impossible while the wall overlaps y+-50 (the engine's CollisionDetectWalk wall rule in `VecCtrl`, formerly HeavenClient `get_wall`). A wall that rises above the floor (105070001 x2130) is a barrier, no edge. A wall hanging below the floor end (Henesys 100020000 plat 105, walls 106/107) is a cliff face: `JUMP` edge from `CLIFF_BACK` = 20 px before the end, landing `CLIFF_OUT` = 40 px past it on the platform below (the jump is 50 px up when it passes the wall).
- Down-jump hop (BotPhysics): `downJump()` now gives the real 10 px hop (vy -196 px/s, `hopY` keeps the floor he left out of the foothold search until he is under it) - needed so the cmd 14 / 15 fragments carry real values; the first version used a foothold skip-id and broke 100+ DROPs (took off and landed on the same foothold), `hopY` fixed it.

Round 3 (the last 3 real + 3 flukes):
- Falling half of a jump (`BotNav.clearsFloors`): a floor above the target that the arc comes down on first catches him short. 100000000 `JUMP 240->25 x4543`: the 304 ledge (fh 4, x4507..4583) sits over the landing at 4583, the apex (79) is exactly its height, he lands on it and the walls around dead-end him. Edge dropped.
- A straight-up jump (`dx == 0`) must have floor under it +-`ARRIVE`: 103000101 `JUMP 245->247 x3048` was built at the target's very left end (x3047), the body stood at 3046 and hit the floor again 16 px short. The next sample (x3067) is used.
- A jump needs run-up (`RUN_ROOM` = 16 px of floor behind the takeoff, `BotNav.addMoves`): the nav assumes he leaves at walking speed, a takeoff at the far end of the platform has none (102000000 `JUMP 389->370 x1370` toward the platform: the body walks off the end, apex 0). A real player cannot do that either (air control starts from 0 speed, ~0.025 px/tick^2). Edge dropped; the same jump exists from x1346.
- Takeoff at a platform end with a late tick: `jumpKeys` now leaves `LEAD` early only at a platform end (the engine ticks 30 ms, 3.75 px at 125 px/s). A 50 ms tick walks 6 px, the 4 px window was skipped (102020000 `JUMP 167->204 x-21`, platform ends there). Real client possible (v84 steps ~16 ms), the flukes 100040100 `JUMP 122->127` (13 px takeoff window, 40 px jump, wall at the landing) and 105040300 were the same effect at 50 ms and are gone at 16 ms.
- 101020000 `DROP 1085->383` was never a route failure: the plan has two ropes (60 px/s climb) and the sweep budget counted them as walking distance only. The budget now adds the rope length.
Default sweep (5 pairs per map) is unchanged and stays fast.

## Playtest 2026-12-07 (map 104040000, 02:39-02:46, owner chat from `logs/client-truth.log`)

Not a nav bug. Sim of 104040000 (73/89/38/79/181/99/21/145, 5 start x each, 18 pairs, 40 s) passes 100%, incl. `JUMP 73->89 x240` (89 = fh y-631, x121..221, 100 px wide ledge, no mobs) and `DROP 89->73`. No repeated edge was retried: `Bot.note` drops a line equal to the topic's last one, so "repeated route lines" never show in the log (a re-try of the same edge is invisible).
"Stuck on each platform" = pinned farm spot. Owner meant: farm the whole map. Every LLM action except `follow`/`stay` sets `Bot.farmSpot` (`goTo` BotBrain.java:173 `farmSpot = to.centre()`, `farm_here` :121). With `farmSpot != null`, `Bot.target` (Bot.java:895) only takes mobs on that one platform and `farmable` only mobs within 400 px x of it; on an empty platform he just holds ("hold farm spot"). Only `farmSpot == null` roams: `target` picks the busiest reachable platform (sticky `farmPlatform`, switches when empty) and `fight` -> `go` routes there (what he did at 02:38 in 106020100: 62->48->18->37->18->57). The only LLM path to null is `follow`, which also warps him to the owner ("come to the owner").

| owner (inferred) | LLM action | bot did | wrong |
|---|---|---|---|
| 02:40:14 "go to top plat" | go_platform P2 "where the boss is" | ROPE 145->21, fought on 21 (y-85) | LLM: P2 chosen by label, not height; P-list is nearest-by-distance, not "top"; fight on 21, 22 s later next order |
| 02:40:33 / :41 "go to the most top platfrom" | (02:40:33 no reply) / go_platform P5 | ROPE 21->38->73, pinned on 73 (y-565) | LLM mapping: 73 is not top (79 y-632, 99, 181 y-1105 exist); only 5 nearest platforms listed, top never offered |
| 02:41:57 "roam free in this map" | `go up` | JUMP 73->89, pinned on the 100 px empty ledge for 56 s | LLM mapping: no roam action, "go up" picked the nearest platform above. Execution fine (arrived in 4.5 s) |
| 02:42:19 "farm" | none logged (empty answer) | nothing | LLM blank |
| 02:42:33 "keep farming" | farm_here | pinned at 89 position, "no mobs here yet" | mapping ok for the action, but farm_here is the wrong thing after "roam" |
| 02:42:44 "you are stuck bro" | say "try headin' to p5" | nothing | LLM invents advice, takes no action |
| 02:42:58 "go down" | go down | DROP 89->73, pinned on 73 (mobs at y-567), 100% fine | - |
| 02:44:01 / :13 "you can use all (the) map(s)" | say "which map? give me the map number" | nothing | LLM: prompt rule "go_to_map only with a number" hijacked "use the whole map" |
| 02:44:18 "this map" | say "henesys hunting ground i, 0 mobs around here" | nothing | LLM: answered a map-name question; "0 mobs" is the pinned platform's count |
| 02:44:30 "you can use all platforms to f(arm)" | go_platform P2 "10 mobs" | DROP 73->38, pinned on 38 (y-325, 1338 px wide) until 02:46 | LLM mapping: should be whole-map roam; went to ONE platform |

Missing: a whole-map farming mode, i.e. an action `roam` (arg none) = `stay=false; farmSpot=null` WITHOUT the owner warp that `follow` does. The roam logic already exists (`target` + `go`); to make it look like a player circling a map it also needs: leave a platform when it has had no farmable mob for N s (today it leaves instantly, then returns "sticky busiest" - fine), and when the whole reachable map is empty walk a tour of platforms by x/y order instead of idling. Prompt mapping: "farm the map / farm everywhere / use all the map / use all platforms / clear the map / roam / hunt around" -> `roam`; "farm here / stay on this platform / this spot" -> `farm_here`; "go up/down/left/right" and "go to P3" stay pinned (go_platform) only when the owner names ONE target platform; "come here" -> `follow`. Add example lines to `BotBrain.system` for roam and relax the go_to_map rule ("use all the map" is not a map id, so it is roam, not say). Also give "go to the top platform" its own meaning (highest reachable platform by y, not P-list order) or list the highest platform in `world()`.

## Rope chains (2026-12-13, live NAV_FAIL)

Orbis 200010100: 306 NAV_FAIL/h, bots warped to its three cloud exits. The way up is a chain of 6-7 ropes caught in mid-air; the graph only knew one catch. Now `BotNavGraph.addCatches` chains up to 8 (fewest catches first, `via` = 4 ints a rope), `BotBody.keys` follows them rope by rope, and the catch uses the client's whole +-10 px grab window (ropes 54 px apart were "still rising" at its near edge). The engine check keeps only chains that land. Test: `BotRopeTest.climbsAChainOfRopesToTheTopOfTheClouds`.
