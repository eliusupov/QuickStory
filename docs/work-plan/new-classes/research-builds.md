# Scope: SP/AP builds + gear for Evan, Aran, Cygnus (5 lines) in resident bots

Research only. No repo file edited. WZ ids/max levels from repo `wz/Skill.wz` + `wz/String.wz/Skill.img.xml`.
UNVERIFIED = not confirmed in repo/WZ or a fetched page. Community skill names are mapped to repo WZ names (map in section 2.0).
Pre-BB = before Big Bang (GMS v0.93). Per digitaltq patch history: Cygnus v0.73, Aran v0.80, Evan v0.84 (page gives no dates).

## 1. Code: how Explorer builds work and what must change

### 1.1 Format (`server/bot/life/BotBuild.java`)
- `Branch(main, sec, cap, off, alt, sp[stage][variant][rows], spAlt)`. AP codes STR 64, DEX 128, INT 256, LUK 512.
  - `off`: `WARRIOR` (MAX_VALUE) = 3 STR : 2 DEX rule; `RATIO` (MIN_VALUE) = 1 sec per 5 main; else `sec < level + off`.
  - sp row = `{skillId, cumulative target level}` in spend order. `nextSkill` takes first row below its target whose `skillId/10000 <= job`.
- Variants: `Variant(name, percent, cap, first)`; variant 0 = AyumiLove recommended and twice as likely; picked by `variant(charId, stage, n)`; stored per bot in `bot_data.notes` as `build: name`.
- Shipped shares: WARRIOR_V 60/30/10, MAGE_V 75/25, ARCHER_V 75/25, SIN_V 50/20/30, BANDIT_V 65/35, PIRATE_V 80/20. AP variant = secondary-stat cap.
- `VARIANTS`/`LINES`/`GEAR` keyed by `job/10` (11..52). New lines are 3 digits (111..151 Cygnus, 211 Aran, 221 Evan): no collision.
- `branch(job, weaponType)` returns null for job < 100 or > 522, so all of 11xx-15xx, 21xx, 22xx are unsupported today.

### 1.2 Required code changes (all UNVERIFIED as to exact lines until implemented)
1. Branch/key range: allow 1100-1512, 2100-2112, 2200-2218; `lineJob`, `LINES`, `VARIANTS`, `GEAR` need new keys.
2. Beginner free-SP loop hardcodes Explorer 1000/1001/1002. Use `chr.getBeginnerSkillBlock()`: Noblesse 10001000-2, Aran 20001000-2, Evan 20011000-2 (Three Snails, Recovery, Nimble Feet; max 3 each). Same 3 skills in all blocks.
3. Evan SP is per skill book. `GameConstants.getSkillBook(job)` = 0 for 2200 and non-Evan, `job-2209` (1..9) for 2210-2218. `AssignSPProcessor` charges `remainingSp[getSkillBook(skillid/10000)]`. `spend()` currently loops on a single `chr.getRemainingSp()`: Evan rows must be matched per book (`getRemainingSps()[book(row.skill/10000)] > 0`), not one counter. Row format can stay `{skillId, targetLevel}` since the book is derivable from the skill id. `Character.getRemainingSp(int)` body not read: its book indexing UNVERIFIED.
4. Evan SP gain: `changeJob` gives 1 + 2 (hasSPTable) = 3 into the new growth's book; `levelUp` gives 3 into current book. So each growth has (levels spent in growth * 3 + 3) SP plus quest SP. Max-sum per growth (WZ) exceeds this without quest SP (see 2.7).
5. `overspent()` already skips Evan (job 2001 or job/100==22); `bookSkills()` skips job/100==22; `refund()`/`misspent` use `getSkillBook`. Check these still behave for Cygnus/Aran (single book 0).
6. Level cap: Cygnus 120 verified. `Character.getMaxClassLevel()` = `isCygnus()?120:200` (Character.java ~5462); `GameConstants.getJobMaxLevel` = 10/30/70/120 for beginner/1st/2nd/3rd and `(job/1000==1)?120:200` for 4th. Cygnus has no 4th job in this WZ: 1112/1212/1312/1412/1512 .img.xml exist but have no skills. So Cygnus bots end at 120 with 3rd job only. Aran 4th job at 120 (2112), cap 200. Evan cap 200.
7. AP per level: base 5; Cygnus gets +2 for levels 11-17 and +1 for 18-76 (Character.java levelUp ~6471-6485), and `gainAp(7)` at 2nd/3rd advance (`changeJob`, jobId%100>=1). Explorer `level + off` rules therefore need Cygnus-specific offsets; guides say ~6 AP/level to 70 then 5. Starting AP: `USE_STARTING_AP_4` is false in config.yaml:232.
8. Job-advance levels: `JobAdvance.levelNeeded` is used by `BotCreate` (BRANCHES = Explorer lines only, lines 111/150/183). Evan growth levels (GMS 10,20,30,40,50,60,80,100,120,160) UNVERIFIED in repo; not read.
9. Risk: `BotTrade.java` ~669 and `classWeapons` ~678 use `1 << (job/100 - 1)` as the reqJob bit. For 11xx/21xx/22xx that gives wrong shifts (11->1<<10). `BotGear.weaponFits` uses `job/100 % 10` (11->1 warrior, 12->2, 13->3, 14->4, 15->5, 21->1 warrior, 22->2 mage), which is right. `BotOrders` ~48 uses `job/100%10` (right). Fix BotTrade to the `%10` form.
10. Existing combat refs (not builds): BotPackets (Evan breath), BotAmmo NO_PROJECTILE ids 11101004 Soul Blade / 15111007 Shark Wave / 14101006 Vampire / 13101005 Storm Break, BotFightMagic Evan 22121000/22151001, BotFightPhys 21110006 and 11111004 ("Aran variants not ported"). Another agent covers combat.

### 1.3 Evidence rule reminder
Every number must be test-backed against client data. SP orders below are community guides (recipe-grade, same as Explorer tables which cite AyumiLove/DigitalTQ), but max levels and ids are WZ.

## 2. Builds

### 2.0 Name map (community -> repo WZ)
Aran: Pole Arm Booster = Polearm Booster 21001003; Critical Combo/Combo Peril = Combo Critical 21110000; Final Toss = Final Cross (21110003); Fenrir Phantom = Combo Fenrir 21110004; Whirlwind = Rolling Spin 21110006; Aggression = High Mastery 21120001; High Class Defense = High Defense 21120004; Freezing Posture = Freeze Standing 21121003; Soldier's Will = Hero's Will 21121008.
Cygnus: Soul Runner = Soul Rush 11101005; Improving Max HP = Max HP Enhancement 11000000; Fire Sprite/Ignis = Flame 12001004; Fire Curtain = Flame Gear 12111005; Meteo = Meteor Shower 12111003; Umbra = Darkness 14001005; Albatross = Eagle Eye 13111005; Storm Sprite = Storm 13001004; Magnum/Storm Arrow = Wind Piercing 13111006 (UNVERIFIED which of Hurricane/Wind Piercing "Storm Arrow" means; guides call the Lv100 skill Storm Arrow); Lightning Sprite = Lightning 15001004; Venomous Star = Venom 14110004.
Evan: Ghost Lettering = Phantom Imprint 22161002; Killing Wing = Killer Wings 22151002; Recovery Aurora = Recovery Aura 22161003.
Note: guides mention Evan Spell Mastery / Dragon Blink; absent from repo WZ (post-Chaos). Ignore.

### 2.1 Aran (job 2000 / 2100 / 2110 / 2111 / 2112)
Weapon: polearm (type 144) only (Aran weapon restriction in WZ/server UNVERIFIED; guides: polearm). Main STR, sec DEX.

Beginner 2000: Three Snails 20001000 (3), Recovery 20001001 (3), Agile Body 20001002 (3). Not guide-built; use the 3,3,3 block.

1st job 2100 (Lv10, guide total 61 SP; WZ max sum 65):
Skills: Double Swing 21000002 (20), Combat Step 21001001 (15), Polearm Booster 21001003 (20), Combo Ability 21000000 (10).
- A (AyumiLove recommended): Double Swing 20, Combat Step 15, Polearm Booster 16, Combo Ability 10.
- B (Doyo dexless, hidden-street 41448): Combat Step 5, Double Swing 10, Combo Ability ..., rest per thread (full order not captured, UNVERIFIED).
Combo Ability is quest-granted at Lv13 per guides (see 4).

2nd job 2110 (Lv30, 121 SP; WZ max sum 150):
Skills: Triple Swing 21100001 (20), Polearm Mastery 21100000 (20), Final Charge 21100002 (30), Body Pressure 21101003 (20), Combo Smash 21100004 (20), Combo Drain 21100005 (20).
- A (AyumiLove recommended): Triple Swing 20, Polearm Mastery 20, Combo Smash 20, Combo Drain 20, Final Charge 21, Body Pressure 20.
- B (AyumiLove defensive / hidden-street 41172): Triple Swing, Mastery, Combo Drain earlier (Lv43-50), Final Charge at Lv54, Smash and Body Pressure later.
- C (Doyo dexless): Triple Swing 3, Mastery, Triple Swing, Combo Drain 1, Combo Smash, Body Pressure 8, Final Charge 1, Combo Drain, Body Pressure, Final Charge 21.

3rd job 2111 (Lv70, 151 SP; WZ max sum 190+):
Skills: Full Swing 21110002 (20), Combo Critical 21110000 (20), Final Cross 21110003 (30), Snow Charge 21111005 (20), Rolling Spin 21110006 (20), Smart Knockback 21111001 (20), Combo Fenrir 21110004 (30). Hidden 21110007/21110008 Full Swing Double/Triple (20) are added by `AssignSPProcessor`, do not spend SP.
- A (AyumiLove recommended): Full Swing 20, Combo Critical 20, Smart Knockback 20, Final Cross 30, Snow Charge 20, Combo Fenrir 30, Rolling Spin 11.
- B (hidden-street 41172, Infection): Combo Critical, Full Swing, Smart Knockback, Snow Charge, Combo Fenrir, Final Cross, Rolling Spin.
- C (hidden-street 41172, Decayding): Full Swing, Combo Critical, Snow Charge, Smart Knockback, Final Cross.
- D (Doyo dexless): Full Swing, Combo Critical, Combo Fenrir 3 then max, Snow Charge, Smart Knockback, Final Cross, Rolling Spin 11.

4th job 2112 (Lv120; all max 30 unless noted; 4th-job master levels need books):
Skills: Maple Warrior 21121000 (30), Over Swing 21120002 (30, master 10), High Mastery 21120001 (30, master 10), Final Blow 21120005 (30), Freeze Standing 21121003 (30, master 10), High Defense 21120004 (30), Combo Tempest 21120006 (30), Combo Barrier 21120007 (30), Hero's Will 21121008 (5). Hidden 21120009/21120010 Over Swing Double/Triple.
- A (hidden-street 41172 beta, recommended): High Mastery 2 + Over Swing 1, Over Swing, High Mastery, Freeze Standing, Combo Barrier, Combo Tempest, High Defense, Final Blow, Maple Warrior, Hero's Will.
- B (bossing): same but Combo Barrier before Freeze Standing.
- AyumiLove 2009 lists the skills only, no order.

AP (pre-BB sources): auto-assign 3 STR : 2 DEX to level 30 then 4 STR : 1 DEX to 70 (hidden-street 41172); 
- Regular DEX: DEX cap ~80.
- Low DEX: cap 40-60.
- Dexless: DEX 4, all STR (41172 suggests cap ~30 if accuracy is a problem; 41448).
Mapping to BotBuild: STR main, DEX sec, caps 80 / 50 / 4 (or 30). Proposed shares UNVERIFIED (suggest 60/30/10 like WARRIOR_V).

Sources: https://ayumilovemaple.wordpress.com/2009/08/16/maplestory-aran-skills-skill-build/ ; mirror http://thestoryofmaple.blogspot.com/2009/12/maplestory-guide-to-aran.html ; https://www.hidden-street.net/forum/threads/41172-Aran-guide-SP-AP-build-and-training-spots! ; https://www.hidden-street.net/forum/threads/41448-Dexless-Aran-Guide

### 2.2 Dawn Warrior (job 1000 / 1100 / 1110 / 1111) - STR main, DEX sec, sword 1H/2H (130/140)
Cap 120, no 4th job. All three tiers have a numbered AyumiLove-style order below.

Beginner 1000: Three Snails 10001000, Recovery 10001001, Nimble Feet 10001002 (3,3,3).

1st job 1100 (Lv10, 61 SP): Max HP Enhancement 11000000 (10), Iron Body 11001001 (10), Power Strike 11001002 (20), Slash Blast 11001003 (20), Soul 11001004 (20).
- A (xtreme702 v1.0, recommended): Max HP 10, Slash Blast 20, Power Strike 20, Soul 9-10, Iron Body 1.
- B (minimal Soul): Max HP 10, Iron Body 10, Soul 1, Slash Blast 20, Power Strike 20 (xtreme702).
- C (fast leveling, OrangeGuy): Power Strike 11, Soul max.
- D (Lionheart): Max HP, Power Strike 5, Soul 1, Slash Blast, Power Strike, Soul 11.

2nd job 1110 (Lv30, 121 SP): Sword Mastery 11100000 (20), Sword Booster 11101001 (20), Final Attack 11101002 (30), Rage 11101003 (20), Soul Blade 11101004 (30), Soul Rush 11101005 (10).
- A (xtreme702 suggested): Soul Rush 1, Sword Mastery 19, Sword Booster, Soul Blade 21, Rage 20, Final Attack 30, Soul Rush 10, Booster 12, extra to Booster or Soul Blade.
- B (max Soul Blade): Soul Blade 30, Rage, Final Attack, Soul Rush, Sword Mastery, Booster 11.
- C (Lionheart 1): Soul Rush 10, Mastery 20, Soul Blade 30, Rage 20, Booster 20, Final Attack 21.
- D (OrangeGuy extreme grinding): Booster max, Final Attack 12.

3rd job 1111 (Lv70, 151 SP): MP Recovery Rate Enhancement 11110000 (20), Combo Attack 11111001 (20), Panic 11111002 (20), Coma 11111003 (20), Brandish 11111004 (30), Advanced Combo 11110005 (20), Soul Driver 11111006 (30), Soul Charge 11111007 (20).
- A (xtreme702 suggested): Soul Driver 21-30, Combo Attack 20, Soul Charge 20, save SP, Brandish 30 at Lv100, Soul Driver max, save for Advanced Combo 20 at Lv110, then Coma/Panic.
- B (Soul Charge first, xtreme702).
- C (OrangeGuy/Lionheart standard): Soul Driver, Soul Charge, Combo Attack, save for Brandish and Advanced Combo, Coma, Panic 11.
- Lionheart build 2 (author's recommendation) differs; order not captured.
Brandish (Lv100) and Advanced Combo (Lv110) are 4th-job-level unlocks per guides, i.e. the bot must save SP; handle as "row only spendable at level >= X" (new field; UNVERIFIED how the repo gates them, likely skill requirements in WZ `reqSkill`/job level only).

AP: Dexless: DEX 4, all STR. Low: 2 DEX/level to level 20-25, cap 40-50. Normal: 2 DEX/level to level 30, cap 60. High: 2 DEX/level to 40-50, cap 80-100 (xtreme702 says High stops at 50-60).
Maps to WARRIOR_V (standard/lowdex/dexless 60/30/10) with Cygnus's extra AP; cap column 60/45/4 + high 80.

Sources: https://www.hidden-street.net/forum/threads/41316-xtreme702-s-Guide-to-the-Dawn-Warrior-v1.0 ; https://www.hidden-street.net/forum/threads/40186-Lionheart-s-dawn-warrior-guide ; https://www.hidden-street.net/forum/threads/39022-OrangeGuy-s-(FAIL)-Guide-to-the-Perfect-Dawn-Warrior-Soul-Master ; https://ayumilovemaple.wordpress.com/2008/10/30/maplestory-knights-of-cygnus-ordermihile-warrior-of-white-soul-master/ (skill list only)

### 2.3 Blaze Wizard (1200 / 1210 / 1211) - INT main, LUK sec, wand 137 / staff 138
Beginner: 10001000-2.
1st (61 SP): Increasing Max MP 12000000 (10), Magic Guard 12001001 (10), Magic Armor 12001002 (10), Magic Claw 12001003 (20), Flame 12001004 (20).
- A (AyumiLove 2008-10-31): Magic Claw 20, Flame 20, Magic Armor 1, Magic Guard 10, Max MP 10.
- B / C: hidden-street 39832 (Rasu) Build A/B and 39208 Build A/B; exact rows not captured (UNVERIFIED).
2nd (121 SP): Meditation 12101000 (20), Slow 12101001 (20), Fire Arrow 12101002 (20), Teleport 12101003 (20), Spell Booster 12101004 (20), Elemental Reset 12101005 (20), Fire Pillar 12101006 (20).
- A (AyumiLove): Fire Pillar 20, Elemental Reset 20, Spell Booster 20, Teleport 20, Fire Arrow 1, Slow 20, Meditation 20.
- B-D (Rasu builds A-D): Teleport 1 first, Fire Pillar, Booster/Meditation order, Fire Arrow variant (exact rows UNVERIFIED).
- E (39208): Fire Arrow-first.
3rd (151 SP): Elemental Resistance 12110000 (20), Element Amplification 12110001 (20), Seal 12111002 (20), Meteor Shower 12111003 (20), Ifrit 12111004 (20), Flame Gear 12111005 (30), Fire Strike 12111006 (30).
- 1 (AyumiLove): Flame Gear 30, Fire Strike 30, Element Amplification 20, Ifrit 20, Elemental Resistance 11, Seal 20, Meteor Shower 20.
- 2 (AyumiLove): Fire Strike first.
AP: LUKless (LUK 4, all INT) / Low LUK (level minus 2-5, or 5-45) / Regular LUK = level + 3 (or auto). Maps to MAGE_V (75 regular / 25 lukless); AyumiLove 2008 comment has a "4 str 2 dex" typo meaning INT/LUK.
Sources: https://ayumilovemaple.wordpress.com/2008/10/31/maplestory-knights-of-cygnus-flame-wizard-skill-build-guide-oz/ ; https://www.hidden-street.net/forum/threads/39832-Rasu-s-Blaze-Wizard-Guide ; https://www.hidden-street.net/forum/threads/39208-My-Fail-ish-guide-to-a-blaze-wizard

### 2.4 Wind Archer (1300 / 1310 / 1311) - DEX main, STR sec, bow 145; arrows 2060
Beginner: 10001000-2.
1st (61 SP): Critical Shot 13000000 (20), Eye of Amazon 13000001 (8), Focus 13001002 (10), Double Shot 13001003 (20), Storm 13001004 (20).
- A (SienZ 38597): Storm 1, Eye of Amazon 8, Double Shot max, Critical Shot max, Storm rest.
2nd (121 SP): Bow Mastery 13100000 (20), Bow Booster 13101001 (20), Final Attack 13101002 (30), Soul Arrow 13101003 (20), Thrust 13100004 (20), Storm Break 13101005 (20), Wind Walk 13101006 (10).
- A (SienZ): Storm Break max, Bow Mastery, Wind Walk, Booster 6, Thrust, Soul Arrow, Final Attack 1, rest Focus (Focus is a 1st job skill in WZ here; UNVERIFIED what "rest Focus" means - likely rest into Storm/Soul Arrow).
- B (Mastery first) and C (Final Attack vs Arrow Rain disputes): lists in comments only, UNVERIFIED.
3rd (151 SP): Arrow Rain 13111000 (20), Strafe 13111001 (30), Hurricane 13111002 (20), Bow Expert 13110003 (20), Puppet 13111004 (20), Eagle Eye 13111005 (10), Wind Piercing 13111006 (20), Wind Shot 13111007 (20).
- A (SienZ): Eagle Eye 1, Wind Piercing, then Eagle Eye, save for Storm Arrow (Lv100) and Bow Expert (Lv110). End state Eagle Eye, Wind Shot, Wind Piercing, Hurricane(Storm Arrow), Bow Expert, Strafe, Puppet, rest Arrow Rain.
- B (disputes): Strafe vs Arrow Rain, Final Attack vs Arrow Rain.
AP: DEX main, STR to need ("STR-free bow" until ~65; LowStr = STR=level overtakes at 90 for Metus; hidden-street 39192 comparison). Maps to ARCHER_V (75 pure / 25 str-cap); numeric caps UNVERIFIED (guide gives no table).
Sources: https://www.hidden-street.net/forum/threads/38597-A-Wind-Breaker-guide-by-SienZ ; https://ayumilovemaple.wordpress.com/2008/10/31/maplestory-knights-of-cygnus-irina-archer-of-wind-windbreaker/ (partial) ; https://blog-maplelover.blogspot.com/2012/08/wind-archer-guide.html (post-BB, uses names not in WZ, low trust, do not cite).

### 2.5 Night Walker (1400 / 1410 / 1411) - LUK main, DEX sec, claw 147; stars 2070
Beginner: 10001000-2.
1st (61 SP): Nimble Body 14000000 (10), Keen Eyes 14000001 (8), Disorder 14001002 (10), Dark Sight 14001003 (10), Lucky Seven 14001004 (20), Darkness 14001005 (20).
- A (Ratatosk 39291): Lucky Seven 20, Nimble Body 10, Keen Eyes 8, Disorder 3, Dark Sight 10, Darkness 10.
- B (CaiStiify 43848): Lucky Seven first, Nimble Body, Keen Eyes, Disorder 3, Darkness 7, Dark Sight 10.
2nd (121 SP): Claw Mastery 14100000 (20), Critical Throw 14100001 (30), Claw Booster 14101002 (20), Haste 14101003 (20), Flash Jump 14101004 (20), Vanish 14100005 (10), Vampire 14101006 (20).
- A/B/C (Ratatosk): Flash Jump 20, Claw Mastery 20, Critical Throw 30, Claw Booster 11, Haste 20, Vampire 20; Vanish optional/not recommended. Letters differ in ordering only (exact A/B/C order UNVERIFIED).
- CaiStiify: Vampire only, no Shadow Web discussion.
3rd (151 SP): Shadow Partner 14111000 (30), Shadow Web 14111001 (20), Avenger 14111002 (30), Alchemist 14110003 (20), Venom 14110004 (20), Triple Throw 14111005 (20), Poison Bomb 14111006 (30).
- A (Ratatosk): Poison Bomb 30, Shadow Partner 30, Avenger 30, Triple Throw 20 at Lv100, Venom 20 at Lv110, Alchemist 19, Shadow Web 1.
AP: Dexless (DEX 25, rest LUK, strongest damage), Low-DEX (DEX 30-50, or capped 60-100), Normal (DEX = level x 2). Maps to SIN_V (50/20/30); no numeric table.
Sources: https://www.hidden-street.net/forum/threads/39291-Nightwalker-Guide ; https://www.hidden-street.net/forum/threads/43848-The-Guide-to-Night-Walkers?p=796794 ; https://ayumilovemaple.wordpress.com/2008/10/31/maplestoryknights-of-cygnus-icarut-thief-of-darkness-night-walker/ (list only).

### 2.6 Thunder Breaker (1500 / 1510 / 1511) - STR main, DEX sec, knuckle 148
Beginner: 10001000-2.
1st (61 SP): Quick Motion 15000000 (10), Straight 15001001 (20), Somersault Kick 15001002 (20), Dash 15001003 (10), Lightning 15001004 (20).
- A (AyumiLove 2008-10-20): Lightning 20, Somersault 20, Dash 10, Quick Motion 10, Straight 1.
- B (Philo 41407 Dash): Quick Motion, Straight, Somersault, Dash, Lightning 1.
- C (DajnMonkey 42080 Dash-first / Funded / Standard; Manafai 39017 PQers / Killing sprees / Dashers): per-thread rows UNVERIFIED.
2nd (121 SP): Improve MaxHP 15100000 (10), Knuckle Mastery 15100001 (20), Knuckle Booster 15101002 (20), Corkscrew Blow 15101003 (20), Energy Charge 15100004 (20), Energy Blast 15101005 (20), Lightning Charge 15101006 (20).
- A (AyumiLove): Corkscrew 20, Max HP 10, Mastery 20, Booster 20, Energy Charge 20, Energy Blast 20, Lightning Charge 11.
- B (Philo Booster, recommended by him): Max HP, Mastery, Corkscrew, Energy Charge, Booster, Energy Blast, Lightning Charge 11.
- C (Philo Charge): Booster last, Lightning Charge max.
- D (DajnMonkey bossing/low-HP/standard, all Corkscrew Blow 1 first; Manafai builds 2 and 3 take Lightning Charge, Energy Charge, Energy Blast earlier).
3rd (151 SP): Critical Punch 15110000 (20), Energy Drain 15111001 (20), Transformation 15111002 (10), Shockwave 15111003 (20), Barrage 15111004 (20), Speed Infusion 15111005 (20), Spark 15111006 (20), Shark Wave 15111007 (30).
- A (AyumiLove): Shark Wave 30, Critical Punch 20, Energy Drain 20, Spark 20, Barrage 20, Shockwave 20, Transformation 10, Speed Infusion 11.
- B (Philo): Critical, Shark Wave, Energy Drain, Transformation, Shockwave, Barrage, Speed Infusion, Spark 11.
- C (StawCerz 46361, 2011, old skill set).
AP: DEXless: STR +6 (Lv10-70) then +5 (DajnMonkey). Low DEX: STR 4 DEX 2 per level 11-30, DEX ~60, then STR 6. Normal DEX: DEX = level then 5/1 to 70, 4/1 to 110, 5 STR to 120. Philo: 5 STR/1 DEX Lv10-50, 4/2 Lv51-59, 5/1 Lv60-70 (340 STR/70 DEX at 70). StawCerz: DEX cap 60-80. Maps to PIRATE_V (80/20) plus a dexless variant; BasilMarket TB snippet says 5/1 per level (page 522, not read).
Sources: https://ayumilovemaple.wordpress.com/2008/10/20/maplestory-knights-of-cygnus-hawkeye-pirate-lightning-striker/ ; https://www.hidden-street.net/forum/threads/42080-DajnMonkey-s-Guide-to-a-Thunder-Breaker!-Currently-levels-1-70 ; https://www.hidden-street.net/forum/threads/41407-Philo-s-THUNDER-BREAKER-Guide(UP-TO-LVL70-THE-REST-WILL-BE-ADDED-LATER) ; https://www.hidden-street.net/forum/threads/39017-Manafai-s-1st-and-2nd-job-Thunder-Breaker-Guide ; https://www.hidden-street.net/forum/threads/46361-Complete-guide

### 2.7 Evan (2001, 2200, 2210..2218) - INT main, LUK sec, wand 137 / staff 138
No pre-BB guide gives a numeric per-level list; ordering hints only. AyumiLove pre-BB Evan post has no build ("coming soon"); only the 10-growths FAQ. Best sources are Bright Hub/gameyum and MSprite hidden-street 42950.
Skill books (WZ max):
- Beginner 2001: Three Snails 20011000 (3), Recover 20011001 (3), Nimble Feet 20011002 (3). Jump Down 20011006 in Evan.java has no WZ node (UNVERIFIED).
- 2200 (book 0): Dragon Soul 22000000 (20), Magic Missile 22001001 (20).
- 2210 (book 1): Fire Circle 22101000 (20), Teleport 22101001 (20).
- 2211 (book 2): Lightning Bolt 22111000 (20), Magic Guard 22111001 (20; master 5 without book).
- 2212 (book 3): Ice Breath 22121000 (20), Elemental Reset 22121001 (20).
- 2213 (book 4): Magic Flare 22131000 (20), Magic Shield 22131001 (20).
- 2214 (book 5): Critical Magic 22140000 (15, master 5), Dragon Thrust 22141001 (20), Magic Booster 22141002 (15, master 5), Slow 22141003 (15).
- 2215 (book 6): Magic Amplification 22150000 (15), Fire Breath 22151001 (20), Killer Wings 22151002 (20), Magic Resistance 22151003 (10).
- 2216 (book 7): Dragon Fury 22160000 (10), Earthquake 22161001 (20), Phantom Imprint 22161002 (20), Recovery Aura 22161003 (15).
- 2217 (book 8): Maple Warrior 22171000 (30, master 10), Magic Mastery 22170001 (30), Illusion 22171002 (30, master 10), Flame Wheel 22171003 (30), Hero's Will 22171004 (5).
- 2218 (book 9): Blessing of the Onyx 22181000 (30, master 10), Blaze 22181001 (30, master 10), Dark Fog 22181002 (30), Soul Stone 22181003 (20).
No Spell Mastery / Dragon Blink in this WZ.

Orderings (all variants UNVERIFIED as to exact rows; extracted from the guides):
- A (Bright Hub gameyum.com/maplestory/109742-evan-guide, recommended):
  - 1st: Magic Missile 1, Dragon Soul max, Magic Missile max.
  - 2nd: Teleport 1, Fire Circle max, Teleport max.
  - 3rd: Magic Guard 1 immediately (caps at 5 without the book), Lightning Bolt max.
  - 5th: Magic Flare first.
  - 6th: Magic Booster 1 and Critical Magic 1 first, then Critical/Booster/Thrust, Slow last.
  - 7th: Fire Breath 1, Killer Wings 1, Magic Amplification max.
  - 8th: Earthquake, Dragon Fury.
  - 9th: Illusion / Flame Wheel / Magic Mastery first, Maple Warrior and Hero's Will last.
  - 10th: Dark Fog 1 first, then Dark Fog/Blaze, Soul Stone last.
- B (MSprite hidden-street 42950, 10 June 2010):
  - Beginner: Three Snails Lv2-4, Nimble Feet Lv5-7.
  - 1st: Magic Missile 3 per level (Lv10-15) to 18, +2 to 20 at Lv16; Dragon Soul 1 at Lv16 then 3/level; quest SP into Dragon Soul.
  - 2nd: Fire Circle 18, then 20 at Lv27; Teleport 1 at Lv27 then 3/level; quest SP into Teleport.
  - 3rd: Lightning Bolt 18, then 20 at Lv37; Magic Guard 1 at Lv37 then 3/level; quest SP into Magic Guard.
  - A commenter suggests capping actives at 19 for the MP difference.
- C (hidden-street 47039): mastery skills (3rd growth Magic Guard, 9th Magic Mastery) maximized first; Evan can max everything, a shortfall means missed quests.
Why per-book SP matters: growth 1 has 40 max SP in the book but only ~33 from levels/changeJob, quest SP (Dragon Soul +3 at Lv15, Magic Missile +4 at Lv20, Teleport +1/+2, Fire Circle +1/+3 etc. per ayumilove.net/?p=34309 V1, which is modern, use only for quest SP amounts) covers the rest. The quests agent maps these.
AP: INT main, LUK sec. Regular LUK = level+2 (MSprite) or +3; low LUK 40/60; LUKless = LUK 4, all INT (Bright Hub). Maps to MAGE_V 75/25.
Growth levels (GMS: 10, 20, 30, 40, 50, 60, 80, 100, 120, 160): UNVERIFIED in repo.
Sources: https://gameyum.com/maplestory/109742-evan-guide ; https://www.hidden-street.net/forum/threads/42950-MSprite-s-Evan-Guide ; https://www.hidden-street.net/forum/threads/47039 (title not captured) ; https://ayumilovemaple.wordpress.com/2009/11/20/ (Evan FAQ, no build).

## 3. Gear notes (Character.wz reqJob, Item/Equip checked in repo WZ)
- No Cygnus/Aran/Evan-specific reqJob bits. Bits: 1 warrior, 2 mage, 4 bowman, 8 thief, 16 pirate, 0 any. Cygnus lines use the Explorer class bit; Aran = warrior (21 % 10 = 1); Evan = mage (22 % 10 = 2).
- Weapon item types (id/10000): 130-133 1H sword/axe/blunt/dagger, 137 wand, 138 staff, 140-144 two-handed sword/axe/blunt/spear/polearm, 145 bow, 146 crossbow, 147 claw, 148 knuckle, 149 gun. WZ reqJob: 137/138 = 2; 144 polearm = 1 (47 items, plus 31 with 0); 145 = 4; 147 = 8; 148 = 16; 130-132/140-143 = 1.
- Per class:
  - Dawn Warrior: 1H/2H sword (130/140); Aran: polearm 144; Evan: wand 137 / staff 138; Blaze: wand/staff; Wind Archer: bow 145 + arrows 2060; Night Walker: claw 147 + stars 2070; Thunder Breaker: knuckle 148.
  - Whether the server restricts Cygnus to the Explorer-equivalent weapon types: UNVERIFIED; guides say yes (e.g. DW swords only).
- Evan dragon equips (Character.wz/Dragon, String.wz/Eqp.img.xml "Dragon"): Mask 1942000/1/2 (Silver/Gold/Reverse), Pendant 1952000/1/2, Wings 1962000/1/2, Tail 1972000/1/2. All reqJob 2, reqLevel 20/50/120, no stat requirement, tuc 3, islot "Tm" in WZ. Slots -1000/-1001/-1002/-1003 via `ItemConstants.getDragonSlot`; `ItemConstants.isDragonItem` covers 1940000-1979999; `canWearEquipment` allows only `isEvan(job)`. Bot gear/slot logic (`BotBuild.SLOTS`, `BotGear`) must add the four dragon slots for Evan (and not treat islot "Tm" as a mount). Stat lines: sample incPDD 10 / incMDD 15 on Gold Mask; others not read (UNVERIFIED).
- Mounts: Cygnus-only 1902005-7 and 1912005 (`ItemId.isCygnusMount`), Explorer 1902000-2 and 1912000. Evan's own dragon mount: UNVERIFIED.
- `BotGear` line ~286 `weaponFits` uses `job/100 % 10` (OK for new jobs). `BotTrade` ~669/678 and any other `1 << (job/100 - 1)` is wrong for 11xx/21xx/22xx (flag in 1.2 #9). `BotBuild.GEAR` is keyed by `job/10` and holds `Gear(reqJob bit, weapon types, ammo)`: add 111..151, 211, 221 with the bits above.
- Evan Sly's book shop (shop 2080001, Leafre) and Tulcus's scroll shop (1052104) exist (db/data/166-evan-shops-data.sql). Cash mastery books (Magic Guard / Magic Booster / Critical Magic) at Sly per docs/work-plan/EVAN-CASH-MASTERY-BOOKS-SPEC.md: 250k / 500k / 500k mesos, level 30 / 60 / 60.

## 4. Skills needing books or quests (brief, quest agent maps details)
- Evan: Magic Guard 22111001 (master 5 without book; book at Sly, 250k, Lv30), Magic Booster 22141002 and Critical Magic 22140000 (master 5 without book; Sly 500k, Lv60). 4th-level master books for Maple Warrior 22171000, Illusion 22171002, Blessing of the Onyx 22181000, Blaze 22181001 (master 10). Repo seeds the master-5 values via `seedEvanMasterLevelSkills`. Quest SP per growth (Dragon Soul +3 at Lv15, Magic Missile +4 at Lv20, Teleport +1/+2, Fire Circle +1/+3 and more) is needed to max a growth.
- Aran: 4th-job master levels for Over Swing 21120002, High Mastery 21120001, Freeze Standing 21121003 (master 10). Quest-granted skills per guides: Combo Ability Lv13, Polearm Booster Lv22, Combo Smash Lv45, Final Charge Lv54 (exact quest ids UNVERIFIED). Hidden Full Swing / Over Swing Double/Triple are server-handled in `AssignSPProcessor`.
- Cygnus: Brandish (DW Lv100), Advanced Combo (DW Lv110), Barrage (TB Lv100), Speed Infusion (TB Lv110), Storm Arrow/Hurricane (WA Lv100), Bow Expert (WA Lv110), Triple Throw (NW Lv100), Venom (NW Lv110) are guide-stated level unlocks (UNVERIFIED in repo). Cygnus has no 4th job in this WZ, so no 4th-job master books.
- Bots: one Explorer rule applies (SP saved until level), plus a "save SP until level X" gate that Explorer 3rd job 4th-job-style skills may not need.

## 5. Source quality notes
- Pre-BB, fetched OK: AyumiLove wordpress 2008-2009 posts (Aran, DW/BW/WA/NW/TB lists, TB full orders); hidden-street.net threads 38597, 39017, 39022, 39208, 39291, 39832, 40186, 41172, 41316, 41407, 41448, 42080, 42950, 43848, 46361, 47039; Bright Hub/gameyum Evan.
- Failed: StrategyWiki (403), web.archive.org (blocked), www.dexless.com (ENOTFOUND; non-www gives 2018 modern DW guide), thefullwiki.org (timeout), BasilMarket TB (522), digitaltq Aran/Evan pre-BB pages (404/no content; Explorer pages exist but not these).
- ayumilove.net Aran/Evan/DW/NW/TB pages are post-Chaos modern, not pre-BB; used only for quest-SP info.
- A WebFetch summarizer sometimes garbled names; names above were mapped to WZ manually.
- Hidden-street thread 47039 title and the exact 2009/11/20 Ayumilove Evan URL path were not captured in full.

## 6. Not verified (list)
`Character.getRemainingSp(int)` book indexing; Evan growth levels in repo; Aran polearm-only / Evan wand-staff-only enforcement; Cygnus weapon restrictions; Evan dragon equip stat lines beyond Gold Mask; TB 3rd-job variants beyond AyumiLove/Philo/StawCerz; exact rows for Blaze/Rasu builds A-D, TB DajnMonkey/Manafai builds, Doyo 1st job; Wind Archer numeric AP caps.
