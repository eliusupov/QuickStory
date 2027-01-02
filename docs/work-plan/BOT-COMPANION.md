# Bot companions — how we build them (read first in a new session)

Owner's goal: AI companions nobody can tell from real players, several at once, cheap. They live
inside this server (no client), follow/fight/traverse/buff/potion like a real player of their
class, and take plain-language instructions in any chat. First: one perfect Fighter (Basher,
char 53, account `eliusupov5` id 18). Then the same recipe for one character per class.

## Working rules (owner)

- First rule: everything is as in the real v84 client — movement, physics, damage, hits, knockback, timing, packets, mob behaviour. Source = the decrypted v84 client code, the game data (WZ) or the owner's recorded packets; never a guess or an approximation from another project. What can't be confirmed is listed as unconfirmed, not invented.
- `bot-companion` was merged into `master` on 2026-12-08; work continues on `master` in the main folder. Tickets 101-111 in `TICKET-LEDGER.tsv` / `tickets/`.
- Claude plans, writes tickets, reviews against MapleStory knowledge; Sonnet agents do all work
  (`gp-sonnet-high` for judgment, `gp-sonnet-medium` for mechanical). Parallel agents in
  worktrees (they start from master: first `git reset --hard bot-companion`), touching separate
  files; Claude merges. Owner: one folder; a worktree only for a parallel agent, removed as soon as it is merged.
- Minimal work that is still faithful. Reuse server code and game data; never invent values.
- Restart the server without asking once reviewed and the full offline suite is green (agent:
  stop java, `./mvnw -o -q package -DskipTests` (tests already ran green), `launch.bat`). Never
  launch a game client.
- Fast check: `./mvnw -o -q test` (whole project, about 2.5-5 min, `sim`/`eval` excluded by the pom). Never run the sims by default: with `-Dsurefire.excludedGroups=` the bot suite takes about 30 min (owner: "crazy"). Slow sims
  (BotSim, nav/route sweeps with 5 samples per map, live LLM) only when changing movement/fight/chat:
  `./mvnw -o test -Dtest='Bot*' -Dsurefire.excludedGroups= -Dgroups=sim` (~1m45 wall; was 5m15 in real time);
  add `-Dbot.sweep=full` for the full sweeps. Bot code reads time through `BotClock.now()`; BotSim installs a
  manual clock and advances 16 ms per tick without sleeping. Server-side time (buff expiry, cooldowns) stays real.
- Owner wants short answers.
- Scope: features first, feature-complete. Minimum work and minimum tests that prove the feature (one small check per feature); more only when something keeps failing. No production-scale hardening, no big test matrices: it is a private server.
- Beginner skills are for beginners: a non-beginner class never casts skills with id/10000 == 0 (Recovery, Three Snails, ...), except Nimble Feet 1002 (global speed buff). `Bot.beginnerOnly`.
- Skills over basic attack ("usually no one uses normal attack when they have skills and potions to use them"; "when out, go refill"): a basic attack is never chosen while an attack skill that hits is payable; out of MP and MP potions he goes on the restock run (`BotShop`). Basic attack only with no attack skill learned/usable yet, or broke (no MP, no MP potions, mesos short of one), farming mesos until he can restock. MP meso price breaks ties between skills only. `BotFight.pick`.
- Healing comes from potions. Out of potions: potion run, but only when his mesos pay for at least one of the shop's best potion of a kind he is low on; broke, he keeps farming for mesos and goes as soon as he can afford one. Low HP and no HP potion: he stands still and lets the natural regen work (no fights, no following) until HP is back over the line.
- Need something? Go get it, don't ask the owner (e.g. launch the client yourself under a
  registry backup to dump decrypted v84 code). The v84 client is `D:/games/MapleStory/MapleStory.exe`.
- Common game knowledge (e.g. KPQ) is followed without asking the owner.
- Agents run only targeted tests; the full suite runs once before a merge.
- Files are split for readability (~400 lines aim, not a cap), one job per file, grouped in feature folders.

## Architecture / file map (`src/main/java/server/bot/`)

Tests mirror the folders under `src/test/java/server/bot/`. Class names are unchanged by the folders, so `grep -r BotX src` still finds everything.

Folders: `server.bot` core | `fight` | `move` | `physics` | `life` | `shop` | `party` | `brain`. A folder only holds what its feature needs; members used across folders are `public`, the rest stays package-private.

### `server.bot` (core: lifecycle, tick, server hooks, shared bodies)

- `Bot.java` - one bot: shared state, `step()` (tick order), `think()` (decision cascade), stop/channel change, `note()` decision log
- `BotRoster.java` - registry of live bots, spawn/despawn, per-map tick pool (`tickAll`)
- `BotHooks.java` - server-to-bot events: player move, map change, owner hit, mob attack, party invite, chat routing
- `BotClient.java` - fake client (no socket, packets dropped)
- `BotClock.java` - bot time (tests swap in a manual clock)
- `BotStats.java` - per-minute counters, flushed to summary rows
- `BotEvents.java` - `bot_event` rows (rare events + one summary per minute), batched writes
- `BotPackets.java` - bodies of the client attack/damage packets (+ `in()`), round-trip tested
- `BotActs.java` - bodies for item, scroll, NPC shop, trade, player shop, chair, emote, pet packets
- `BotTruth.java` - records real-client packets to the truth log, for parity tests

### `fight/` (what he does to mobs and what mobs do to him)

- `fight/BotEngage.java` - farm/fight step: swing vs loot vs walk to mob, hop, return to leader/spot
- `fight/BotTarget.java` - which mob; ownership, stuck handling, ignore list
- `fight/BotCamp.java` - crowd camp spots and party platforms
- `fight/BotFarm.java` - platform circuit per map (see Farming)
- `fight/BotLoot.java` - which drop and when to take it, pickup
- `fight/BotRest.java` - low HP and no potion: rope/platform rest; lose-window retreat
- `fight/BotAttack.java` - weapon-family interface (choose + send an attack)
- `fight/BotMelee.java` - close-range attacks: weapon-box swings, melee skills, send
- `fight/BotRanged.java` - bow/crossbow/claw/gun attacks, ammo spending, spacing habits
- `fight/BotMagic.java` - wand/staff attacks: best spell by expected damage per second
- `fight/BotKeydown.java` - keydown and special attacks (Big Bang, Corkscrew, Piercing Arrow, Hurricane, ...)
- `fight/BotMesoExplosion.java` - Meso Explosion pile pick, damage, send
- `fight/BotAmmo.java` - projectile rules and ammo side of a shop run
- `fight/BotFight.java` - accuracy/avoid, hit chance, damage, skill value pick, mob/weapon WZ lookups
- `fight/BotFightMagic.java` - magic damage line formulas (caster, skill, mob)
- `fight/BotFightPhys.java` - physical damage line formulas (striker, move, mob)
- `fight/BotTiming.java` - attack/cast animation timing from WZ
- `fight/BotHurt.java` - damage taken, invincibility window, death/respawn
- `fight/BotHit.java` - client-like mob hit detection (body/attack boxes from Mob.wz)
- `fight/BotHazard.java` - fall and map-obstacle damage
- `fight/BotGate.java` - what mob-skill debuffs forbid (move, jump, attack, skill)
- `fight/BotHeal.java` - drinking potions/cures and the HEAL_OVER_TIME natural recovery send
- `fight/BotRegen.java` - natural recovery formulas
- `fight/BotBuff.java` - self buffs
- `fight/BotStyle.java` - playstyle constants per class
- `fight/BotMobs.java` - server-side controller for mobs a bot leads aggro on
- `fight/BotMobDrive.java` - one driven mob

### `move/` (keys, routes, platform graph, body)

- `move/BotMove.java` - keys to body: `go`, `walk`, `jump`, hop in progress, movement send
- `move/BotRoute.java` - the hop across platforms in progress and its keys
- `move/BotNav.java` - platform graph queries: path, BFS, spots
- `move/BotNavGraph.java` - builds the graph from footholds, ropes, portals
- `move/BotBody.java` - keys to physics to client-like movement packets
- `move/BotSkillMove.java` - Teleport / Flash Jump as the client sends them

### `physics/` (ports of the v84 client engine; 1:1 with client classes, do not restructure)

- `physics/BotPhysics.java` - key/state API over the client engine for one bot
- `physics/VecSpace.java` - foothold/ladder store and queries (CWvsPhysicalSpace2D)
- `physics/VecSpaceLoader.java` - builds a VecSpace from the Map.wz export
- `physics/VecFhTree.java` - R*-tree behind VecSpace foothold queries
- `physics/VecCtrl.java` - client CVecCtrl base engine; one `updateActive()` = one 30 ms step (chains the four files below)
- `physics/VecCtrlBase.java` - CVecCtrl state, vtable hooks, predicates, position setters
- `physics/VecCtrlJump.java` - jump, impact, fall-down and attach-change steps
- `physics/VecCtrlCalc.java` - CalcWalk / CalcFloat velocity integration
- `physics/VecCtrlCollide.java` - collision detection (walk/float) and map-bound clamping
- `physics/VecCtrlUser.java` - player controller (key sampling, rope grab, fall damage)
- `physics/VecCtrlMob.java` - ground-mob controller

### `life/` (what a resident does with his day)

- `life/BotSolo.java` - solo life: training map choice, job advance, rest after death
- `life/BotWorld.java` - residents' day: sessions, login/save, favourites, tick/decide/end
- `life/BotWorldTown.java` - town life: where he stands, hangout, errands, KPQ call
- `life/BotLife.java` - director rules: personality, daily pace, rotation
- `life/BotZones.java` - level-zone tables
- `life/BotTravel.java` - map-to-map walking and trip rules
- `life/BotTravelMap.java` - map graph, routes, training-map fit
- `life/BotTrip.java` - one trip step (warm route, walk, mob met)
- `life/BotTown.java` - town "look alive" decisions: sit, chair, emote, spots
- `life/BotHangout.java` - town hangouts: 2-6 bots sit side by side at a social spot
- `life/BotStall.java` - Free Market player shop: spot, create, fill, open, close
- `life/BotErrand.java` - town errands: Gachapon ticket, Regular Cab, pet out of the cash inventory
- `life/BotLook.java` - what he buys with picked-up NX: pet, magnet, permit, clothes
- `life/BotPet.java` - the live pet routine: buys (with BotLook), dresses, summons, feeds, fetches loot, trails him
- `life/BotChair.java` - sit on the Relaxer and stand up through the real handlers
- `life/BotCreate.java` - resident creation and login at start
- `life/BotSeed.java` - level-up of fresh bots
- `life/BotBuild.java` - AP/SP per job
- `life/BotBook.java` - Monster Book goal

### `shop/` (potions, gear, money, trade)

- `shop/BotShop.java` - potion/shop run state machine
- `shop/BotShopData.java` - pure lookups: kinds, best option, shops, budget
- `shop/BotSupply.java` - cures, buff pills, best shop potion, buy order
- `shop/BotPotion.java` - when and what he drinks
- `shop/BotGear.java` - gear choice by real numbers
- `shop/BotScrolls.java` - scroll policy
- `shop/BotValue.java` - item worth from server data
- `shop/BotTrade.java` - trade/haggling state machine
- `shop/BotTradeText.java` - trade chat parsing and wording
- `shop/BotDeal.java` - trade window with a real player

### `party/` (with a leader or a group)

- `party/BotFollow.java` - replay of the leader's moves and map changes
- `party/BotAlly.java` - casts on party members: Heal, Dispel, party buffs
- `party/BotSummon.java` - summons: cast and attack
- `party/BotKpq.java` - Kerning PQ lobby and stages
- `party/BotKpqPuzzle.java` - KPQ stages 2-4

### `brain/` (chat, LLM, notes)

- `brain/BotBrain.java` - owner chat to an LLM action; memory
- `brain/BotBrainLlm.java` - prompt, HTTP call, answer parsing
- `brain/BotSocial.java` - greeting and ask-party rules
- `brain/BotStrangers.java` - real players around him, avoided maps, "go away"
- `brain/BotData.java` - notes and life state storage

### Tests (`src/test/java/server/bot/`)

- Each `BotXTest` sits in the folder of `BotX`. Cross-feature sims and helpers (`BotSim*`, `BotProbe`, `BotMaps`, `BotEval*`, other `*SimTest`) stay in the core folder.

Principles: the bot "acts" by feeding synthetic client packets into the REAL handlers, so damage,
EXP, buffs, saves work as for players. Every packet type has a round-trip test through the
server's own parser. LLM only for judgment (chat, notes); everything else is plain code.
Debug: `[bot]` INFO lines in `logs/cosmic-log.log` explain decisions.

## Recipe: adding a class

1. Pick one character of the class (owner names the account).
2. Build (`BotBuild`): AP rule + SP order from a classic (pre-Big Bang) guide; cite the URL.
3. Attacks: skills come from Skill.wz automatically; check the attack family (close-range,
   ranged = arrows/stars/bullets consumption, magic) is wired in `Bot.attack` -> `BotPackets`.
4. Buffs: data-driven from learned skills (self + party; party buffs are map-wide on this server).
5. Potions: class profile thresholds (below).
6. Class specifics only where data can't decide (e.g. mage Teleport for movement, thief Haste,
   archer keeping distance). Keep them in one place per class.
7. Tests: round-trip for its attack packets, build choice, skill choice; then owner playtest.

## Cygnus bots (phase 2)

- Tables in `life/BotBuildCygnus.java` (keys 111..151 = `BotBuild.key(job)`); a row `{skill, level, minLevel}` saves SP until the level.
- New Cygnus bot: `BotCreate.create(.., CYGNUS)` makes a Noblesse (`NoblesseCreator`); `BotSeed.place` -> `BotCygnus.start` levels to 10, takes the first job through `JobAdvance`, and warps to Ereve. Later advances: `BotSolo.job`.
- Class mix of new bots and alts: `BotCreate.family` (Explorer 82 / Cygnus 9 / Aran 4.5 / Evan 4.5 %); only families in `BotAttack.LIVE` are made.
- Ereve is a home hangout for Cygnus (`BotZones.home`). Cygnus tops out at 120 (server cap).

## Evan bots (phase 3)

- Tables in `life/BotBuildEvan.java` (key 221); each growth has its own SP book, so `BotBuild.spend` skips a row whose book is empty. Magic Guard / Critical Magic / Magic Booster reach master 20 / 15 / 15 through Sly's cash books; Flame Wheel, Magic Mastery, Dark Fog and Soul Stone need Sly's skill books.
- New Evan bot: `BotCreate.create(.., EVAN)` (`EvanCreator`); `BotSeed.place` -> `BotEvan.start` levels to 10, takes 2200 through `JobAdvance`, moves to Henesys. Later growths: `BotSolo.job` (quest SP through `QuestGrants`). Plan in the notes: `plan: 2200 2210 .. 2218`.
- Mir: `BotRoster.spawn` creates the dragon; `move/BotDragon` follows the bot with the client's own rules (CVecCtrlDragon: 30 ms steps, 5 px offset, 7 px a step, 17 steps a packet) on the bot's movement sends only (no timer; none when he stands). Unverified: the packet tail, a snap, the Y offset.
- Books: `BotShop.book` (gear visit) buys the skill / mastery books his table wants (5M each, lowest master level first), plus the 3 cash mastery books (562xxxx), read via `BotCashUse.book` (`UseCashItemHandler`). Maple Warrior has no Evan book: master 10.
- Combat: Critical Magic = crit word of its WZ level (unconfirmed), Maple Warrior and Soul Stone via `BotAlly`; breaths are `BotKeydown`. Recovery Aura (a mist, no statups) is cast by `BotBuff.nextBuff` on its cooldown while MP is missing.

## Farming (`BotFarm`)

Default behavior; the owner's rule: he always walks toward mobs and tries to kill, idle only rarely. Camping only when told.
- Circuit per map, cached: platforms holding a monster spawn point (`MapleMap.getMonsterSpawnPoints`, from Map.wz `life`, no bosses / non-respawning), grouped by mutual reachability in `BotNav` (a group is a loop he can walk and come back; platforms he can drop onto but not leave form their own group), ordered nearest-neighbour. He uses the group holding his platform.
- Next platform = next on the circuit that has live mobs (15% of the time the one after); none have mobs: nearest platform with mobs off the circuit; no mobs anywhere: he keeps walking the circuit until they respawn. He leaves a platform the moment it is clear, or after `dwellMs` (60 s) if mobs keep respawning (then he walks off instead of swinging at what is in reach). Mobs in reach on the way are fair game.
- Behavior constants (not game formulas): `BotFarm.IDLE_CHANCE` 8% per cleared platform to stand about for `IDLE_MS` 3 s; `LEG_MS` 40 s to reach a platform before skipping it.
- Modes: `farm_map` (default; also "farm", "roam", "use all the map") = circuit; `farm_here` = camp on this platform (`Bot.farmSpot`), only way to pin; `go` (up|down|left|right|top|bottom) / `go_platform` = one-off walk there, then back on the circuit; `follow` = old rule (busiest platform, back to the owner when empty); `stay`.
- Logs: `[bot] farm:` circuits built, next platform + why, arrival.

## Potions (smart, class-free formula + class profile)

Thresholds are player behavior, not game formulas; each is derived from data or stated here. Potion
effects go through the real `UseItemHandler`. Implemented in `BotPotion`.

- HP line = max(class floor, 2 x hardest hit) of the mobs on his platform (the ones he fights), never above his max. Floor: warriors 40%, other classes 55% (smaller pools). 2 x = the hit in flight plus the next one before a drink lands. Hit = mob PAD/MAD from Mob.wz after his worn WDEF/MDEF (`BotHit`).
- MP line = MP cost of the next attack/cast he plans (from Skill.wz); 0 when basic attack.
- Fighting stops (potion run) when HP is under the class floor and no HP potion is left; buffs keep MP at the MP line.
- Prefer the potion that fits the missing amount; reaction cooldown 0.5-1 s between drinks.
- Out of potions -> potion run (`BotShop`; skipped while he cannot afford one potion, see owner rules): per kind buy the shop potion with the most restore per meso (restore capped at his max, from item data, price from shop data); mesos split by HP vs MP potions drunk since the last run (even if none); quantity = mesos and free USE slots, no reserve.

## Formulas (sources; one-line each)

### Recovery / potions / chat
- Natural recovery (`BotRegen`, `Bot.regen`): client sends HEAL_OVER_TIME through `HealOvertimeHandler`, mask 0x1400. HP every 10 s (5 s with Improved HP Recovery 1000000), MP every 10 s; HP = (10 + bonus) x map rate, MP = (3 + bonus) x map rate; HP bonus = `hp` of Improved HP Recovery / Endure 4100002 / 4200001, MP bonus = Improving MP Recovery level x 0.1 x char level + `mp` of the Endures and 1110000 / 11100000 / 1210000. Timers run only while he is hurt, standing still (no swing, not stunned). Source: v84 client image, bot-client-formulas.md E (TryRecovery 0xa4d05a). Open: chair x1.5 not modelled (he never sits); only STUN counted as the stun-type disease; whether the client's timer resets while the gate fails is unknown (the bot holds it).
- Fall damage (`BotHazard.fall`): terminal-speed fall ms / 30 = client ticks; over `ftol(600000 / fallSpeed / 30)` (29) ticks, damage `max(1, 36 - 336/(ticks-18))`, knockback vx +-270 (facing), vy -270, TAKE_DAMAGE -3 obstacle data 0, 1500 ms invincibility; skipped on maps with `info/damageCheckFree = 1`. Source: bot-client-formulas.md item 1.
- Obstacle damage (`BotHazard.trap`): Map.wz Obj `obstacle` frames with `lt/rb` (alpha >= 126, box >= 5 px) overlapping the player; damage +-10% of `damage` (if > 10), `forceHP` drops HP to it, `disease`/`level` -> obstacle data `(skill << 8) | level`, knockback from `dir` (clock hour: 90 - 30 x dir degrees, x 400 px/s) else +-270, TAKE_DAMAGE -3, 1500 ms invincibility. Source: bot-client-formulas.md item 2.
- Darkness (`Bot.lineChance`): with the DARKNESS disease each attack line hits with 20% chance, else 0, independent of ACC. Source: bot-client-formulas.md item 5.
- Death: after 2 s (no source for the timing) he "presses OK": CHANGE_MAP with the dying flag to the return map through `ChangeMapHandler`; the server does EXP loss (`Character.playerDead`: 10% / 5% at LUK>=50 of the level's EXP, 1% in towns), buff cancel, HP 50 at respawn.
- Debuffs (`BotGate`, one gate): STUN = no move/attack/skill/jump; SEAL = no skills; WEAKEN = no jump; CONFUSE = left/right swapped; SLOW = speed capped at MobSkill.img `x` percent (80 for mob skill 126). Poison/curse are server-side.
- Chat: the prompt carries a FACTS block (real level, job, map, HP/MP, mode, potions) and tells the model to state nothing outside it; empty model output sends no message.

## Client parity checklist (client -> server packets a player sends in normal play)

Skipped: login, char select, cash shop, MTS, family/guild/alliance/wedding/messenger/duey/hired merchant/pets/maker/quests/NPC scripts (not part of the farming loop).

| opcode | a player sends when | bot | status |
|---|---|---|---|
| MOVE_PLAYER | walking, jumping, climbing | `BotBody` builds the same movement bytes, sets position and broadcasts directly (not via the handler) | equivalent |
| CLOSE_RANGE_ATTACK | each melee swing | real handler, WZ timing | done |
| RANGED_ATTACK / MAGIC_ATTACK | bow/gun/claw, mage skills | `BotPackets` builders round-trip tested; not wired in `Bot.attack` | missing (per-class recipe step 3) |
| TAKE_DAMAGE | mob touch / mob attack | real handler (-1 touch, attack index) | done |
| TAKE_DAMAGE damagefrom -3 | fall damage, map obstacles | `BotHazard` through the real handler | done (v95 formulas, bot-client-formulas.md) |
| HEAL_OVER_TIME | every 10 s | real handler | done |
| USE_ITEM | drinking a potion | real handler | done |
| SPECIAL_MOVE | buff skills | real handler | done |
| DISTRIBUTE_AP / DISTRIBUTE_SP | level up | `BotBuild` calls the same processors the handlers call | done |
| CHANGE_MAP (dying flag) | OK on the death dialog | real handler | done |
| CHANGE_MAP / USE_INNER_PORTAL / CHANGE_MAP_SPECIAL | portals | in-map hops teleport the body; map changes call `changeMap` | equivalent, no packet |
| ITEM_PICKUP | loot | `pickupItem` directly (same call the handler makes) | equivalent |
| NPC_TALK / NPC_SHOP | buying potions | `Shop.buy` (same call the handler makes) | equivalent |
| GENERAL_CHAT / MULTI_CHAT / WHISPER | talking | reply broadcast directly | equivalent, bypasses chat log |
| PARTY_OPERATION | accept invite | coordinator calls directly | equivalent |
| USE_CHAIR / CANCEL_CHAIR | resting on a chair | none | missing (optional believability; server chair heal exists) |
| ITEM_MOVE / equip | wearing better gear, selling junk | none | missing: needs a gear-compare rule from item requirements |
| CANCEL_BUFF | cancelling a buff | none | n/a for Fighter |
| FACE_EXPRESSION | emotes | none | missing, cosmetic |
| MOVE_LIFE / AUTO_AGGRO | client runs mob AI | `BotMobs`: a mob the bot leads aggro on has no player controller (`Monster.botDriven`) and the server walks it and broadcasts MOVE_MONSTER like a controller; control goes back to a real player when he dies, leaves, despawns or loses the lead | done; skills cast, attack choice per the client, idle/turn timing and fly path not decoded (bot-client-formulas.md H) |
| per-mob bytes of CLOSE_RANGE / RANGED / MAGIC (hitAction, foreAction) and mob knockback | sender writes hitAction `6 + rand % hit-nodes` (-1 if none) and foreAction; only the attacking client itself knocks the mob back (bot-client-formulas.md G) | `BotPackets` writes hitAction and foreAction; `BotMobs.hit` knocks a mob back when he already drives it (the hit that gives him the lead moves nothing, like the real client) | done for melee (the bot has no ranged/magic attack) |
| level-up, buff expiry | server-driven | AP/SP on level; `buff()` re-casts when the buff is gone | done |
| alert stance after attack/hit | client animation stance in the next move packet | `BotBody.stance()` | alert 8/9 for 5 s after a swing (client-truth.log: 8->4 about 5 s after the last attack), row 7 below |
| getting hit | SetDamaged: impulse +-270 / -270 px/s added to the velocity (200 Power Guard, none with a Power Stance roll or on a rope), type 0 + type 2 fragment, 1500 ms invincibility, side byte 1 = knocked left (bot-client-formulas.md I) | `Bot.touch` -> `BotBody.knocked` -> `BotPhysics.knockback` | done; touch side is the mob's side, not its frame displacement; rope standing-still / moving-down case undecoded |
| debuffs | server applies | `BotGate`, darkness in `Bot.lineChance` | done |
| mob skill hits | `MoveLifeHandler` -> `Monster` skill use applies debuffs and damage server-side to everyone in range, bot included | reaches him; attack hits via `onMobAttack` | done |

## Formulas (pre-Big Bang; F = ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation, SouthPerry)

- Hit chance (bot to mob, `BotFight.hitChance`): v84 client image, bot-client-formulas.md D (PDamage 0x7b326e): p = 100 x acc / (255 + 10 gap), gap = max(0, mob level - level), per hit x ~ U(0.7p, 1.3p), miss iff x < mob avoid; acc, avoid capped 999; P(hit) = clamp((1.3p - avoid) / 0.6p, 0, 1). Replaces the community 1.84 + 0.07 gap form.
- Accuracy (`BotFight.baseAccuracy`, v84 client image, C) = by class g = job/100%10: warrior/mage/beginner DEX x 0.8 + LUK x 0.5; bowman/thief/pirate DEX x 0.6 + LUK x 0.3; Brawler (51x) DEX x 0.9 + LUK x 0.3 (truncated) + worn acc + ACC buff + mastery skill `x`. Damage range, mastery and skill % below: v84 client image D2 (emulated).
- Per line (`BotFight.damage`, v84 client PDamage, D2): U(main x (5 x step + 10) x 0.009, main) x mult + sec, x WATK / 100, x (100 - gap) / 100 if below the mob, minus U(0.5, 0.6) x PDD, then x skill % / 100, floor 1, cap 199999. Weapon mult by type and swing/stab (`BotFight.mult`).
- Lowest hit (`minDamage`) = max x (mastery x mult x main + sec) / (mult x main + sec), mastery = (5 x step + 10) x 0.009.
- Damage taken (`BotHit.Hit.damage`): v84 client image, bot-client-formulas.md A (emulated). Physical: rand(0.8P, 0.85P) x P / 100, P = PAD capped 1999, minus the stat/table term: S = (LUK+DEX)/4 + INT/9 + 2 STR/7 (warrior) or LUK/4 + INT/9 + 2 DEX/7 + 0.4 STR; def >= `Base.wz/StandardPDD.img` T: (L/1300 + S/900 + 0.28)(def - T) 0.7; def < T: (L/550 + 0.00125 S + 0.28)(def - T) x (1.3 if L < mob level else 13 / (13 + L - mob level)); plus (0.00125 S + 0.28) x def. Below T the term ADDS damage. Magic: rand(0.75M, 0.8M) x M / 100 - (0.2 LUK + STR/7 + DEX/6 + mdef) x 0.3 (mage) / 0.25. Clamp 1..199999. Stats = total stats, def = worn + WDEF/MDEF buff. Power Guard, Magic Guard etc. stay in `TakeDamageHandler`. Open: client's percent cuts (stance 0x787d84, mob multiplier, meso guard) not applied; table gap fill is the doc's rule (last key <= level).
- Bot avoid (`BotFight.baseAvoid`, v84 client image, C) = LUK/2 + DEX/4 (int division; Brawler 51x DEX x 1.5, Gunslinger 52x DEX/8) + worn avoid + AVOID buff, cap 999. Mob hit miss (`BotHit.missPercent`): v84 client, B: clamp(100 x avoid' / (4.5 x mob acc), 2, 80) percent (thieves 5..95), avoid' = avoid - floor((mob level - level) / 2) when the bot is the lower level, avoid and acc capped 999; magic: roll U(0.1 avoid', avoid'), miss when above acc. `cannotEvade` mobs not handled.
- Attack choice (`BotFight.pick`): per option expected damage = sum over mobs in its box of min(hit chance x average line x lines, mob's remaining HP) (no overkill credit), / its `BotTiming` time; MP / HP cost priced in mesos from the best shop potion (`BotShop.mesoPerPoint`; no shop: cheapest potion he carries). The basic attack competes only when no skill option does damage (owner rule above). Highest damage/s wins; options within the damage roll's relative std dev ((hi-lo)/(hi+lo)/sqrt 3, uniform roll), at most `BotFight.TIE` = 3%, of it tie and the cheapest in mesos wins. Unaffordable options (MP, HP line) are never candidates. Behavior, not a formula: `BotFight.HUMAN_CHANCE` = 3% per decision he takes another affordable skill option instead.
- Swing speed = weapon attackSpeed - |Booster x|, min 2 (`BotTiming.speed`, fed the live BOOSTER buff).

## Parity loop (how we stay faithful to the client)

Memory is not evidence (we once claimed v83 has no fall damage; it does). The owner's real
client is the reference:
1. Owner plays; the server logs his client's packets (`logs/client-truth.log`, `logs/combat-truth.log`).
2. `BotTruthCompareTest` prints truth vs bot (damage, misses, regen, opcodes the bot never sends).
3. Every mismatch or owner report becomes one row below: what differs, evidence, fix commit.
4. Fix from the data, add a test that pins it, playtest again.

| # | mismatch | evidence | status / commit |
|---|---|---|---|
| 1 | fall damage missing | owner report | done (`BotHazard`, bot-client-formulas.md item 1) |
| 2 | mob->bot damage | v84 client image (A, emulated, PAD squared confirmed), `BotHit.Hit.damage`; verify vs combat-truth.log | done |
| 3 | mob->bot dodge curve | v84 client image (B, C), `BotHit.missPercent`, `BotFight.baseAvoid` | done |
| 4 | bot->mob hit chance, accuracy per class | v84 client image (D, C), `BotFight.hitChance` / `baseAccuracy` | done |
| 5 | natural regen only while standing still | v84 client image (E), `Bot.regen` | done |
| 6 | mobs the bot hits are not knocked back and chase the owner | owner report; v84 image G (only the attacker's client knocks back, and it must control the mob), `BotMobs`, `BotMobsTest` | done |
| 7 | knockback gate/kind, mob AI choice, mob skills, flyers, walk speed, bosses | v84 image G, H (`pushed` 0x687769, kind 0x98b520, chooser 0x680655, skill run 0x684b6f, speed 0x67a1dd); `BotMobs`, `BotMobsTest` | done; stand/turn/idle timing and the fly path planner not decoded (H) |
| 8 | attack packet bytes approximated (key byte, dr, randomDr/crc zero, foreAction) | 429 real heads in client-truth.log, v84 image 0x98c6a8 (F2) | done except frame / stat index / per-mob crc / tail (unknowable: virtualized encoder, never logged), `BotPackets`, `BotPacketsTest` |
| 9 | damage range / mastery / skill % guessed from the community | PDamage 0x7b2a06 emulated, 0 mismatches over 400 cases (D2), `BotFight.damage`, `BotFightTest` golden rows | done |
| 10 | trap / forceHP semantics | CUserLocal::Update 0x981bea, 0x657f85 (F), `BotHazard`, `BotHazardTest` | done, small leftovers listed in F |
| 11 | MOVE_PLAYER fragments differ from the client's | owner's packets in `logs/client-truth.log` (every field decoded, 3 down-jumps, jumps, stand/alert); v84 image `CMovePath::AddNewElem` 0x6a1859 (`fh = pfh ? pfh.sn : pLR ? -(short)pLR.sn : 0`) confirms the rope fh `-ladderSn` and that an airborne body sends fh 0; `BotBodyTest.fragmentBytesEqualTheOwnersRecordedOnes` pins a real jump and down-jump byte for byte | done: airborne fh 0, jump = cmd 1 then absolute fragments, down-jump = cmd 14 + 15 with the origin fh and the real 10 px hop (v -196 px/s), fragment duration = time since the previous fragment, fragments cut on stance / fh / velocity change (not on a fixed timer), one packet per ~510 ms, alert stance 8/9 for 5 s after a swing (stand 4/5 otherwise), server position kept per tick |
| 12 | ~7% of nav routes fail | `BotRouteSweepTest -Dbot.sweep=full`, `docs/work-plan/bot-nav-failures.md` | done: 93.1% -> 100% (858/858 at 16 ms ticks: platform = standing foothold, fork tiers, wall / rope-stub / map-wall takeoffs, cliff jump-out, falling-arc floors, run-up room) |
| 13 | movement physics was a HeavenClient approximation (8 ms force model, climb 125 px/s at any speed, mob walk by a force table) | v84 client image: CVecCtrl / CVecCtrlUser / CVecCtrlMob / CWvsPhysicalSpace2D ported bit for bit (Unicorn emulation at x87 53-bit, 0 mismatches), `VecCtrlGoldenTest` + `src/test/resources/vec`; OWN: walk 125 px/s, jump vy -555, fall vy 670, climb 3 x walkSpeed px per 30 ms | done: `BotPhysics` (same API) runs `VecCtrlUser` at 30 ms, `BotMobs` ground mobs run `VecCtrlMob`; swim keeps a minimal own model, fly maps / flyers / mob rush kinds not ported (bot-client-formulas.md J "Not ported") |

## Self-test loop (no owner playtest before this is green)

`./mvnw -o -q test-compile surefire:test@default-test -Dtest='BotEval' -Dsurefire.excludedGroups= -Dgroups=eval`

`BotEval` (tag `eval`, excluded by default) runs scripted-owner scenarios on real maps (farm idle x5, owner fights / walks / warps, low potions, hard hits) and, with LM Studio up, ~120 owner phrases through the real `BotBrain` path (`BotEvalInstructions`). Scorecard: console + `target/bot-eval.md`. Thresholds and their reasons: `THRESHOLDS` at the top of `BotEval`. `BotLogCheck` (`-Dtest=BotLogCheck`, optional `-Dbot.log=path`) flags stuck, facing/target flip-flops, idle gaps and banned chat words in a live `logs/cosmic-log.log`.

`BotSim.live(seed)` (BotSimMobs, used by BotEval's `hunt`): mobs have real HP and wander their platform with the client mob engine (`VecCtrlMob`, speed clamp(10..140, 100+Mob.wz speed) x 0.01 x 125 px/s) until the bot leads the aggro, then `BotMobs` (the production code) chases, attacks and knocks them back; they die, drop meso/items and respawn after 8 s (sim-only assumptions listed in the class). Bot-side RNG (`Bot.rng()`) is seeded by `live(seed)`; `ownerFightsRegressionSeeds` pins seeds that once failed. BotEval judges no stretch over 3 s without a swing while a farmable mob is within 150 px on his platform (`SWING_GAP_MS_MAX`). Loot waits while a mob is near unless it lies on the way (`Bot.lootFirst`). In a sim the server's own timers (monster drops, reactor hits, avatar megaphone ends, map tasks) wait on the sim clock and run from the sim's thread on every `BotClock.advance` (`TimerManager.useSimClock` / `runDue`), so a sim no longer changes with machine load (the LPQ stage 3 sim failed only under 16 parallel test JVMs).

Agents iterate on BotEval / BotLogCheck failures (fix, rerun) before any owner playtest. Runs on the BotClock virtual clock (~1 min wall, scenarios + 122 phrases). Run: `./mvnw -o test -Dtest='Bot*' -Dsurefire.excludedGroups= -Dgroups=eval`.

## Status / next

See ledger rows `101`-`111` (`bot-companion`). Parked: 107 multi-bot (last, after one class is
perfect), 108 learn/decide via LLM.

## Living world: 1000 residents (state 2026-12-08)

Owner goals: a world nobody can tell from real players. 1000 resident bots online, every class and sub-job, random weapon types; they loot, equip, scroll, pot, shop, trade, chat (LLM), party, roam, log in and out. Bots play freely: no gravitation to the owner; they share a real player's map and yield the spot, not the map; only "go away" sends one off it (30 min).

- **Run the server** from a copy, never the built jar (a rebuild under a running server breaks class loading): `./mvnw -o -q package -DskipTests`, `cp target/Cosmic.jar target/Cosmic-live.jar`, `java -Xmx8g -Dwz-path=wz -jar target/Cosmic-live.jar`. Maven goes through the shared lock script when several agents build (`moneymvn.sh`, 4 slots). Don't restart while the owner plays.
- **Residents** (`BotCreate`, `BotWorld`): accounts `bot1`..`bot1000`, one character each, logged in at 100/min, ONLINE_MAX 1000. On 2026-12-08 the owner had all of them restarted from zero once (marker `bots/.fresh-start-1`; DB backup at `Server/cosmic-before-fresh-bots.sql.gz`). A new resident is a level-1 Beginner with 50,000 meso (`START_MESO`), a planned job path (`Plan`), placed in a Victoria town by job (`BotSeed.place`), with a player-style name (`nameIdea`) and about 70% light skin (`skin`, `reskin`). `BotSeed.seed` (seed to a level) is no longer used for residents; owner: gear and meso must be earned in play.
- **Training maps**: `BotTrainingMaps` (321 classic maps by level band), a cap of 6-8 bots per map, swim/fly/PQ/event/town maps excluded, 5% off-band. `@goto` goes only to towns; bots walk portals from there. On a trip they jump, kill or walk through mobs in the way (`BotTravel.Plan`, `Bot.meet`).
- **Tick**: one job per map on a pool, every 16 ms (`Bot.tickAll(false)`, non-blocking; a slow map skips beats; `ticking` flag per bot). Never stop a bot mid-tick: `despawn` sets `quit` if he's ticking. Shared server code touched for multi-threaded bots: map/portal/event scripts synchronized on their engine (GraalJS is single-threaded), `MapleMap` stat-update list locked.
- **CPU** (JFR on the live server: `jcmd <pid> JFR.start duration=60s settings=profile`): fixed `Bot.claimed` (68%: scanned all bots), `BotMobs.tick` (43%: scanned every bot's driven mobs), WZ re-reads (memoized in BotRanged/BotFight/BotTiming/BotMobs/BotKeydown/BotSummon). Next candidates: `Bot.drink` (13%, re-estimates the strongest hit every tick), `MapleMap.getMapObjectsInRange` (8%), `BotShop.uses` (5%). 1000 bots used about 5 of 16 cores before the BotMobs fix.
- **Client-parity fixes**: a miss opens the 1500 ms touch window too (MISS spam); a stance change keeps the elapsed time in the old stance (walking in place) and movement is flushed before a swing (attacks that looked ranged); a standing bot sends its foothold once, and bots' spawn packets carry the foothold (draw layer behind NPCs; real players' spawn packet unchanged); no summons out in town; gender-fit gear only (`BotGear.genderFits`).
- **Trace**: every bot action goes to the `bot_event` table (kinds in `BotEvents.Kind`; async batches, 14-day purge, REJECT rate-limited). Query it to polish behaviour.
- **Chat**: LM Studio qwen3-8b at localhost:1234 (`BotBrain`). Actions include `free` (released: back to his own plans). FreeLLMAPI was rejected (needs the owner's provider sign-ups).
- **Open**: `BotRangedTest.theBallDelayFollowsTheRecordedRowsWithinAFewMs` (884 vs 862 ms on a new recorded row); bots' notes/life files moving to a DB table (branch from an agent, merge after the owner's playtest); bug-hunt leftovers (shop run spends all meso; cheap skill picked when it one-shots; 15-56 s fight-mode gaps without a swing).
- **Later on 2026-12-08** (merged on `bot-companion`, not yet run live): movement packets follow the client's 510 ms cadence, each closed at send time (the cause of laggy walking, moonwalking, early-looking loot and swings; analysis script `an.py` over `logs/client-truth.log`); loot picked up while walking through (client pickup box 25 px each side, 50 px above, 10 px below); potion shops found in buildings behind town portals (fresh bots never bought potions and stood among mobs); low HP with no potions: hang on a rope, else a platform with no mob spawn, else town; orders from strangers expire (3 min or when he leaves); every resident gets a training map (least crowded when all are full); a restock spends at most 40% of the meso and holds at most 1k-3k of a potion; notes/life in table `bot_data`; ranking task tolerates accounts without lastlogin. Next: run it live and watch `bot_event` (IDLE, OUT, STUCK), then the CPU candidates above.
- **Open (end of 2026-12-08):** `BotMagicTest.aCastGoesThroughTheRealMagicHandlerAndTheServerTakesTheMp` errors only in the full `Bot*Test` run (passes alone): the server's DAMAGE_HACK alert fires (damage > 1.5x its max) and NPEs on the test character's null name. Check whether bot magic damage can exceed the server cap live (autoban risk) or whether an earlier test leaks state. The build at da5b5b753 is packaged in `target/Cosmic.jar`; copy it to `Cosmic-live.jar` and start to run today's fixes live.

## State 2026-12-09 (on `master`)

What changed since the 1000-resident start, and what we learned. Details in `git log`.

- **Population**: 2000 residents (`RESIDENTS`/`ONLINE_MAX`), logins 2500 per minute (a server start fills in one batch, about 30-50 s). Residents after the first 1000 are male, skin 80% light / 20% pale, over all 12 second-job lines. `reskin` is gone (skins are persisted). New characters (players and bots) start with 100 fame (DB default, changeSet `character-fame-100`). 3 channels (`config.yaml`); the Free Market, its shops and trading live on channel 1 (`BotWorld.FM_CHANNEL`).
- **Startup**: new residents are created and seeded before `BotWorld.start()`, so a start that adds 500 bots waits about 4-5 min before logins begin. Restarts without new bots log in at once.
- **Movement cadence**: a bot's movement packet goes out every 240 ms (`BotBody.SEND_MS`, the client's own is 510) and holds 460 ms in the viewer's queue on arrival (`QUEUE_MS`): the v84 viewer stands still on an empty queue and plays 10% fast from 550 ms queued (CMovePath 0x6a203f / 0x6a1aa0), so 510 ms packets left no room for a late tick. `BotBodyTest.aWalkPlaysSmoothlyForAViewerWhenTicksComeLate` plays the packets through that queue.
- **CPU**: 2000 bots use about 5 of 16 cores live. Stop the server while agents run tests (it competes for cores).
- **Combat parity**: attack cadence from the recordings (`BotTiming.rate` = 1.6 - speed/10, speed 6 = 1.0); action codes from the client's own action table at 0x4a8b24, not WZ order (doublefire 86); the basic shot hits a 1 px line 28 px above the feet; ranged reach from the weapon base plus the range passive.
- **Mob control**: a bot's damaging hit takes control of the mob even with a real player on the map (in v84 only the controller's client knocks a mob back); a real player's hit takes it back. The hit stance is reported at once like a real controller (it used to wait up to 1.1 s), and control leaving a bot flushes the unsent path (no snap at the handover). The remaining up-to-1.1 s lag is what a real controller shows too.
- **Targeting and loot**: nearest-first targets, kill mobs in reach behind, a mob overlapping the body is hit even while leaving a platform; FFA drops whose owner is not within a screen are taken; pickup waits 1.5 s after the drop.
- **Map choice**: the band comes from the map's own mob levels (-8..+12 around their mean); the weight is free share squared × nearness × taste (the emptiest fitting map wins); a bot leaves a map over its cap. Caps: one bot per 5 spawns, 3 to 12, the same on every map (owner rejected the bigger beginner caps: "breaks immersion"). Below half the cap bots roam; from half the cap each claims its own stretch of platform (1600/800/400 px as more join); with none free he tries the same map on another channel, then another map.
- **Lesson (owner)**: everyone camping the busiest platform looked fake (a row of bots waiting); it was reverted. Real players roam when a map is empty and claim a spot only when it is crowded.
- **Town life**: a resident's activity is training with a per-type chance of 10% / 30% / 50% (lazy / careful / aggressive), else town life (before, the spent daily budget made every pick OFFLINE, which BotSolo trains through, so nobody left the training maps); 40% of town breaks open with a gear visit (trade, wear, scroll); scrolling never happens while training; hangouts (`BotHangout`: 2-6 bots on chairs by town NPCs, rare chat, real emotes); errands (`BotErrand`: Gachapon, taxi between towns, pets out). The owner said no minigames.
- **Paths**: same-map portals are nav edges (FM, Kerning stairs); jump apex 77 px from the client constants; NAV_FAIL routable 142 -> 399 of 504.
- **Tests**: slow sims are tagged `sim`; the default run is the fast set. Measure behaviour live through `bot_event` instead of long sims.
- **Open**: ropes and ladders only link top and bottom (Henesys Hunting Ground II/III were picked dozens of times but never reached); bots don't loot everything; caps should follow mob density; Double Stab (4001334) shows no animation to the owner; pets with their equips should loot later. A `ConcurrentModificationException` in a bot tick was seen once (Ericzz).

- **Map progression + Monster Book (2026-12-09)**: bots stayed on outleveled maps because a level-up on a map still inside the band (-8..+12 of its mob mean) skipped `choose`, so the worth test (STAY_SHARE of the best map's exp per swing) never ran, and a bored re-pick could draw the old map again. Now every level-up goes through `choose`; a map worth under STAY_SHARE of the best is outleveled and never drawn (unless nothing else has room). Monster Book goal (`BotBook`): a bot keeps a map that still lacks cards (any mob type under 5), draws maps that lack cards first, and once outleveled gives up after `BotBook.GIVE_UP_MS` (25 min). Beginners under level 10 have no goal (the server blocks 4 -> 5 for them). TRAIN_PICK is now emitted only when the map changes.

- **Dexless claw supply (2026-12-17)**: dexless assassins sat on the level 10 Beginner Thief Wrist Guard (1472061) or Maple Claw because no NPC sells a claw they can wear (all ask DEX 30+), and a spare Maple Claw (fair 40000 = NPC price, under `VALUABLE_MIN`) was sold to an NPC, never reaching a stall. `BotValue.fate` now keeps an equip for the stall while some plan wants it from players (`BotPlan.wanted`, set in `BotPlan.gear`, fresh for two rebuilds).
- **Stall or NPC is dynamic (2026-12-17)**: `VALUABLE_MIN` (50,000) is gone. `BotValue.beatsNpc` (one rule for equips, USE, ETC and spare ammo, also `valuable`) sends an item to a stall when the market's price is more than a markdown (`BotAsk.CUT`) above the floor nobody lists under (`BotPrices.fair` vs `BotPrices.floor`, so ledger sales and unsold sessions move it), when a plan wants it (`BotPlan.wanted`, `BotPrices.wanted`), or when it is a drop-only equip no stall lists lately (`BotPrices.listed == 0`; no shop sells it, so a stall is the only way it reaches a player). A glut with no demand goes to the NPC. An unsold stall already ages out (`BotAsk` 0.85 per session, 7 sessions, then `BotAsk.npc` -> SELL). ETC is no longer always sold: a quest item is kept, a junk etc is sold unless a plan wants it. `BotDynamicFateSimTest`.
