# PATHING: route variety, movement texture, route learning (L3)

Owner: "most bots take the same path to the same place; I want multiple ways, or bots that know how to walk." Code: `move/BotPath` (route choice), `BotRouteLearn` (L3), `BotRoute`, `BotMove.dawdle/go`, `BotSkillMove`; between maps `life/BotTravelMap.route(..., variant)`.

## Rules
- Every route is made of graph edges that passed BotNavGraph's engine check. Variety only chooses among valid edges; no new physics.
- A jump is checked at three stat levels (BotNavGraph.LEVELS): 100 / 100, Nimble Feet 3 (Skill.wz 0001002 level 3: speed +20) and the client's caps 140 / 123; `fits` keeps the levels each edge lands at. A body's `phys.speedStat()/jumpStat()` picks the levels just under and over it and BotPath / BotNav.step / BotRoute take only the jumps that land at both (every edge when none does); a ledge too narrow for the base takeoffs also keeps the takeoffs that land at a higher level, only onto a ledge the base stats already reach. Graph build cost: about 1.8x (14 maps: 3.4 s -> 6.3 s, once per map in the background).
- Edge cost = (walk to the takeoff + hop time) x bot factor x learning penalty. Walk / jump / fall / climb times come from the client physics (BotPhysics, Physics.img); no other time is invented.
- Bot factor in [1, 1 + TOL]: seeded per-bot noise (50%) plus the style's dislike of the hop kind (50%). Hence the route a bot takes is never more than TOL (25%) slower than the fastest by the model. This replaces explicit k-shortest enumeration with the same result: a seeded pick among the routes within tolerance.
- Style from persona.risk: AGILE (jump, drop, shortcuts), CAUTIOUS (ropes, stairs), CASUAL (neutral costs; sometimes turns at a stop).
- The chosen hop is kept until he leaves the platform or it fails (no flip-flop), so takeoff points spread along a platform per bot.
- Between maps: 8 variants (by character id) price every portal / boat / @goto leg 1 + TOL x seeded noise; a bot's map route has at most 25% more legs than the fewest. Variant 0 is the plain fewest legs.

## Learning (L3)
Per map and nav edge (key `from:to:kind:x:landX`), shared by all bots, table `bot_route_edge`, flushed every SAVE_MS of BotUptime and on shutdown: n, success EWMA, hop-time EWMA (BotUptime ms).
- A hop that lands on its target is a success; one that lands elsewhere, a bot thrown off within 5 s of arriving, or a plan not left within the engine check's carry time (8 s) + the mob-clear wait (8 s) + the walk to its takeoff (STUCK on that edge) is a failure; a stuck edge is also left alone 30 s by that bot.
- Penalty = 1 / ((ok * n + PRIOR) / (n + PRIOR)): the expected tries per landing. Hop time = (wins * measured + PRIOR * model) / (wins + PRIOR). The penalty multiplies after the per-bot factor, so variety stays and a broken edge still loses.

## Movement skills (v84 data)
| skill | ids | source | use |
|---|---|---|---|
| Teleport | 2101002 F/P, 2201002 I/L, 2301001 Cleric | Skill.wz 210 / 220 / 230; range 130 +2/level past 10 | hops along the floor toward the next takeoff when the leg is >= TELEPORT_MIN_LEG; `BotSkillMove.tryTeleport` |
| Flash Jump | 4111006 (Hermit only: Skill.wz 411) | v84 0x9abb9c impulse; Skill.wz mpCon | in the air of a jump on a leg >= FLASH_MIN_LEG; no other thief job has it in v84 data |
| Haste | 4101004 Assassin, 4201003 Bandit | Skill.wz 410 / 420 (speed, jump, time, mpCon per level) | cast before a leg >= TELEPORT_MIN_LEG when off (the speed buff is read by `BotMove.drive`) |
Rush is a close-range attack, not a route move (needs BotMelee): not used.

## Numbers and sources (checked by BotPathTest)
| name | value | source |
|---|---|---|
| TOL | 0.25 | owner's request: alternatives up to 25% longer than the best |
| RISK_AGILE | 60 | behaviour (persona style split: GRINDER / MERCHANT / JOKER); picks among valid hops only, never reaches a packet |
| RISK_CAUTIOUS | 35 | behaviour (CHILL / SHY); as above |
| STOP_PER_S | 0.0909 | logs/client-truth.log: 970 stops (0.7 - 5 s between two MOVE_PLAYER packets, no other packet between) per 10,666 s of moving (gaps under 0.7 s) |
| STOP_MS_P0 | 190 | client-truth.log stop length (gap - 510 ms cadence), decile 0 |
| STOP_MS_P10 | 250 | same, decile 1 |
| STOP_MS_P20 | 387 | same, decile 2 |
| STOP_MS_P30 | 500 | same, decile 3 |
| STOP_MS_P40 | 511 | same, decile 4 |
| STOP_MS_P50 | 521 | same, median |
| STOP_MS_P60 | 732 | same, decile 6 |
| STOP_MS_P70 | 1031 | same, decile 7 |
| STOP_MS_P80 | 1537 | same, decile 8 |
| STOP_MS_P90 | 2546 | same, decile 9 |
| STOP_MS_P100 | 4437 | same, maximum under 5 s |
| TELEPORT_MIN_LEG | 400 | bot-playstyles.md travel_skill_min_leg_px |
| FLASH_MIN_LEG | 250 | bot-playstyles.md travel_skill_min_leg_px (Flash Jump) |
| PRIOR | 3 | behaviour: samples at which measured counts as much as the model (BotMapLearn.TRUST) |
| ALPHA_MIN | 0.2 | behaviour: EWMA floor (BotMapLearn.ALPHA_MIN) |
| SAVE_MS | 300000 | behaviour: save cadence of BotUptime |

Stops happen on a trip walk only (BotTrip), never while fleeing, fighting, looting or following. A turn at a stop is the one key press of `BotMove.idle` toward the other side; client-truth.log keeps only the first 32 bytes of a packet, so the owner's turns are not measurable and no turn rate is claimed (CASUAL bots turn on a coin flip, a behaviour choice).
Not done: no "hug-free" x offset on arrival (takeoffs come every 20 px per bot instead); Rush; Teleport as a graph edge.

## Acceptance
1. 20 bots (mixed styles) from A to B on a real map use >= 3 distinct routes, each a valid chain of graph edges within TOL of the fastest.
2. A Teleport bot takes the Teleport on a long walk to a takeoff; a Hermit with Flash Jump keeps using it; a Haste bot casts it before a long leg.
3. After repeated failures on an edge the route search avoids it (a bot that took it before takes another route).
4. Every number above has a source in this table and equals the code's (`BotPath.numbers()`).
