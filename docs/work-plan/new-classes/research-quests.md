# Evan / Aran / Cygnus: quest map for the bots

Read-only research, repo `D:/games/MapleStory/Server/Cosmic`. Sources: `wz/Quest.wz/{Check,Act,QuestInfo,Say}.img.xml`, `scripts/quest/*.js`, `scripts/npc/*.js`, `wz/Map.wz` (NPC/mob placement), `wz/String.wz`, `docs/work-plan/{STATUS,V84-OPEN-ITEMS,V84-QUEST-SWEEP,research-server-systems,bot-money,EVAN-CASH-MASTERY-BOOKS-SPEC}.md`, `docs/work-plan/tickets/39-evan-chain-walk.md`. Sizing: S = hours, M = 1-2 days, L = several days / needs client RE. Anything not confirmed is marked UNVERIFIED. Quest dumps came from a scratch indexer over the WZ xml (not in the repo).

## Bottom line

1. All three classes advance by quest SCRIPTS, never by level-up. Evan 22100-22109 (10 advances), Aran 21101/21201/21302/21401 (4), Cygnus 20101-20105 / 20201-20205 / 20311-20315 / 20408 (4, Cygnus has a 4th job at lv120). Each script ends in `qm.changeJobById(..)` or `getPlayer().changeJob(..)`.
2. Evan advances after lv68 (2215..2218 = 22106..22109) do NOT depend on the story chain (22500+, 22583). Their only gates are job, level and the previous advance quest at state 2 (Check.img, verified for all ten). 22583 blocks the story, not the job.
3. `Character.changeJob` (`src/main/java/client/Character.java:1181`) has no level/quest/DB gate, so a bot can be advanced directly, exactly as `JobAdvance.advance` does for Explorers (`JobAdvance.java` ~166). It recreates the Evan dragon from the job id (not from quest state), gives SP/AP/HP/MP.
4. What skipping costs: Evan quest `sp` rewards (28 reward nodes, all Evan) and quest-granted skills (Echo of Hero 20011005 via 22300, Monster Rider 20011004 via 22402); Aran starter skills (given ONLY by the 217xx quests while `USE_FULL_ARAN_SKILLSET: false`, `config.yaml:355`); the advance medals/weapons (Cygnus 1302077 + 11420xx medals, Aran 1142129-1142132); `resetStats()` calls in the scripts; quest records that later quests require.
5. Cygnus is the cheapest to add (cap 120, all skills by SP, no quest-granted skills required). Aran is the riskiest: with the full-skillset flag off, a directly-advanced Aran has ZERO combo skills unless the bot teaches them itself (or the flag is turned on). Evan needs the SP shortfall solved (see Evan section) plus the dragon handling.
6. Nothing in `src/main/java/server/bot` touches quests (only `BotLoot.java:118,192` quest-item pickup filter). `docs/work-plan/BOT-WORLD-PLAN.md:37` "No quests", `:76` "Cygnus, Aran and Evan stay quest-driven". Real quest-walking for these three classes is a new subsystem (L each); the skip route is S-M each.

## 1. EVAN

### 1.1 Advances (all scripted, `scripts/quest/2210x.js`)

Mechanism: Check.img start NPC Mir 1013000 (dragon, placed on no map), `normalAutoStart=1`, `autoStart=1`, no endscript, empty Act/Say. Autostart quests skip the NPC-nearby test (`net/server/channel/handlers/QuestActionHandler.java` ~85-95; there is also a special case `npcId == MIR && player.getDragon() != null` returns true). Script then does `qm.changeJobById(job)`, `qm.forceStartQuest(); qm.forceCompleteQuest();`. Level and job are checked inside the script.

| quest | min level | from job | to job | prereq (Check.img) | script |
|---|---|---|---|---|---|
| 22100 | 10 | 2001 | 2200 | 22007 state 2 | `22100.js` (also `resetStats()`) |
| 22101 | 20 | 2200 | 2210 | 22100 state 2 | `22101.js` |
| 22102 | 30 | 2210 | 2211 | 22101 | `22102.js` |
| 22103 | 40 | 2211 | 2212 | 22102 | `22103.js` |
| 22104 | 50 | 2212 | 2213 | 22103 | `22104.js` |
| 22105 | 60 | 2213 | 2214 | 22104 | `22105.js` |
| 22106 | 80 | 2214 | 2215 | 22105 | `22106.js` |
| 22107 | 100 | 2215 | 2216 | 22106 | `22107.js` |
| 22108 | 120 | 2216 | 2217 | 22107 | `22108.js` |
| 22109 | 160 | 2217 | 2218 | 22108 | `22109.js` |

- Level cap 200 (`Character.java:5462`, only Cygnus is 120). `levelUpGainSp` gives SP; `changeJob` adds +1 SP, +2 when the target job has the extra-SP rule (`hasSPTable` Evan, or jobId%10==2).
- Confirmed: no advance reads quests 22500+ (checked the raw Check entries of all ten). Quest 22583 (kill Safe Guard 9300389 on 922030011 via portal script `enterBlackBC`) only blocks the story chain.
- Tutorial gate: 22100 needs 22007 completed (Utah's "Collecting Eggs"). Ticket 39 (`docs/work-plan/tickets/39-evan-chain-walk.md`) proved 22004/22005/22007's items (4032498, 4032449, 4032451) have no drop source. STATUS.md:58 says creation to advancement "Works", i.e. the gap may be patched since; UNVERIFIED which. Irrelevant for the skip route (`changeJob` ignores it), decisive for a quest-walking route.
- `BotSeed` today skips Maple Island (levels to the first-job level and warps to town). The Evan equivalent skips the farm tutorial.

### 1.2 Tutorial (job 2001, lv 2-9)

| id | name | start -> end | ask |
|---|---|---|---|
| 22000 | Strange Dream | Anna 1013100 @100030101 -> Utah 1013101 @100030102 | talk |
| 22001 | Feeding Bull Dog | Utah -> Bull Dog 1013102 @100030102 | Dog Food 4032447 |
| 22002 | Sandwich for Breakfast | Utah -> Anna | talk |
| 22003 | Delivering the Lunch Box | Anna -> Gustav 1013103 @100030300 | item 4032448 |
| 22004 | Fixing the Fence | Gustav | Thick Branch 4032498 x2-3 (script points at mob 130100) |
| 22005 | Rescuing the Piglet | Gustav | Piglet 4032449 |
| 22006 | Returning the Empty Lunch Box | Gustav -> Anna | item 4032450 |
| 22007 | Collecting Eggs | Utah (endscript `q22007e`) | Egg 4032451 |
| 22008/22009/22010 | Chasing the Foxes / Verifying the Farm / Strange Farm | Utah/Gustav | kill Treacherous Fox 9300385 x5 @100030103; Pig 1210100 x10; hang off 22007, not needed for 22100 |

### 1.3 Story chain (job 2200+; ask = the mobs/items in Check.img)

All quests below start with Mir (1013000) unless named. Rewards include Evan `sp` (SpAction, `server/quest/actions/SpAction.java`).

| quests | lv | content (NPC @map) | note |
|---|---|---|---|
| 22500-22511 | 10-17 | Baby Dragon Awakens (Pig 1210100 x15), Hay 4032452 x2, Pork 4032453 x5 (Pig drop, changeSet 159), Milk 4032454 (Dairy Cow 1013105 @100030310), Strange Pig 1210111 x10 @100030320, letter to Chief Stan 1012003 @100000000, Orange Mushroom Cap 4000001 x10 | sp at 22500, 22506, 22509, 22510, 22511 |
| 22512-22522 | 18-20 | Rina 1010100, Stan, Power B. Fore's training @100010000: Cynical Orange Mushroom 9300274 x25/x40, Trainee Spore 9300386 x50 @910060100, Ribbon Pig 1210101 x75 @910060000, Blue Mushroom Cap 4000009 x10 | sp at 22518, 22521 |
| 22523-22533 | 20-28 | Luke 1040000 @106010100, Bruce, Perion guard (Horny Mushroom 2110200 x50), Annoyed Zombie Mushroom 2230131 x50, Wild Boar 2230112 x50 @101030001, Sabitrama 1061005 @105040300; 22530 gate record 22597 written by `scripts/npc/1022107.js` (fixed `3000e03d1`) | 22524 sp job 2210 |
| 22534-22547 | 28-38 | Kerning investigations (Alex, Jay stirge wing x25), Grendel 1032001 @101000003, Where's the Book 1-5 (22541-22545), Winston 1022006 @101030401 (Fire Boar 3210100 x60) | 22547 sp job 2211 |
| 22548-22559 | 35-45 | Doll Left Behind 1063018 @910050300, Chief Stan test, Camila kidnapping, golem quests; 22556/22557 gated on record 22598 (`scripts/portal/evanDollGR.js`, door `106010102/portal/8`); `106010101/portal/5` -> `evanGolemDoor.js` | |
| 22560-22579 | 40-60 | Curse Eye 3230100 x75, Cursed Doll 4000031 x10, Onyx dragon, Chief Tatamo 2081000 @240000000, Hidden Brick 2012034 @200080601, Grendel/John/Teo/Olaf 1002101 @104000000/Riel 1081100 @110000000, Black Shadow 1013202, Shammos 2022003 @211000001, Hidden Rock 2030015 @211040400, Completed Sail (Olaf) | NPC 1013202 placed on no map in v84 either: NOT A DEFECT per V84-QUEST-SWEEP |
| 22580-22581 | 62 | Slumbering Dragon Island; start needs record 22599=2 (`scripts/map/onUserEnter/onSDI.js`) | route now live: `enterBlackFrog.js`, `enterSDI.js` (both 2026-08-19) |
| 22582 | 67 | Secret Org 3rd Mission, Hiver 1013203 @922030000; Free Spirit 4000144 x50; endscript `q22582e` | |
| **22583** | 68 | Releasing the Free Spirits: kill Safe Guard 9300389 x1, only on 922030011 (QuestInfo names 922030010) | needs portal `220011000/portal/4` -> `scripts/portal/enterBlackBC.js` (written, `e77b3e7ed`) |
| 22584 | 68+ | Door Block 9300390 x1 @922030022 | same portal script |
| 22585-22596 | 68-70 | Map of Turtle Island 4032472, Captain Hwang 2092001 @251000000 (Captain 7130104 x50, Kru 6130208 x50), records 22605/22604/22601 (island scripts), Afrien 1205000 @914100021, Lisa/Robeira/Marcel, 22596 Rage (Gentleman 9300393, hook-spawned on 922030001 per V84-OPEN-ITEMS) | |
| 22602/22603 | 80/120 | After Shedding 1/2, Mir, startscript | |
| 22300 | 200 | Hero's Succession (Afrien 1205000 @914100021): grants skill 20011005 Echo of Hero + Hero's Successor item | quest-granted skill |
| 22400-22413 | 50-120 | Mount chain: Grendel @101000003, Kenta 2060005 @230000003, Seal Skin 4000155, Seruf Pearl 4032474 (area boss `scripts/event/AreaBossSeruf.js`), meso costs 10M-120M. 22402 Meeting the Dragon Rider: PlayerNPC 9901000 @102000004 (seeded, changeSet 163/165), grants 20011004 Monster Rider | |

STATUS.md:59 and V84-OPEN-ITEMS rows R01/R02/R03 describe the "hard stop at 22583". Those portal scripts now exist in `scripts/portal` (written 2026-08-19, after STATUS.md's 09-11 timestamp is... STATUS.md is dated 2026-09-11 and still says stopped, so UNVERIFIED whether the chain now walks through; the files exist and are named in the open-items rows). Remaining SDI-island gaps listed: `enterSnowDragon`, `move_SDIRit`, `stopIceWall2`, `summonIceWall`, `move_RitSDI`.

### 1.4 Evan skills: SP versus quests

- Job skills are learned with SP (`client/processor/stat/AssignSPProcessor.java` ~60-110). Per-skill cap = `getMaxLevel()`, except fourth-job skills capped at master level; `Skill.isFourthJob()` (`client/Skill.java:55-71`) is a hardcoded 5-id list for Evan (22111001, 22140000, 22141002, 22171000-ish by job 2217/2218 rule). Open item in V84-OPEN-ITEMS section 2.
- Evan has a 10-slot SP book. Quest `sp` rewards pay the book of the target job: 28 reward nodes in Act.img, all in 225xx (e.g. 22500 job 2200, 22524 job 2210, 22547 job 2211). Skipping the story loses these (about 1 SP each, UNVERIFIED exact total; count 28).
- Skills by job: 2200 Dragon Soul 22000000, Magic Missile 22001001; 2210 Fire Circle 22101000, Teleport 22101001; 2211 Lightning Bolt, Magic Guard (m5); 2212 Ice Breath, Elemental Reset; 2213 Magic Flare, Magic Shield; 2214 Critical Magic (m5), Dragon Thrust, Magic Booster (m5), Slow; 2215 Magic Amplification, Fire Breath, Killer Wings, Magic Resistance; 2216 Dragon Fury, Earthquake, Phantom Imprint, Recovery Aura; 2217 Maple Warrior (m10), Magic Mastery, Illusion (m10), Flame Wheel, Hero's Will; 2218 Blessing of the Onyx (m10), Blaze (m10), Dark Fog, Soul Stone (`wz/Skill.wz/22xx.img.xml`, names `wz/String.wz/Skill.img.xml`).
- Quest-granted skills only: Monster Rider 20011004 (22402), Echo of Hero 20011005 (22300). Neither affects combat. No Evan quest script uses `teachSkill` (grep of 22xxx scripts).
- Known skill defects (not quest related, affect bot combat): Magic Resistance unimplemented, Dragon Fury inert, Power Explosion excluded (V84-OPEN-ITEMS section 2).

### 1.5 Evan skill/mastery books

- 4 skill books: 2280026 Flame Wheel, 2280027 Magic Mastery, 2280028 Dark Fog, 2280029 Soul Stone. Mastery books 2290140-2290152 (Illusion, Flame Wheel, Magic Mastery, Blaze, Dark Fog, Soul Stone, Blessing of the Onyx at 20/30) plus cash-only Magic Guard 2290162, Magic Booster 2290163, Critical Magic 2290164. About 17 books total (V84-OPEN-ITEMS:128,146; String.wz Consume.img).
- Sly 2080001 (Leafre 240000002, `!masteryshop`) sells 172 mastery books (4th job + Evan) at 5M each, and the 3 cash books at 250k / 500k / 500k (levels 30 / 60 / 60) (`docs/work-plan/bot-money.md:15`, `EVAN-CASH-MASTERY-BOOKS-SPEC.md`, ticket `80-evan-cash-mastery-books-at-sly.md`). Bot shop code calls `ShopFactory.getInstance().getShop(id)` + `Shop.buy` with no distance check; no bot code buys books today (grep `server/bot` for mastery finds only fight math and `BotActs.java:161` packet note).
- Books are items, not quests, so they work for a skipped bot; the money plan, not the quest plan, must budget them.

## 2. ARAN

### 2.1 Tutorial (Rien, job 2000)

| id | name | NPC @map | ask |
|---|---|---|---|
| 21000 | Find the Missing Kid 1 | Athena Pierce 1209000 @914000100 -> Lost Kid 1209006 @914000300 | talk |
| 21001 | Find the Missing Kid 2 | end Athena 1209007 @914000500, `q21001e` | Lost Child 4001271 |
| 21010 | The Return of the Hero | Puka 1202001 @140090100 | Rien Red Potion |
| 21011 | The Missing Weapon | Puen 1202002 -> Puir 1202003 @140090200 | |
| 21012 | Abilities Lost | Purun 1202004 @140090300 | kill Tutorial Muru 9300383 x2 |
| 21013 | A Gift for the Hero | Putzki 1202005 @140090400 | Bamboo 4032309 + Wood 4032310 |
| 21014 | Lilin's Account | Lilin 1201000 @140000000 (lv5) | |
| 21015/16/17 | Basic Fitness Training | Lilin | Murupa 100131 x5 @140020000, Murupia 100132 x8 @140020100, Murumuru 100133 x10 @140020200 |
| 21018 | Basic Fitness Test | Lilin | Murukun 100134 x3 @140010200 |

Creator exists (`client/creator/novice/LegendCreator.java`, start `MapId.ARAN_TUTORIAL_START=914000000`), unused by bots.

### 2.2 Advances (all scripts)

| advance | quests | lv | NPC @map | ask | script facts |
|---|---|---|---|---|---|
| 2000 -> 2100 | 21100 The Five Heroes -> **21101** The Polearm-Wielding Hero | 10 | Lilin 1201000 -> Giant Polearm 1201001 @140000000 | talk; 21101 prereq 21100:2 | `21101.js`: 1 free equip slot, `gainItem(1142129)`, `changeJobById(2100)`, `resetStats()`, teaches 21000000 Combo Ability (m10) + 21001003 Polearm Booster (m20) ONLY if `USE_FULL_ARAN_SKILLSET`; `completeQuest()` |
| 2100 -> 2110 | 21200 In Search of Its Rightful Owner (Lilin -> Maha 1201002) -> **21201** The Mirror of Desire (end at Maha; endpre 21202:2) with 21202 In Search of the Ultimate Weapon (Sir Blacksmith 1203000 @108000700) | 30 | | Sign of Acceptance 4032311: Check says x15, script requires 30 (mismatch, UNVERIFIED which is live); drop from Scarred Bear (V84-OPEN-ITEMS:132) | `21201.js`: canHold 1142130, `changeJobById(2110)`, teaches 21100000/21100002/21100004/21100005 only if FULL_ARAN_SKILLSET |
| 2110 -> 2111 | 21300 (Lilin -> Maha) -> 21301 Catch that Thief (Thief Crow 9001013 x1 @108010700/108010702) -> **21302** Making Red Jade (end), with 21303 Friendship with Yeti (Tititi 1203001 @108010701; Red Jade 4032339 dropped by Thief Crow, `152-drop-data.sql:11442`) | 70 | | Red Jade 4032312 via Maker (`112-makerrecipe-data.sql:104-106`: 4005004, 4020007 x3, 4020000 x3) | `21302.js`: 1142131, `changeJobById(2111)`, teaches 21110002 Full Swing only if FULL_ARAN_SKILLSET |
| 2111 -> 2112 | 21400 -> **21401** Taming the Polearm | 120 | Maha | kill Uncontrollable Maha 9300xxx / 9001014 @914020000 via event `MahaBattle` (`scripts/event/MahaBattle.js`, `startInstance`) | `21401.js`: 1142132 + item 2280003 (Maple Warrior book), `changeJobById(2112)`, no skill teach |

All four are plain quest scripts, level cap 200.

### 2.3 Skill-granting quests (matter while `USE_FULL_ARAN_SKILLSET: false`)

| quest | skill | notes |
|---|---|---|
| 21703 Train or Die 3 | Combo Ability 21000000 (m10) | `teachSkill` |
| 21720 The Puppeteer's Warning | Polearm Booster 21001003 (m20) | |
| 21733 | Polearm Mastery 21100000 (m20) | lv31 |
| 21734 | Combo Drain 21100005 (m20) | lv37 |
| 21740 | Combo Smash 21100004 (m20) | lv45 |
| 21748 | Final Charge 21100002 (m30) | lv54 |
| 21758 Neinheart's Thanks | Full Swing 21110002 (m20) | lv70, job 2111/2112 (Act.img) |
| 21500 Weapon Acknowledges Its Owner | Echo of Hero 20001005 | lv200, job 2112 |
| 21604 Wolf Mount (Scadur 2020007 @211000000) | Monster Rider 20001004 | chain 21600-21618 |

217xx chain: 21700 New Beginnings (Puo 1202006 @140010100), 21701-21703 Target Slime/Orange Mushroom/Pig 9300341-9300343 x15 @914010000/100/200, 21704 Baby Steps, 21705-21718 informant assignments (Tru 1002104 @104000004 etc.), 21719-21732 Puppeteer cave (Puppeteer 9300344), 21733-21758 seal-stone chain over Victoria/Orbis/Mu Lung/Ellin, 21766/21767 John. Several kill mobs have no Map.wz placement (9101000-9101002, 9300344-9300346, 9300348, 9300351), likely PQ/script spawns, reachability UNVERIFIED.

- `Skill.isFourthJob` for Aran = `job % 10 == 2` (2112 skills cap at master level; unlearned skills cannot be raised). Behavior of the client skill window for a skill the player never received: UNVERIFIED.
- Without the flag, an Aran skipped past the 217xx chain has no combo skills at all, so it is not an Aran in combat terms. Options: (a) set `USE_FULL_ARAN_SKILLSET: true` (config, but the flag also changes real players' progress, owner decision), (b) have the bot seeder call `Character.changeSkillLevel` for the eight starter skills at the matching level (S).

### 2.4 Aran skills and books

- 2100: Double Swing 21000002, Combo Ability 21000000, Combat Step 21001001, Polearm Booster 21001003. 2110: Triple Swing 21100001, Polearm Mastery 21100000, Final Charge 21100002, Body Pressure 21101003, Combo Smash 21100004, Combo Drain 21100005. 2111: Full Swing 21110002, Combo Critical 21110000, Final Cross 21110003, Snow Charge 21111005, Rolling Spin 21110006, Smart Knockback 21111001, Combo Fenrir 21110004. 2112: Maple Warrior 21121000, Over Swing 21120002, High Mastery 21120001, Final Blow 21120005, Freeze Standing 21121003 (all m10), High Defense 21120004, Combo Tempest 21120006, Combo Barrier 21120007, Hero's Will 21121008 (`wz/Skill.wz/21xx.img.xml`).
- Books (String.wz Consume.img): skill books 2280013 Final Blow, 2280014 High Defense, 2280015 Combo Tempest, 2280016 Combo Barrier; mastery books 2290126-2290139 (Over Swing, High Mastery, Freeze Standing, Final Blow, High Defense, Combo Tempest, Combo Barrier, 20/30 each); Maple Warrior book 2280003 (given by 21401 and `JobAdvance.SKILL_BOOK_ITEM`). Sly sells the 4th-job mastery books at 5M.

## 3. CYGNUS

### 3.1 Intro and advances

| step | quests | lv | NPC @map | ask / script facts |
|---|---|---|---|---|
| Tutorial | 20010 Welcome to Ereve (Kimu 1102004 @130030001 -> Kizan 1102005 @130030002; `scripts/map/onUserEnter/130030000.js` sets record), 20011 (kill Tutorial Tino 9300328), 20012 (Kinu 1102006 @130030003, Tiv 100121 x2, Tiv's Feather 4000483), 20013 (Kia 1102007), 20014 (Kisha 1102008 -> Cygnus), 20015 Greetings, 20016 Neinheart intro (Neinheart 1101002 @130000000), 20017-20019 Kiku 1102000 @130010000 (Timu 100122 x8, Tiru 100123 x10, Tiguru 100124 x3), 20020 5 Different Paths (lv10, warps 913040100) | 1-10 | | creator `NoblesseCreator`, start `STARTING_MAP_NOBLESSE=130030000` |
| 1st job | 20100 Time to Choose (Neinheart; `forceStart/Complete`) then 20101 Dawn Warrior (Mihile 1101003), 20102 Blaze Wizard (Oz 1101004), 20103 Wind Archer (Irena 1101005), 20104 Night Walker (Eckhart 1101006), 20105 Thunder Breaker (Hawkeye 1101007), all @130000000 | 10 | | `20101.js`: `canGetFirstJob`, gives weapon 1302077 + medal 1142066, `changeJob(DAWNWARRIOR1)`, `resetStats()`; each requires 20100:2 |
| 2nd job | 20200 (Neinheart startscript) then exam quests 20201-20205 (Proof of Exam 4032096-4032100 x15) | 30 | | script blocks if `getRemainingSp() > (level-30)*3` ("too much SP"); `changeJob(X2)`; medal 1142067 |
| 3rd job | 20300 The Lost Treasure (Neinheart), 20301-20305 Master of Disguise (click disguised NPCs 1104100-1104104 on Ereve via `scripts/npc/11041xx.js`, kills mob 9001009; The Lost Treasure 4032101-4032105), 20306-20310 Ereve Investigation Permit (Dark Crystal 4005004), 20311-20315 Shinsoo's Teardrop | 70 | | `changeJob(X3)`, medal 1142068; same SP check `(level-70)*3` |
| 4th job | 20400 (Neinheart), 20401 (Jade 2020006 @211000000), 20402 (Spiruna 2032001 @200050001, Black Scale 4001207), 20403 (Tatamo 2081000 @240000000 -> Nix 2081012 @240020600), 20404 (kill Manon 8180000, Griffey 8180001), 20405 (Frightening Marble, 2081013 @924010000), 20406, 20407 (Shinsoo 1104208 @913030000; Black Witch 9001010 spawned by Eleanor via `scripts/npc/1104201.js`), **20408** Chief Knight of the Empress (Cygnus 1101000) | 120 | | `20408.js`: if jobId%10==1 `changeJobById(jobId+1)`, medal 1142069 |

- Cygnus cap 120: `Character.getMaxClassLevel()` `isCygnus() ? 120 : 200` (`Character.java:5462-5463`). A level-120 Cygnus is complete; 4th job at 120 means the 4th-job quest is the last job step.
- `changeJob` for Cygnus adds +7 AP after the first job and extra SP differs; this is built in.
- Jobs exist: `Job.java` DAWNWARRIOR1-4 (1100, 1110, 1111, 1112) and the other four lines.

### 3.2 Open question on the normal start flow

`Check.img/20100` requires quests 20000:2 and 20001:2, but 20000 carries `end=2009010100` (expired, `EndDateRequirement` refuses it) and nothing in `scripts/` completes them. The real flow therefore may not allow 20100 by `canStart` (UNVERIFIED in play, `Quest.canStart` ~292). The v84 tutorial 20010-20020 may instead be the live path. Bots that skip via `changeJob` avoid it entirely.

### 3.3 Other Cygnus quest-granted items/skills

Monster Rider 10001004 via 20505/20523 (Kiridu 1102002 @130010220, Mimiana saddle chain 20500-20528; most are expired `end 2008120200`, new chain 20520-20531); 20601-20615 skill quests (11111004 etc., master 10-20). None is needed for a job advance. All first-to-fourth-job skills are learned by SP.

## 4. Can a bot skip the quests?

| question | answer | evidence |
|---|---|---|
| Can the server call `changeJob` for a bot? | Yes, any job id, no level/quest check, no DB save in the function itself | `Character.java:1181`; `JobAdvance.java` ~166 already does it for Explorers |
| What calls changeJob for 1000->1x00 / 1x10 / 1x11 / 1x12? | quest scripts 20101-20105 (lv10), 20201-20205 (lv30), 20311-20315 (lv70), 20408 (lv120); `changeJob` has no other caller for Cygnus | `scripts/quest/*.js` |
| Evan dragon? | `changeJob` removes the old dragon and `createDragon()` for hasSPTable jobs except 2001 (~lines 1286, 1305); depends on job id, not quest state | `Character.java` |
| Evan SP | `changeJob` +1/+2 SP; level-up SP via `levelUpGainSp` (~6425). The ~28 quest `sp` rewards are lost. UNVERIFIED how large the gap is in practice | `SpAction.java` |
| Aran skills | lost unless the flag is on or the bot teaches them | `config.yaml:355`, `ServerConfig.java:200` |
| Quest records | `Quest.canStart` needs previous quest state; later quests (22500 needs 22100:2, 22101 needs 22100:2, etc.) will not start for a bot without the record. Only matters for walking the story | `Check.img` |
| Cygnus SP check | the quest scripts refuse if SP is unspent; direct `changeJob` has no such check but the bot's build planner must spend SP | `20201.js`, `20311.js` |
| Resets | quest scripts call `resetStats()` on first job; `changeJob` alone adds job AP only | `22100.js`, `20101.js`, `21101.js` |
| Things that would break | Evan: 2200+ SP-book allocation if the bot has a jobless SP book (check `GameConstants.getSkillBook`); Aran: no combo skills; Cygnus: nothing combat-relevant. Items from scripts (medals, 1302077, 1142129-1142132, Aran's 2280003) are cosmetic except 2280003 (Maple Warrior book for 4th job) |

Recommended: skip route for all three (plus completion records optional via `forceCompleteQuest`). It mirrors the owner decision already taken for Maple Island ("bots skip the island", `BotSeed.skipIsland`/`place`).

## 5. Bot-side reuse and work items

Reusable in `src/main/java/server/bot` and `client`:

- `JobAdvance.java` (client): explorer-only; `levelNeeded` (first job 10, mage 8, then 30/70/120), `blocker()` messages, `FOURTH_JOB_SKILLS`, `SKILL_BOOK_ITEM 2280003`, `chr.changeJob(target)`. Extend job tables rather than rewrite.
- `BotSeed.seed/place/skipIsland`, `BotSolo.job` (~689-715, JobAdvance polling), `BotCreate` (`BeginnerCreator.createCharacter` ~405, `Plans/BRANCHES` explorer lines only, `MakeCharInfoValidator.explorer`), `BotBuild.spend` (only job 100/110 implemented, `BotBuild.java:52`).
- Creators already written: `client/creator/novice/{EvanCreator,LegendCreator,NoblesseCreator}.java` (no bot caller).
- PQ bots (BotKpq/BotLpq/BotHpq) are the only "scripted event" pattern; reusable as a template for a quest walker.
- Nothing to reuse for quests: no accept/complete code in `server/bot`; only `BotLoot.java:118,192` pickup of quest items.

| # | work item | class | size |
|---|---|---|---|
| 1 | Add Cygnus 6 start jobs (1000, 1100-1112 ...) to `BotCreate` branch plans, creator `NoblesseCreator` at 130030000, `BotSeed` place to Ereve/Ellinia-region start with level cap 120 | Cygnus | M |
| 2 | `JobAdvance.levelNeeded` + job tables for Cygnus (10/30/70/120), allow `changeJob` for 1000->1x00..1x12, keep SP-check semantics (bot spends SP before) | Cygnus | S |
| 3 | `BotBuild` skill-order and AP plans per Cygnus line (8 lines x 4 jobs) | Cygnus | L (shared with the builds agent) |
| 4 | Level cap 120: bot lifecycle must treat 120 as endgame (retire/idle logic) | Cygnus | S |
| 5 | Add Aran: `LegendCreator`, start at Rien (914000000), skip tutorial, teleport to Lilin town (140000000), `JobAdvance` 2000->2100->2110->2111->2112 | Aran | M |
| 6 | Teach Aran starter skills at seed/advance (eight skills; avoids flipping `USE_FULL_ARAN_SKILLSET` for real players) or owner turns flag on | Aran | S |
| 7 | Aran combo-skill combat (bot combat agent) | Aran | L (combat scope) |
| 8 | Add Evan: `EvanCreator`, skip farm tutorial (22000-22010) and teleport to Henesys/Mir home map; job 2001 -> 2200 (lv10 ... 2218 lv160) | Evan | M |
| 9 | Evan dragon (`createDragon`) in a headless bot: check packets/pet-like entity do not break bot sessions | Evan | S-M UNVERIFIED |
| 10 | Evan SP: allocate quest-less SP (bot has fewer SP points than a quest-walker) and book/skill order per Evan job, spend via `BotBuild` | Evan | M |
| 11 | Mastery and skill books: add Evan/Aran book purchase at Sly 2080001 (`Shop.buy`, 5M each, cash books 250-500k) to `BotShop`/budget; Aran/Evan 4th-job skill books | all | M |
| 12 | OPTIONAL real quest walking per class (walk to NPC, accept, kill/collect, complete): needs a generic quest runner (`Quest.start/complete`, NPC-near checks, drop farming, portal scripts), none exists | each | L each |
| 13 | Quest-granted skills: Evan Monster Rider / Echo of Hero, Aran Monster Rider / Echo (cosmetic; skip) | | skip |
| 14 | Maple Warrior 4th book (2280003) given by Aran 21401; for skipped Aran/Cygnus/Evan bots 4th job give the book through seed | all | S |

### Risks and open questions

- Aran flag decision (`USE_FULL_ARAN_SKILLSET`) is an owner-level call.
- Evan SP shortfall and `isFourthJob` quirks (V84-OPEN-ITEMS section 2) could cap Evan 2217/2218 skills incorrectly; test with a bot before bulk creation.
- Evan story chain past 22583: status of the hard-stop is stale in STATUS.md (portal scripts exist from 2026-08-19; UNVERIFIED end-to-end). Matters only if bots must quest.
- Cygnus 20100 prereq oddity (3.2).
- 21201 item count mismatch (Check x15 vs script 30) and Sign of Acceptance drop rate: matters only for quest walking.
- `Character.changeJob` has no DB save; the bot persistence layer must save after advance (as it does for Explorers, UNVERIFIED path).
- Evan tutorial-quest items (22004/5/7) have no drop source per ticket 39 (maybe patched): any bot that must complete 22007 cannot until patched.
- Every quest record a bot lacks (22100:2, 22007:2) affects only a later real quest walk, not combat or advancement.
