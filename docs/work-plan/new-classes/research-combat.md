# New classes (Cygnus, Aran, Evan): combat scope for the bots

Read-only research. Method and table format follow `docs/work-plan/research-explorer-classes.md`. Paths are under `src/main/java/` unless noted. UNVERIFIED = not confirmed from the client binary, WZ or a recording.

## Bottom line

- Bots send synthetic packets into the REAL handlers (`CloseRangeDamageHandler`, `RangedAttackHandler`, `MagicDamageHandler`, `SpecialMoveHandler`). The server already supports all three new classes (Aran combo, Evan dragon, Cygnus orbs/charges). So the work is bot-side: decide, roll damage with the client formula, send.
- **`research-explorer-classes.md` is stale** ("melee-only engine"). Current engine has Ranged (`BotRanged`, `BotAmmo`), Magic (`BotMagic`, `BotFightMagic`), Keydown (`BotKeydown`), Summons (`BotSummon`), `BotMesoExplosion`, `BotAlly`, `BotBuff`. Most Cygnus skills ride these with no new code.
- **Cygnus: mostly reuse (small).** 1st-job "elemental" skills are SUMMONs, keydown (Hurricane, Corkscrew, Poison Bomb) and ranged tables already carry Cygnus ids. Gaps: mastery skill ids, a few job-arithmetic sites, `playable()`, ally roles, buff exclusions.
- **Evan: medium.** Magic path works (`id/1_000_000 == 22` mastery, Amp, breath charge, `BotTiming` actions). Gaps: `beginnerOnly` bug (Evan beginner skills are 2001xxxx), no dragon on a bot, Evan-specific damage terms UNCONFIRMED, tests' `tier()` breaks.
- **Aran: the big one (large).** No combo-counter sender exists at all. The server gates Combo Smash/Fenrir/Tempest on a counter that only a client `ARAN_COMBO_COUNTER` packet raises. Bot needs: counter packet per hit, combo-gated skill picks, chain-step handling, Combo Ability buff, polearm formula branch.
- **Every new job is blocked first by** `BotAttack.playable(jobId)` (`jobId < 600`) and by `JobAdvance` refusing jobs >= 600. Progression is outside combat scope but is a hard dependency.

## 1. Aran

Skill.wz facts read with a scratch script (ids/values): Combo Ability 21000000 (x=10 per 10 hits), Double Swing 21000002 (weapon 44, dmg 140, mobCount 12), Combat Step 21001001, Polearm Booster 21001003; 2110: Polearm Mastery 21100000, Triple Swing 21100001 (250), Final Charge 21100002 (invisible, 90), Body Pressure 21101003 (prop 40, 100), Combo Smash 21100004 (ball, 700, mobCount 10, range 450), Combo Drain 21100005 (buff, 120s); 2111: Combo Critical 21110000, Full Swing 21110002, Final Cross/Toss 21110003, Combo Fenrir 21110004 (ball, 800, attackCount 2, range 600), Snow Charge 21111005 (200s), Rolling Spin 21110006, hidden Full Swing Double 21110007 / Triple 21110008; 2112: Maple Warrior 21121000, High Mastery 21120001, Over Swing 21120002, High Defense 21120004, Final Blow 21120005 (700), Combo Tempest 21120006 (1500, attackCount 4, lt -800,-600 rb 800,600, mobCount 15), Combo Barrier 21120007, Hero's Will 21121008, hidden Over Swing Double 21120009 / Triple 21120010.

| mechanic | server expects (file:line) | bot has | missing | size |
|---|---|---|---|---|
| Combo counter | `net/server/channel/handlers/AranComboHandler.java` ~25-62: opcode `ARAN_COMBO_COUNTER` (v84 0xA9, `docs/work-plan/v84-opcode-diff.md:476`), NO payload. Needs `isAran(job)` and (skill 21000000 > 0 or job 2000). `now - lastCombo > 3000` and combo > 0: reset to 0 on the NEXT packet (no timer). Then combo++. | nothing: no sender anywhere in `server/bot` (grep) | `BotPackets` builder + call after each hit-landing attack (client sends one per attack that hits; UNVERIFIED exact client rule, take from v84 binary / recording) | M |
| Decay | no timer; `client/Character.java:856-875 setCombo` cancels `BuffStat.ARAN_COMBO` when count drops and sends `showCombo` | n/a | bot just keeps sending; model the 3 s window only to know the live count (read `chr.getCombo()` instead of mirroring) | S |
| Combo Ability bonus | at 10,20..100 hits `getEffect(combo/10).applyComboBuff` (skipped if `combo/10 > skillLevel`, job != 2000); `StatEffect.java:925,1338`; `Character.java:7932-7934 localwatk += combo.getX()`; `dispel()` skips it (`Character.java:2725`) | `BotBuff.nextBuff` skips it (no `duration`/statup path) - fine | damage formula must read `getTotalWatk` after the buff (it does through `Character`); check `BotFightPhys` uses `localwatk` not a cached value (UNVERIFIED) | S |
| Combo-consuming skills | `RangedAttackHandler.java:99-111`: Smash 21100004 / Fenrir 21110004 / Tempest 21120006 arrive as RANGED attacks, require `getCombo()` >= 30 / 100 / 200, reset combo to 0, attackCount 1 / 2 / 4. `AbstractDealDamageHandler:518-531` Tempest kills non-boss mobs outright | `BotRanged.java:46,49` already lists 21120006 (LTRB) and 21100004/21110004 (LINE_GROW) reach shapes; `BotMelee.attackEffect` excludes `ball` skills | pick logic: offer these only when `chr.getCombo()` >= threshold, send through ranged builder with NO projectile (not in `BotAmmo.NO_PROJECTILE` today: add 21100004/21110004/21120006, UNVERIFIED vs the handler order) | M |
| Attack chain (Double/Triple Swing, Final Charge/Toss/Blow, Full/Over Swing hidden steps) | `isAranSkills`/`isHiddenSkills` (`constants/game/GameConstants.java` ~540): the client sends a CLOSE_RANGE attack whose skill id is the step skill (Double 21000002 -> Triple 21100001 -> Final Charge 21100002 / Cross 21110003 / Blow 21120005; Full/Over Swing hidden ids). `AbstractDealDamageHandler:195-235` mobCount 12 for hidden Full/Over Swing | `BotMelee.attackEffect` accepts Double/Triple/Final* (have `hit`, no `ball`); `BotTiming.java:58` already has actions doubleSwing, tripleSwing, fullSwingDouble/Triple, overSwingDouble/Triple, rollingSpin, comboSmash, comboFenrir | which step the client sends after which (UNVERIFIED: depends on client key chain + the previous attack's timing window; take it from v84 client / recordings); hidden 21110007/8, 21120009/10 are `invisible`: BotMelee will not pick them, need an explicit "chain step" rule | M |
| Body Pressure 21101003 | `AbstractDealDamageHandler:216` not refreshed, `:895` damage = mob maxHp %, `distanceToDetect` +40000 (`:120-150`) | `BotMelee` excludes it (it has statups/`prop`?) UNVERIFIED | decide if bots cast it (skill-over-basic rule says yes); exact damage is server-side | S |
| Snow Charge 21111005 | `:369-377` slows mobs when WK_CHARGE buffed | data-driven buff (`duration`+statups) so `BotBuff` casts it; `covered()` treats charges as replacing each other | verify it does not displace another charge; element term in formula (not modelled) | S |
| Combo Drain 21100005 / Combo Barrier 21120007 / Polearm Booster 21001003 | `:430-437` combo drain | plain buffs, data-driven | none expected | S |
| Polearm-only weapon | weapon type 44 | `BotFight` weapon table D3 has polearm 44 = 5.0 swing / 3.0 stab; `BotAttack.family`: Aran -> Melee | gear: `BotGear`/`BotBuild.GEAR.get(job/10)` has no Aran line (choose polearm); accuracy/mastery ids missing (next row) | M |
| Mastery / damage terms | `Character.java:1104` seeds Aran 4th masteries | `BotFight.masterySkillIds` lists Explorer masteries only (Polearm only via `Spearman.POLEARM_MASTERY`) | add 21100000 (mastery 10, acc x=20), 21120001 High Mastery (mastery 16, x=10); damage and accuracy understated until then | S |
| Damage formula | client PDamage has Aran branches | `docs/work-plan/bot-client-formulas.md:162` and `BotFightPhys.java:32,129`: "Aran variants not ported"; only Rolling Spin prop (`:137`) | stat main/secondary for Aran, Combo Critical 21110000 (crit), Combo Ability watk, Final* multipliers: UNCONFIRMED, need the client binary pass (judgment, high) | L |
| Air attacks | n/a | `BotEngage.airborneAttacks`: `cls=job/100%10`, warriors only on route hops | fine for Aran (21xx -> 1) | - |
| Animation timing | `BotTiming` actions | action list present (line 58) | verify action names/frames exist for each skill id in Skill.wz `action` node; Combat Step 21001001 / Smart Knockback are movement skills | S |
| HP/MP | warrior floor 40% | `shop/BotPotion.java:23-24 floorPct: job/100 == 1` gives 55% to Aran (21xx) and Dawn Warrior (11xx) | change to `job%1000/100 == 1` | S |
| Ally buffs | Maple Warrior 21121000 | `party/BotAlly.Role.of(job/10)` Explorer lines only | add roles (see sec. 6) | S |
| Tests | `BotJobSkillsSimTest` | EnumSource 41 Explorer jobs | add Aran jobs 2100/2110/2111/2112 + `SITUATIONAL` (Combat Step, Smart Knockback, Hero's Will, Maple Warrior) | M |

Server-side check for the combo counter: a bot may be Aran with skill 21000000 level 0 only if job == 2000 (handler allows it). Beginner Aran (2000) can raise combo; Combo Ability buff cap is `combo/10 > skillLevel` only for non-2000.

## 2. Evan

Evan has NO summons (Skill.wz has no `summon` node); the dragon (Mir) is a map object.

| mechanic | server expects | bot has | missing | size |
|---|---|---|---|---|
| Magic attacks | `MagicDamageHandler.java` ~40-120; charge int read for Fire/Ice Breath + Big Bang only | `BotAttack.family`: `job%1000/100 == 2` -> Magic (Evan 22xx -> 2 OK). `BotMagic.EVAN_MAGIC_MASTERY = 22170001` (`:54`, `:237`), `ampSkill` EVAN7 (`:202-209`; `Job.isA` keys on id/100 so any 22xx matches but 22150000 only exists later) | Evan crit 22140000 and dark element index 6 UNCONFIRMED (`BotMagic.java:250`, formulas D4); Dragon Soul `Character.java:7966-7977` adds to `localmagic` (bot reads `getTotalMagic`: OK) | S |
| Dragon spawn/follow | dragon is created by `Character.createDragon()` (`Character.java:10528`) only from `changeJob` (`:1309`) and `PlayerLoggedinHandler.java:408`. `MapleMap.java:2695` spawns an existing dragon on `addPlayer`. | bot login goes `BotRoster.java:121` `loadCharFromDB` -> `changeMap`, no `createDragon` call (grep: only two callers) | UNVERIFIED: a bot Evan likely has NO dragon -> other clients see no Mir. Fix: call `createDragon()` on bot login (server code, one line) | S |
| DragonMove | `MoveDragonHandler.java:58` is a CLIENT packet (MOVE_DRAGON); server never moves the dragon itself | no sender | with no packets the dragon sits where it spawned. To look real, send MOVE_DRAGON following the owner (body-follow cadence from the client binary/recording). Cosmetic, not needed for combat; recommend deferring | M (defer) |
| Charged breaths | Fire/Ice Breath 22151001/22121000 keydown with charge int | `BotKeydown.SKILLS` (`:62-67`), max charge 500 (`:89`), `BotFightMagic.java:50-52` divisor 500 | none; sim-test them | S |
| Buffs | Magic Guard 22111001, Magic Booster 22141002, Magic Shield 22131001, Magic Resistance 22151003, Killer Wings 22151002, Illusion 22171002, Blessing of the Onyx 22181000, Soul Stone 22181003, Maple Warrior | data-driven `BotBuff.nextBuff` (duration + statups) | Soul Stone/Onyx fine; Killer Wings (a mount-like?) UNVERIFIED; Magic Shield/Resistance/Recovery Aura are party buffs: ally roles | S |
| Teleport 22101001, Elemental Reset 22121001 | n/a | `BotJobSkillsSimTest.SITUATIONAL` pattern for Explorer Teleport | add to SITUATIONAL | S |
| Dragon Fury 22160000, Phantom Imprint 22161002, Earthquake 22161001, Blaze 22181001, Flame Wheel 22171003 (dist +850000, `AbstractDealDamageHandler:120-150`), Dark Fog 22181002 | attack skills with range/lt/rb | `BotMagic.attackShape` accepts `hit`/`ball` non-keydown; `BotFight` box from lt/rb | verify each shape in sim; Dragon Thrust 22141001, Slow 22141003 debuff | M |
| Beginner skills | `Bot.beginnerOnly` rule: non-beginners never cast skills with id/10000==0 (except Nimble Feet 1002) | `BotStyle.excludes` (`fight/BotStyle.java:31`): `base = id % 10_000_000; base/10000 == 0 && base != 1002 && job%1000 != 0` | **BUG:** Evan beginner skills are 20011000/1/2: base 11000 -> /10000 = 1 -> NOT excluded; a non-beginner Evan casts Recover (a timed buff, x=12) and Three Snails. Also Evan weakness skills 2001900x, Bamboo Thrust 20011009. Fix with `Character.getBeginnerSkillBlock()`-style (id/10000 == 2001 for Evan) | S |
| Mounts | `isMonsterRiding` skipped by `BotBuff` | mounts excluded | none | - |
| Potions/HP | mage floor 55% | `BotPotion.floorPct` OK (22xx -> 55%) | none | - |
| Weapon | wand/staff (137/138) | `BotAttack.family` 137/138 -> Magic | BotGear has no Evan line (job/10 keys 220..221) | S |
| Tests | `BotJobSkillsSimTest.tier(job)` = `id%100==0 ? 0 : id%10+1` | breaks for 2210-2218 (tier up to 9, `LEVEL` has 4 entries) | Evan tier map (2200->0, 2210..2218 by stage) | S |

## 3. Cygnus (Noblesse 1000; DW 11xx, BW 12xx, WA 13xx, NW 14xx, TB 15xx)

Cygnus has no 4th job (the 1112/1212/1312/1412/1512 img files are empty in the v84 WZ): 3rd-job caps at level 120.

| line | maps to | skills / what the engine does today | gap | size |
|---|---|---|---|---|
| Dawn Warrior 1100/1110/1111 | Fighter/Page/Spearman melee; family Melee (sword 130/140 etc.) | Soul 11001004 (summon, `BotSummon.physical` has Cygnus variant `job/1000 == 1`: flat DEX, scaled STR), Soul Blade 11101004 (`ball`; `BotAmmo.NO_PROJECTILE/NO_CONSUME` carry it, RangedAttackHandler no-projectile list `:184-212`), Final Attack 11101002 (skillType 3, `AbstractDealDamageHandler:195-235` mobCount 15), Combo Attack 11111001 / Advanced Combo 11110005 (orbs; CloseRangeDamageHandler `:85-135` Cygnus-aware), Brandish 11111004 (`BotFightPhys:149` forced swing line), Soul Driver 11111006 (ranged, in D3 table), Soul Charge 11111007 (buff, replace-covered), Panic/Coma debuffs | masteries: Sword Mastery 11100000 missing from `BotFight.masterySkillIds`; Rage 11101003, Soul Rush 11101005 (party/buff); `BotRegen.DAWN_WARRIOR_MP 11100000` exists; `BotPotion.floorPct` 55% (should be 40%) | S |
| Blaze Wizard 1200/1210/1211 | Fire/Poison mage; Magic family (`%1000/100 == 2`) | Flame 12001004 summon (MAGIC set in `BotSummon`), Ifrit 12111004 summon (MAGIC), Fire Arrow/Fire Pillar/Fire Strike/Meteor Shower (magic hits), Element Amplification 12110001 (`BotMagic.ampSkill`: BLAZEWIZARD2) | Magic Armor, Magic Guard buffs data-driven; Meditation 12101000 (ally role), Teleport 12101003 + Elemental Reset 12101005 (SITUATIONAL), Slow, Seal, Flame Gear 12111005 (ball?), Elemental Resistance passive; fire element index OK | S |
| Wind Archer 1300/1310/1311 | Bowman, bow 145 -> Ranged | Storm 13001004 summon (default scaled DEX/flat STR), Eye of Amazon 13000001 (`BotRanged.basicRangePx` Cygnus-aware `:181`), Focus 13001002, Double Shot 13001003, Storm Break 13101005 (no projectile), Wind Walk 13101006 (buff), Soul Arrow 13101003, Final Attack 13101002 (FA mobCount 15), Strafe 13111001, Arrow Rain 13111000 (`LTRB`), Hurricane 13111002 (`BotKeydown`, `BotPackets.keyedRanged`), Puppet 13111004 (stationary summon `BotSummon.STATIONARY`), Wind Piercing 13111006, Wind Shot 13111007 (`LINE_GROW`) | `BotRanged.Spacing.habits(job)` switch has Explorer ids only: WA falls to DEFAULTS (no bow habits, ammo restock 800/600 as bowman); Bow Mastery 13100000 + Bow Expert 13110003 missing from masteries | M |
| Night Walker 1400/1410/1411 | Thief claw 147 -> Ranged | Darkness 14001005 summon (Cygnus variant LUK scaled), Lucky Seven 14001004, Disorder 14001002 (debuff), Dark Sight 14001003 (NOT in `NOT_AUTO_BUFF`: bot would cast it and vanish), Vampire 14101006 (`NO_PROJECTILE/NO_CONSUME`, `BotRanged.SKIP`), Haste 14101003, Flash Jump 14101004, Vanish 14100005, Shadow Partner 14111000 (itemCon 4006001 handled by `BotSummon.consumes`), Shadow Web 14111001, Avenger 14111002 (`LINE_GROW`), Triple Throw 14111005 (D3 table), Poison Bomb 14111006 (`BotKeydown :133,:197`, charge int `AbstractDealDamageHandler:661,670`), Venom 14110004 / Alchemist 14110003 passives | `NOT_AUTO_BUFF` (`BotFight.java:~44`) misses 14001003, Flash Jump, Vanish; `Spacing.of` treats NW as assassin by luck (`job/100%10==4 && job/10%10 != 2`); `BotEngage.java:350 job/100 == 4` false for 14xx; Claw Mastery 14100000, Critical Throw 14100001 not in masteries (crit table) | M |
| Thunder Breaker 1500/1510/1511 | Pirate knuckle 148 -> Melee | Lightning 15001004 summon (Cygnus variant), Straight 15001001, Somersault Kick 15001002, Dash 15001003 (NOT in `NOT_AUTO_BUFF`), Corkscrew Blow 15101003 (`BotKeydown`, charge divisor 1000 `BotFightMagic:50-52`; Energy Charge check `CloseRangeDamageHandler:136`), Energy Charge 15100004, Energy Blast 15101005, Lightning Charge 15101006 (weapon 48), Transformation 15111002 (morph; must join `NOT_AUTO_BUFF`), Shockwave 15111003, Barrage 15111004 (attackCount 6), Speed Infusion 15111005, Spark 15111006 (`ball`, `LINE_GROW`, branch at `RangedAttackHandler:73`), Shark Wave 15111007 (ball, `NO_PROJECTILE`, `LINE_GROW`) | `BotFight.baseAccuracy/baseAvoid` apply `job%1000/10 == 51` (Brawler 51x special case) to TB 1510: UNVERIFIED whether the client does that for 15xx; Knuckle Mastery 15100001 missing; Energy Charge buildup must be reached by hits (server-driven, OK) | M |

Elemental summon buffs: all five Noblesse 1st-job summons (11001004, 12001004, 13001004, 14001005, 15001004: `summon`, `time`=200, `x`=1, `pad`/`mad`) go through `party/BotSummon` unchanged. Teleport: BW 12101003 (SpecialMoveHandler position payload; Explorer analogue `BotJobSkillsSimTest.SITUATIONAL`). Final Attack variants: Dawn 11101002 and Wind 13101002 are server-recognised (`AbstractDealDamageHandler:195-235`); NW/TB have none.

## 4. Cross-cutting: buffs, potions, movement, keydown, summons, party

| area | status | gap |
|---|---|---|
| Buffs (data-driven?) | yes: `BotBuff.nextBuff` casts any learned skill with `duration>0` + statups, no mount, not covered, reagent present; `COMBAT` set (Infinity, Enrage, Shadow Stars) only for Explorer ids | `NOT_AUTO_BUFF` Explorer-only: add 14001003 Dark Sight, 15001003 Dash, 15111002 Transformation, Vanish? Poison Bomb; consider COMBAT-gating for Soul Charge/Rage (UNVERIFIED need) |
| Potions/HP-MP profile | `BotPotion.floorPct`: warrior 40%, others 55% | fix `job/100 == 1` (Dawn/Aran); `BotShopData.hpShare` is `%1000/100`: OK |
| Movement skills | Flash Jump 14101004, Teleport, Combat Step 21001001, Dash 15001003, Wind Walk, Haste | bots use route hops; no Cygnus-specific movement code. Only mage Teleport path is Explorer-specific (UNVERIFIED how it triggers); leave basic jumps |
| Keydown / charged | `BotKeydown.SKILLS` covers Evan breaths, Hurricane, Corkscrew, Poison Bomb; `BotPackets.charged()`/`keyedRanged()` | none |
| Summons | `BotSummon` generic; STATIONARY has Puppet 13111004; MAGIC has Flame, Ifrit | none expected; no summon in town rule |
| Party buffs | `party/BotAlly.Role.of(job/10)` (`:54-70`) switch is Explorer 2nd-job lines (11..52): Cygnus 111/121/131/141/151, Aran 211, Evan 220/221.. all fall through | add roles for Rage 11101003, Meditation 12101000, Haste 14101003, Speed Infusion 15111005, Magic Resistance 22151003, Recovery Aura 22161003, Magic Shield 22131001, Maple Warrior (11121000?/21121000/22171000) |
| Passives in damage calc | masteries/crit/accuracy | masteryskill list (see Weapons); crit: server `canCrit` (`AbstractDealDamageHandler:600-632`) knows Aran 3/4, NW1, WA1, Evan Critical Magic; the bot's own crit rolls (`BotFightPhys`) do not model Cygnus crits (Critical Shot 13000000, Critical Throw 14100001, Critical Punch 15110000, Combo Critical 21110000): UNCONFIRMED |

## 5. Weapon types and gear

| class | weapon types | bot code that picks it |
|---|---|---|
| Dawn Warrior | sword 130/140 (1h/2h), others by branch | `BotBuild.GEAR.get(job/10)` Explorer lines only (`shop/BotGear.java:290`); no 111 line |
| Blaze Wizard | wand/staff 137/138 | same; `BotGear.java:131` `job/100%10 == 2` OK |
| Wind Archer | bow 145 | `BotAttack.family` 145 -> Ranged, `BotAmmo.fits` wt 45; no GEAR line |
| Night Walker | claw 147 | same; stars ammo |
| Thunder Breaker | knuckle 148 | family Melee; `BotFight.weaponType` table has 48; Energy Charge etc. |
| Aran | polearm 44 only | family Melee; no GEAR line; polearm swing 5.0 / stab 3.0 (D3) |
| Evan | wand/staff | family Magic via 137/138 and `%1000/100==2` |

`BotBuild.GEAR`/`LINES` keyed `job/10` only for Explorer 2nd-job lines; the weapon pick falls back to nothing for 111,121,131,141,151,211,220-221. Needs rows per line (judgment: weapon-choice by best damage among the line's skill types, `docs/work-plan/BOT-FEATURES-AND-RULES.md`).

## 6. Job-id arithmetic sites that misclassify Cygnus / Aran / Evan

| file:line | code | what goes wrong |
|---|---|---|
| `fight/BotAttack.java:23-25` `playable` | `jobId >= 0 && jobId < 600` | no new class is ever played (also gate users `BotWorld` 317/546/635 per earlier read, UNVERIFIED line numbers) |
| `client/JobAdvance.java` `options()`/`blocker()` | empty for `jobId >= 600`, "advances by quest" | bots never advance; `BotSolo.job` (`life/BotSolo.java:688-715`) stalls |
| `shop/BotPotion.java:23-24` `floorPct` | `job/100 == 1 ? 40 : 55` | Dawn Warrior (11xx) and Aran (21xx) get 55% not 40% |
| `fight/BotEngage.java:350` | `job/100 == 4` | NW (14xx) not recognised for standing-jump flag |
| `fight/BotRanged.java` `Spacing.habits` (~77-94) | explicit Explorer ids | WA/NW get DEFAULTS (no bow/claw habits) |
| `fight/BotFight.java` `masterySkillIds` (~270) | Explorer ids only | Cygnus/Aran masteries (11100000, 13100000, 13110003, 14100000, 15100001, 21100000, 21120001) = 0 |
| `fight/BotFight.java:84,92` | `job%1000/10 == 51` | Thunder Breaker 1510 treated as Brawler (UNVERIFIED in client) |
| `fight/BotFight.java:~44` `NOT_AUTO_BUFF` | Explorer ids | Cygnus Dark Sight, Dash, Transformation cast automatically |
| `fight/BotStyle.java:31` `excludes` | `base/10000 == 0` | Evan beginner skills (2001xxxx) not excluded; Recover/Three Snails cast |
| `party/BotAlly.java:58-70` | `switch (job/10)` Explorer lines | no ally casting for any new class |
| `life/BotBuild.java:664,667-668,682` | `job < 100 || job > 522`, `LINES.get(job/10)`, `job%100==0` | no branch/AP/SP plan for new jobs; `spend()` returns; `:812,:850` already special-case Evan SP books |
| `life/BotCreate.java:110`, `BRANCHES`/`plan` | `getJob().getId()/100` | alt creation Explorer-only; Cygnus 1000 -> 10 odd |
| `life/BotSeed.java:110,172` | `firstJob/100`, `job%100==0 && job != 200` | no home town for new jobs |
| `shop/BotGear.java:290` | `job%100 != 0 ? GEAR.get(job/10)` | null for new lines |
| `shop/BotTrade.java:667-669` | `g.reqJob() == 1 << (job/100 - 1)` | shift for job >= 1000 (reqJob bitmask is Explorer) wrong |
| `party/BotKpq.java:154` | `JOBS.get(job%100==0 ? job : job - job%10)` | lobby phrase null for new jobs |
| tests `BotJobSkillsSimTest.tier()` | `id%100==0 ? 0 : id%10+1` | OK Cygnus/Aran, breaks Evan 2210-2218 |

Correct for the new classes (`% 1000` or `job/100%10`): `BotAttack.family`, `BotFight.swingAcc`, `BotEngage.airborneAttacks`, `BotHit` (51,53,149,184), `BotShopData.hpShare`, `BotLpq:139`, `BotOrders:50`, `BotGear:131,286`, `BotRanged.basicRangePx` (Cygnus `job/1000 == 1`), `BotSummon.physical`, `BotRegen` Dawn MP.

## 7. Work items

| # | item | size | depends on | risk | who |
|---|---|---|---|---|---|
| C1 | Job-arithmetic fixes (table sec. 6 except playable/advance) | S | none | low; one test per site | Sonnet medium |
| C2 | Add Cygnus/Aran masteries to `masterySkillIds` | S | C1 | numbers from Skill.wz; verify accuracy term vs D3 | medium |
| C3 | `NOT_AUTO_BUFF` Cygnus ids, `BotStyle` Evan beginner fix | S | none | low | medium |
| C4 | `BotAlly` roles for Cygnus/Aran/Evan buffs | S | C1 | party-buff cast path (SpecialMoveHandler) | high (which skills are party-castable) |
| C5 | GEAR/LINES rows for 111,121,131,141,151,211,22x | M | C1 | weapon-choice judgment | high |
| C6 | Cygnus sim: extend `BotJobSkillsSimTest` EnumSource + SITUATIONAL (Dark Sight, Flash Jump, Teleport 12101003, Dash, Transformation, Wind Walk, Vanish) | M | C1-C5, `playable` | fixes may ripple | medium |
| C7 | WA/NW `Spacing.habits` entries (take from client / recorded data, not guesses) | M | recordings | rule: every number from the client | high |
| C8 | TB Brawler accuracy special case: verify 15xx in the binary | S | binary pass | UNVERIFIED | high |
| E1 | Evan sim + tier fix; Teleport/Dragon Fury/Blaze shapes | M | C1 | element 6 for dark, crit 22140000 UNCONFIRMED | high |
| E2 | `createDragon()` on bot login (server) | S | none | cosmetic; check persistence/map-change spawn | medium |
| E3 | DragonMove sender (optional) | M | recording of MOVE_DRAGON | cadence from client | high, defer |
| A1 | ARAN_COMBO_COUNTER builder + sender after each landed attack | M | opcode value, client rule | counter mismatch gates all combo skills | high |
| A2 | Combo-gated picks for Smash/Fenrir/Tempest via ranged path, no projectile | M | A1 | Tempest kills non-boss; CPU: read `getCombo()` only | high |
| A3 | Chain-step rule (Double -> Triple -> Final*, hidden Full/Over Swing) | M | client chain rules (UNVERIFIED) | wrong skill ids on the wire | high |
| A4 | Aran PDamage branch (`BotFightPhys`, formulas doc D3 update) | L | client binary pass | UNCONFIRMED numbers; must have a recorded-data test | high |
| A5 | Aran sim + packet round-trip tests | M | A1-A4 | | medium |
| P0 | `playable()` and `JobAdvance` support for new jobs (progression) | M-L | quest scope | blocks everything | high |

CPU: all C/E/A items add no per-tick scans except the Aran gate (one `getCombo()` int read per pick) and the dragon sender if built (one packet per move tick per Evan bot: owner decision at 5,000 bots).

Order: C1 -> C3 -> C2 -> P0 -> Cygnus bots live (WA/NW/TB/DW/BW; mostly reuse) -> Evan (E1, E2) -> Aran last (A1-A5, needs client data).

## 8. Tests to add

- `BotJobSkillsSimTest`: extend EnumSource with Cygnus 1100..1511, Evan 2200..2218, Aran 2100..2112; fix `tier()`; SITUATIONAL entries.
- `BotPacketsTest`: `ARAN_COMBO_COUNTER` builder (opcode 0xA9, empty body); Aran ranged-combo skills with no projectile.
- `BotFightTest`: masteries for Cygnus/Aran ids; Brawler 51x for 1510 vs 510; polearm Aran swing.
- `BotStyleTest` (or `BotBuildTest`): Evan beginner skills excluded for non-beginner Evan.
- `BotPotionTest`: floorPct for 11xx, 21xx.
- `BotRangedTest`: WA/NW habits and `NO_PROJECTILE` for Storm Break/Vampire; `BotKeydownTest`: Hurricane, Corkscrew, Poison Bomb, Evan breaths with new job ids.
- `BotAllyTest`: new roles.
- Server-side regression: `AranComboHandler` counter and gate (bot-driven).
