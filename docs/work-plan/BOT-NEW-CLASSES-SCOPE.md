# Scope: Cygnus Knights, Aran and Evan as resident bots

Status: SCOPE ONLY, for owner review. Nothing is implemented. Written 2026-12-17.

Research behind every line below (evidence `file:line`, WZ paths, guide URLs):
[new-classes/research-quests.md](new-classes/research-quests.md),
[new-classes/research-combat.md](new-classes/research-combat.md),
[new-classes/research-builds.md](new-classes/research-builds.md),
[new-classes/research-world.md](new-classes/research-world.md).
Sizes: S = under a day, M = 1-3 days, L = 3+ days. UNVERIFIED = not yet confirmed in code, WZ or the client.

## 1. Bottom line

- The server already plays all three classes for real players. All the work is on the bot side: the bots today are Explorer-only by construction.
- **Two hard gates block every new-class bot:**
  - `BotAttack.playable()` is `jobId < 600` (`fight/BotAttack.java:24`). It is used as the login gate at `BotWorld.java:317,546,635`, so these bots never log in.
  - `JobAdvance` refuses jobs 600 and up, so the bots never advance.
- **About 45 places in `server/bot` use Explorer job-id arithmetic** (`job/100`, `1 << (job/100-1)`, Explorer skill-id lists). Each one misfiles a Cygnus (11xx-15xx), Aran (21xx) or Evan (22xx) job. They are listed in the research files. Fix them first, in one pass, through a single "job family" helper.
- **Cost, cheapest to most expensive:**
  - Cygnus is mostly reuse: the combat engine already carries most Cygnus skill ids.
  - Evan is medium: per-book SP, books, the dragon, and quests.
  - Aran is the large one: a combo counter, combo-gated skills, chain steps, an unported damage formula, and quest-granted skills.
- **A new subsystem is needed: a bot quest runner.** Nothing in `server/bot` accepts or completes quests today. The owner wants Evan and Aran to clear their quests, so this is the single largest shared piece.

## 2. Verified answers to the owner's questions

| question | answer | evidence |
|---|---|---|
| Can Cygnus skip their job quests? | **Yes.** All four advances (20101-20105 at lv10, 20201-20205 at 30, 20311-20315 at 70, 20408 at 120) end in a plain `changeJob`. `Character.changeJob` has no level or quest check. Skipping loses only medals and the 1302077 starter sword. No Cygnus skill comes from a job quest, and later Cygnus content does not read those quest records. One oddity: quest 20100's prerequisite 20000 has expired, so the normal flow may not even start for a real player. | `scripts/quest/20101.js:38-44`, `20201.js:46-59`, `Character.java:1181`, research-quests 3.1-3.2 |
| Cygnus level cap | 120 for Cygnus (`isCygnus() ? 120 : 200`). Quest 20408 at 120 moves 1x11 to 1x12, but those job images have no skills. So Cygnus effectively ends at 3rd job, and 1x12 is a title-only step. | `Character.java:5463`, `wz/Skill.wz/1112.img.xml` (empty `skill`), `scripts/quest/20408.js:53` |
| Does Evan's story-chain stop at quest 22583 block him? | **No.** Evan's ten advances (22100-22109, at lv 10/20/30/40/50/60/80/100/120/160) check only job, level and the previous advance quest. The story chain is not a prerequisite. Level cap is 200. `STATUS.md` still says the chain hard-stops at 22583, but the portal scripts it names now exist (2026-08-19). Whether the chain walks end to end is UNVERIFIED, so it needs one test run. | `scripts/quest/22105.js:20-34`, research-quests 1.1, 1.3 |
| Do Evan and Aran need quests for skills? | **Aran: yes.** With `USE_FULL_ARAN_SKILLSET: false`, Combo Ability, Polearm Booster, Polearm Mastery, Combo Drain, Combo Smash, Final Charge and Full Swing come only from quests (the 217xx chain plus the advance quests). **Evan: no skill is quest-only.** His job skills are bought with SP. But about 28 quest SP rewards are needed to max each growth: Evan has a separate SP book per growth, and level-up SP alone falls short. | `scripts/quest/21703.js:66`, `21734.js:72`, `21101.js:52-53`, `config.yaml:355`, research-builds 2.7 |
| Evan books | Sly 2080001 in Leafre sells 4 Evan skill books and 13 mastery books at 5M each. It also sells 3 cash mastery books for mesos: Magic Guard (lv30, 250k), Magic Booster (lv60, 500k) and Critical Magic (lv60, 500k). The bots buy none of them today, and the cash books (562xxxx, CASH inventory) are invisible to the bot shopping code. | `db/data/166-evan-shops-data.sql`, `176-...sql`, `BotBuild.java:849-851`, `BotShop.java:812` |

## 3. Work by subsystem

### 3.0 Foundation (all classes) — do first

| # | item | size | notes |
|---|---|---|---|
| F1 | A `JobFamily` helper: Explorer 1-5, Cygnus 11-15, Aran 21, Evan 22, plus beginner stages 0/1000/2000/2001. It is the branch bit for reqJob (`job%1000/100`) and provides display names (Dawn Warrior, Blaze Wizard, Wind Archer, Night Walker, Thunder Breaker, Aran, Evan). | S | One place where every other site routes. **DONE (phase 1):** `server/bot/JobFamily.java` (family, beginner, line, branch, reqBit, asExplorer, display). |
| F2 | Fix the job-arithmetic sites: `BotPotion.floorPct` (DW/Aran 55% to 40%), `BotTrade:660,669` (the class bit is `1<<10`/`1<<20`, so no offers match), `BotKpq.jobName` (null, so no PQ lobby ever), `BotLife.pickNolifers` (classes merged, plus a bogus class 0), `BotCreate.alt`, `BotSeed` home town, `BotEngage:350` (NW), `BotErrand:120` and `BotShopData:355` (Noblesse/Legend/Evan beginners), `BotStyle.excludes` (Evan 2001xxxx beginner skills get cast), and 8 chat sites printing raw `DAWNWARRIOR3`/`EVAN9`. | M | Full table: research-world sec. 9, research-combat sec. 6. One unit test per site. **DONE (phase 1):** routed through JobFamily: BotPotion.floorPct, BotTrade (bit + classWeapons), BotKpq.jobName, BotLife.pickNolifers, BotCreate.alt, BotSeed home town (Ereve / Rien / Henesys for Evan), BotEngage, BotShopData, BotStyle.excludes, 8 chat sites. BotErrand:120 left alone: the taxi script itself tests `getJobId() == 0`, so full fare for Noblesse/Legend/Evan is right. |
| F3 | Turn `playable()` into a per-class switch, so each class goes live only when its combat and progression are done. | S | **DONE (phase 1):** `BotAttack.LIVE` = Explorer only; Cygnus, Aran, Evan stay off. |
| F4 | Make `BotBuild.branch/LINES/VARIANTS/GEAR` accept the keys 111/121/131/141/151, 211 and 221. Without this there is no AP/SP spending, no ammo (WA arrows, NW stars), wrong scroll and stat valuation for BW/Evan, and Aran buys any warrior weapon instead of a polearm. | M | Needs the build tables from 3.2. **DONE (phase 1):** `BotBuild.branch` routes Cygnus/Aran/Evan jobs to keys 111..151, 211, 221 (`lineKey`); the tables are empty until phase 2, no job id crashes. |

### 3.1 Creation, rotation, population

| # | item | size |
|---|---|---|
| R1 | Make `MakeCharInfoValidator`'s premium, orient and evan look pools public. `BotCreate` then picks the creator by class (`NoblesseCreator`, `LegendCreator`, `EvanCreator`; all accept a `BotClient`). The server has no Cygnus account rule and no one-per-account limit. | S-M |
| R2 | Pick the class for newcomers and fills: a share table for 5 Explorer + 5 Cygnus + Aran + Evan lines. New `BRANCHES` rows: Cygnus `{1x00,1x10,1x11}`, Aran `{2100,2110,2111,2112}`, Evan `{2200,2210..2218}`. Seed-table tiers per class, with Cygnus capped at 120. | S |
| R3 | Tutorials. The start maps (130030000, 914000000, 900010000) are above 1e8, so `BotSeed.place` leaves a bot stranded there, and two of the three maps block `@goto`. Cygnus skips like Maple Island: level 10, set job, warp to town. Evan and Aran play their tutorials through the quest runner (3.4), or skip them; see owner question Q3. | M |
| R4 | Alts may change family: an Explorer main can get a Cygnus, Aran or Evan alt and the reverse. `BotCreate.alt` compares families. | S |
| R5 | No-lifers per family: 12 families with at least one each, beginner stages excluded. | S |
| R6 | Cygnus at 120: they stop gaining exp. Decide what they do (Q2): farm money and drops on 100-120 maps, PQs, or a shorter play budget. Cygnus must not crowd the hot 100-120 maps (map caps 3-12). | M |
| R7 | Keep the limits as they are: 5,000 online, 500 new a day, 20,000 living. New classes take a share of the daily 500 (Q1). | none |

### 3.2 Builds (SP/AP) and variants

Sources are pre-Big Bang guides: AyumiLove wordpress 2008-2009, hidden-street.net forum guides (2008-2010), and Bright Hub/gameyum for Evan. Every URL is in research-builds. Skill ids and max levels come from the repo WZ.

| class | variants found | gaps |
|---|---|---|
| Aran | 1st: 2. 2nd: 3. 3rd: 4. 4th: 2. AP: regular / low DEX / dexless. | Doyo 1st-job rows incomplete |
| Dawn Warrior | 4 per tier; AP dexless / low / normal / high | full orders captured |
| Blaze Wizard | AyumiLove A and Fire Strike-first; Rasu A-D named | Rasu rows UNVERIFIED |
| Wind Archer | SienZ + disputes | no numeric AP caps in any guide |
| Night Walker | Ratatosk, CaiStiify | no numeric AP table |
| Thunder Breaker | AyumiLove, Philo (Booster/Charge), DajnMonkey, Manafai | DajnMonkey/Manafai rows UNVERIFIED |
| Evan | Bright Hub (recommended), MSprite, hidden-street 47039 | ordering hints only, no per-level list |

| # | item | size |
|---|---|---|
| B1 | Branch tables (main/sec stat, AP offset rules, SP rows, variant shares) for the 7 classes, in the existing `Branch(...)` format, citing URLs. Cygnus gets extra AP (+2 for levels 11-17, +1 for 18-76, +7 at 2nd and 3rd job), so the Explorer AP offsets need Cygnus versions. | M |
| B2 | Beginner SP loop: replace the hardcoded 1000/1001/1002 with `getBeginnerSkillBlock()` (10001000+, 20001000+, 20011000+). **DONE (phase 1).** | S |
| B3 | Evan per-book SP. `spend()` uses one SP counter, but Evan has 10 books (`GameConstants.getSkillBook`). It must spend per book, the book derived from the skill id. Confirm `getRemainingSp(int)` indexing. | M |
| B4 | "Save SP until level" rows for the Cygnus level-100/110 unlocks: Brandish, Advanced Combo, Barrage, Speed Infusion, Hurricane, Bow Expert, Triple Throw, Venom. How the repo gates these is UNVERIFIED. | S |

### 3.3 Combat

| # | class | item | size |
|---|---|---|---|
| C1 | all | Add the mastery skill ids to `BotFight.masterySkillIds`: 11100000, 13100000, 13110003, 14100000, 15100001, 21100000, 21120001. Add `NOT_AUTO_BUFF` for Dark Sight 14001003, Dash 15001003, Transformation 15111002 and Vanish, so a bot doesn't vanish or morph mid-fight. **DONE (phase 1):** masteries added; Vanish is an attack (needs Dark Sight on), not a buff, so it needs no entry. | S |
| C2 | all | Ally roles (`BotAlly.Role.of`): Rage, Meditation, Haste 14101003, Speed Infusion, Evan Magic Shield / Magic Resistance / Recovery Aura, and the three Maple Warriors. | S-M |
| C3 | Cygnus | Wind Archer and Night Walker spacing habits, taken from client or recorded data. Find out whether Thunder Breaker 1510 uses the Brawler accuracy case in the client. Cygnus crit passives in the bot's own crit roll. | M |
| C4 | BW, Evan, NW | Add Teleport ids 12101003 and 22101001 to `BotSkillMove.TELEPORT` (movement and the LPQ Teleport duty). Accept Dark Sight 14001003 as the LPQ Dark Sight thief. Add Haste 14101003. **DONE (phase 1):** Evan's Teleport range is 131..150 in Skill.wz (not the Explorer 130 flat to 10), so `BotSkillMove.teleportRange(skillId, level)` reads the WZ level node. | S |
| E1 | Evan | Call `createDragon()` on bot login. The bot login path never creates the dragon, so a bot Evan has no Mir. | S |
| E2 | Evan | `MOVE_DRAGON` sender so Mir follows the bot. Cosmetic; without it the dragon stands where it spawned. About +4.5% broadcast volume at a 4.5% Evan share. Optional (Q5). | M |
| E3 | Evan | Sim tests and the `tier()` fix for 2210-2218. Check the shapes of Dragon Fury, Earthquake, Phantom Imprint, Blaze, Flame Wheel and Dark Fog. Evan crit 22140000 and the dark element are UNCONFIRMED in the client formula. | M |
| A1 | Aran | `ARAN_COMBO_COUNTER` sender (v84 opcode 0xA9, empty body), one per landed attack. Nothing in the bot sends it today. The exact client rule is UNVERIFIED and comes from the v84 binary or a recording. | **DONE:** `BotAran`, rule decoded in bot-client-formulas.md K. | M |
| A2 | Aran | Combo-gated picks. Combo Smash at 30 combo, Fenrir at 100, Tempest at 200. They go through the ranged path with no projectile, and the server resets combo to 0 after each. | **DONE:** `BotAran.comboSwing`, ranged path, K. | M |
| A3 | Aran | Chain steps: Double Swing to Triple Swing to Final Charge/Cross/Blow, and the hidden Full Swing / Over Swing Double and Triple ids. Which id the client sends after which is UNVERIFIED (client key-chain timing). | **DONE** except the key-chain window, which the client does not hold (K). | M |
| A4 | Aran | Damage formula branch in `BotFightPhys` ("Aran variants not ported"): Combo Ability attack bonus, Combo Critical, the Final* multipliers. Needs a client-binary pass and a recorded-data test. | **DONE:** Combo Ability and Combo Critical in `BotFightPhys.Crit` / `BotAran.roll`; DIS only (K). | L |
| A5 | Aran | Polearm lock (weapon type 144), Body Pressure, Snow Charge versus other charges, sim plus packet round-trip tests. | M |
| T1 | all | Extend `BotJobSkillsSimTest` (and the related tests) to every Cygnus, Aran and Evan job, with `SITUATIONAL` entries. | M |

Already working with no change: the Cygnus elemental summons (`BotSummon`, which already has the Cygnus stat variant), keydown skills (Hurricane, Corkscrew Blow, Poison Bomb, Evan's breaths), no-projectile ranged skills (Soul Blade, Storm Break, Vampire, Shark Wave), Evan magic mastery and amplification, and potion HP/MP shares (`%1000` form).

### 3.4 Quests: bot quest runner (Aran, Evan)

The owner rule is that Evan and Aran clear their quests. Today `server/bot` has no quest code; the only reference is the quest-item pickup filter in `BotLoot`.

| # | item | size |
|---|---|---|
| Q-1 | **DROPPED by owner (2026-12-17): no quest runner; the job advance command grants the quest rewards instead (Q-5).** ~~**Generic runner.** It drives the real server quest API (`QuestActionHandler` paths, script start/end through the NPC conversation layer bots already use for shops and PQs). Objectives: **talk** (travel to the NPC's map via `BotTravel`, then start/complete), **kill N mob** (hunt on a map that holds the mob, reusing `BotSolo`/hunt), **collect N item** (hunt the dropper, with `BotLoot` keeping quest items), **deliver**, and **event instance** (Aran 21401 Maha battle, `MahaBattle.js`). Data comes from `Quest.wz` Check/Act plus a small per-quest override table for script-only steps.~~ | L |
| Q-2 | **Aran chain.** Tutorial 21000-21018 (or a skip, Q3). Advances 21100/21101 (lv10), 21200-21202 (30; Sign of Acceptance x30 vs x15 mismatch), 21300-21303 (70; Thief Crow, Red Jade via Maker), 21400/21401 (120, Maha instance). The skill chain 217xx from 21700 to 21758, spread over Victoria, Orbis, Mu Lung and Ellin. **Risk:** several 217xx kill targets (9101000-2, 9300344-6, 9300348, 9300351) are placed on no map. Fallback per quest: teach its skill at the quest's level, which is exactly what `21101.js` does under the full-skillset flag. | L |
| Q-3 | **Evan chain.** Tutorial 22000-22010 (ticket 39 said the items for 22004/22005/22007 had no drop source; check that it is fixed). Advances 22100-22109 auto-start, with the special case at Mir. Story 22500-22596 for the SP rewards, up to the first unreachable step, then fall back to granting the SP that quest would pay at its level. Mount chain 22400+ and 22300 are cosmetic: skip. | L |
| Q-4 | **DONE:** `JobAdvance` Cygnus 1000 -> 1x00/1x10/1x11/1x12 with the script rewards and SP check. **Cygnus:** no quests. Advance with `changeJob` at 10/30/70 (and the 120 title step) after the bot has spent its SP, exactly as the scripts check. | S |
| Q-5 | **DONE:** `JobAdvance` advances Aran and Evan too; `client/QuestGrants.java` grants the Aran 217xx / 21758 and Evan 225xx skill and SP rewards by level and job, with quest start+complete, on each command use, each advance and, for bots, at login and level-up (`BotSolo.job`). **Explorer-style direct advance in `JobAdvance`** for bots of the new classes, for every quest the runner cannot finish. It applies the same rewards the script would: skills, SP, the 2280003 Maple Warrior book from 21401, and quest records via `forceCompleteQuest`. | S-M |

### 3.5 Items, gear, books, economy

| # | item | size |
|---|---|---|
| I1 | Weapon lines: DW sword 130/140 (maybe axe/blunt; UNVERIFIED skill requirements), BW and Evan wand/staff, WA bow plus arrows 2060, NW claw plus stars 2070, TB knuckle, Aran polearm 144 only. | S (with F4) |
| I2 | Evan books at Sly: 4 skill and 13 mastery books per growth at 5M each (85M in total), and the 3 cash mastery books (1.25M). The cash books need a buy-and-use flow (`UseCashItemHandler`; `BotCashUse` today handles only Hammer and Karma). Spending must fit `bot-money.md` income per level (Q4). | M-L |
| I3 | Aran 4th-job books: Final Blow, High Defense, Combo Tempest and Combo Barrier skill books, plus mastery books 2290126-2290139. Same path as the Explorer 4th-job books. | S |
| I4 | Evan dragon equips (1942000-1972002, slots -1000 to -1003): `BotGear.slotOf` and valuation. Optional, recommend skipping at launch. | M |
| I5 | Market/stall/trade valuation picks up the new demand (Aran polearms, Evan wands) through F2/F4 with no extra code. Stall titles use the display name (F1). | none |

### 3.6 Travel, maps, towns, PQs, chat, stats, perf

| # | item | size |
|---|---|---|
| W1 | Ereve 130000000 and Rien 140000000 are reachable by `@goto` (both are in `GOTO_TOWNS`). Add them as hometowns and hangouts for Cygnus and Aran. The Evan farm (100030xxx) is already linked to Henesys. Check whether the `RIDES` ferries to Ereve and Rien exist. | S-M |
| W2 | PQs: with F2 (`jobName`) and C4 (Teleport and Dark Sight ids), new-class bots join KPQ, HPQ and LPQ lobbies and can take LPQ duties. | S |
| W3 | Names: add aran/evan/legend/dawn/blaze/wind words to `BotNames.JOB` if names must stay class-free (Q7). Chat says "lv 70 dawn warrior" through F1. | S |
| W4 | `BotWorld` minute log: online/roster counts per family and a level histogram per family, so the class mix and the Cygnus 120 wall are visible. | S |
| W5 | Perf: no per-tick cost from the new classes except the optional dragon follower and one combo packet per Aran hit. Run one live check at 5,000 online after go-live. | S |

## 4. Order and agent split

Every agent is Sonnet. Medium handles mechanical items, high handles judgment; one agent per independent job. I review each diff and run the free sims and tests.

| phase | content | agent | size |
|---|---|---|---|
| 1 | F1-F4 foundation, plus C1, C4, B2 | 1 x Sonnet high | M |
| 2 | Cygnus: R1-R3 (Cygnus part), B1 Cygnus tables, B4, Q-4, C2, C3, W1, W2, tests. **Cygnus goes live.** | 1 x high (tables/combat) + 1 x medium (creation/tests) | M-L |
| 3 | Quest runner Q-1 and Q-5, proven on one simple Evan chain step | 1 x high | L |
| 4 | Evan: B1 Evan + B3, Q-3, E1, E3, I2, tests. **Evan goes live.** | 1 x high + runner agent continues | L |
| 5 | Aran: Q-2, A1-A5, I3, B1 Aran. Needs the client-binary pass for A1/A3/A4. **Aran goes live.** | 1 x high (combat), with the client pass asked of the owner first | L |
| 6 | R2/R4-R6 mix and rotation, W3-W5, optional E2/I4 | 1 x medium | M |

Rough total is 4-6 weeks of agent work. Aran plus the quest runner make up about half of it.

### Phase 2 status: Cygnus (code done; LIVE flip waits on JobAdvance)

- **B1 done:** `life/BotBuildCygnus.java` (5 lines, variants, gear), merged into `BotBuild.LINES/VARIANTS/GEAR`; ids and max levels checked against Skill.wz by `BotBuildTest`. Sources as short comments in the file. Cygnus has no 4th job: 1x12 has no skills.
- **B4 done, but not a repo or WZ rule:** nothing in Skill.wz or `AssignSPProcessor` gates Brandish, Advanced Combo, Barrage etc. The guides say save SP until 100/110, so rows carry an optional 3rd element (min level) and `BotBuild.nextSkill(..., level)` returns 0 until then.
- **Q-4 changed by the owner:** bots advance through `JobAdvance` like Explorers (another agent adds the Cygnus part). `BotSolo.job` takes the beginner (0 or 1000) to the plan's first job, spends SP before a Knight advance (quests refuse SP left), `BotSeed.seed` does the same.
- **R1 done:** `MakeCharInfoValidator.premium(male)`; `BotCreate.create(..., Family)` makes a Noblesse with `NoblesseCreator` (sim test with the mocked DB).
- **R2 done (flow, not seed):** `BotCreate.family/path` (Explorer 820, Cygnus 90, Aran 45, Evan 45 per mille, a family not in `BotAttack.LIVE` falls back to Explorer) used by `newcomer` and `alt`. The 3,000-resident seed table stays Explorer: they already exist.
- **R3 done:** `BotSeed.place` -> `BotCygnus.start` (level 10, first job via JobAdvance), warp from 130030000 to Ereve.
- **R4 done:** `BotCreate.alt` picks a family by the mix and a line other than the main's.
- **R5 done in phase 1** (per `JobFamily.line`). **R6:** server caps Cygnus at 120 (`Character.getMaxClassLevel`); no extra logic; they take the existing map caps.
- **C2 done:** Rage 11101003, Meditation 12101000, Haste 14101003, Speed Infusion 15111005 (the Cygnus skills with a party reach in Skill.wz); Wind Archer has none.
- **C3 done for accuracy / avoid and crit** (client decoded, `bot-client-formulas.md` N): the Brawler test is the raw job / 10 == 51, so Thunder Breaker 15xx is an ordinary pirate (0.6 / 0.3, DEX/4) and `BotFight` now matches; no other Cygnus / Aran / Evan job has a special accuracy case. The client reads Cygnus crit passives as the weapon crit skill (Wind Archer 13000000 bow, Night Walker 14100001 claw, Thunder Breaker 15110000 knuckle, job / 1000 == 1): `BotRanged` reads them, `BotMelee.critPunch` rolls Thunder Breaker's. Not done: Wind Archer / Night Walker spacing habits (not in the client), Stun Mastery crit (Corkscrew Blow now rolls the Thunder Breaker crit too).
- **W1 done:** Ereve (Cygnus) and Rien (Aran) as a home hangout at Henesys weight (`BotZones.home`, `BotLife.pickTown(level, home, ...)`). No Ereve boat ride is wired in `BotTravel.RIDES` (that file belongs to another session): bots leave Ereve by `@goto`; check it live.
- **W2 done in phase 1** (`BotKpq.jobName` via `asExplorer`; Teleport / Dark Sight ids).
- **Found:** Soul Rush (11101005) has a mana cost and nothing else in Skill.wz, so a Dawn Warrior spends 10 SP on a skill with no effect (it is in the guides; kept). Blaze Wizard gets 6 SP more at 1st job (`resetStats` counts from level 8, the quest needs 10): spent on Magic Armor.
- **To go live:** when `JobAdvance` offers Cygnus, set `BotAttack.LIVE` to Explorer + Cygnus and update `BotFightTest.onlyExplorers...` (jobs 1000-1512 become playable). Sim `BotJobSkillsSimTest` (all 15 Cygnus jobs) passed 56/56 with a private advance and needs JobAdvance to run again.

### Phase 3 status: Evan (live)

- **B1 done:** `life/BotBuildEvan.java` (key 221, 10 stages 2200..2218, variants A/B/C of the guides, INT main / LUK sec with a lukless 25% variant, wand/staff gear); ids and max levels checked by `BotBuildTest`.
- **B3 done:** `BotBuild.spend` skips a row while its book (`GameConstants.getSkillBook(skill/10000)`) has no SP and loops until no row can take a point; one pass per call, no extra cost for other jobs.
- **R1-R3 done:** `MakeCharInfoValidator.evan(male)`, `BotCreate.create(..., EVAN)` with `EvanCreator`, plan `2200 2210..2218`; `BotSeed.place` -> `BotEvan.start` (level 10, first job through JobAdvance), then Henesys (never left on 900010000 / 100030xxx).
- **E1 done:** `BotRoster.spawn` calls `createDragon()` for an Evan job 2200+ (the real login does the same, `PlayerLoggedinHandler:408`).
- **E2 done, not verified against a recording:** `move/BotFollower.java` sends MOVE_DRAGON with the client's follow algorithm (CVecCtrlDragon, decoded from the v84 binary) on the bot's own movement sends only. No MOVE_DRAGON exists in `client-truth.log`; unverified: the packet tail after the fragments (pet has 9 unconfirmed zero bytes; none sent here), what the client does on a snap, the owner Y offset.
- **E3 done:** `BotJobSkillsEvanSimTest` (all 10 growths: every buff cast, attacks used, pigs hurt). Critical Magic goes in as the crit word (prop, damage of its level; UNCONFIRMED in the client, the server ceiling reads the same damage). Dark element index 6 follows the client order (S I F L P H D, physical 0); the loader itself is not decoded. Maple Warrior (party) and Soul Stone (raises a dead party member) go through `BotAlly`. Not done: Recovery Aura (a mist, never cast).
- **I2 done:** `BotShop.book` buys and reads Sly's four skill books (2280026-29) and the mastery books (2290140-52) for the last two growths, one per gear visit, lowest master level first (`BotBuild.bookSkills`), then spends. The 3 cash books (5620006-8, CASH inventory, 250k / 500k / 500k) are bought at Sly the same way and read through `UseCashItemHandler` (`BotCashUse.book`, 3 s cash-item gap): Magic Guard master 20, Magic Booster and Critical Magic 15, their SP then goes in. Maple Warrior 22171000 has no book for Evan (2280003 lists no Evan skill, no shop or drop source): it stays at master 10.
- **Tests:** `BotEvanBuildSimTest` (13: AP/SP/weapon/gear/dragon per growth, `BotSolo` 10 to 200), `BotEvanBookSimTest`, `BotJobSkillsEvanSimTest`, `BotFollowerTest`, `BotEvanTest`, `BotMagicEvanTest`.

## 5. Risks

- Aran's combo counter, chain steps and damage formula all depend on client behaviour nobody has decoded yet. If the counter is wrong, every combo skill is refused server-side.
- The Aran 217xx chain has kill targets placed on no map, so some skills can only come through the fallback grant.
- Evan quest SP: if the story chain doesn't walk end to end, the fallback SP grant is needed or Evan growths stay unmaxed.
- Cygnus at 120 pile up on the top training maps.
- `changeJob` does not save to the DB. The bot persistence path must save after an advance, as it does for Explorers (UNVERIFIED path).

## 6. Owner questions

1. **Class mix** for new bots. Proposed: Explorer 82%, Cygnus 9% (1.8% per line), Aran 4.5%, Evan 4.5%. Can alts switch family?
2. **Cygnus at 120:** keep farming and PQs, play shorter sessions, or retire sooner? Should Cygnus get no-lifers?
3. **Tutorials:** should Evan and Aran bots play their tutorials (Rien, the Evan farm), or skip them like Maple Island and start questing at the 1st job? The advance quests and skill quests are walked either way.
4. **Evan books:** should Evan bots buy all 17 books plus the 3 cash books (about 86M), staged by growth? Can the cash books be ignored at launch?
5. **Evan's dragon:** build the follower (cosmetic, +4.5% broadcast), or accept a still dragon at launch?
6. **Aran fallback:** when a 217xx quest can't be done (mob on no map), may the bot be granted that quest's skill at its level? Or should `USE_FULL_ARAN_SKILLSET` be turned on, which affects real players too?
7. **Names:** block "aran", "evan" and the Cygnus words in bot names, or allow them?
8. **Client-binary pass for Aran:** OK to spend one Sonnet-high session decoding the combo counter, chain and formula from the v84 client before the Aran phase?

## Aran (everything but the fight)

- **B1 DONE:** `life/BotBuildAran.java` (key 211): STR main, DEX 80 (3:2), variants 60 / lowdex 30 (DEX 50) / dexless 10; SP rows 1st to 4th from AyumiLove and hidden-street 41172, 41448. Quest-only skills (Combo Ability, Polearm Booster / Mastery, Drain, Smash, Final Charge, Full Swing) are skipped until the quests grant them (`BotBuildAran.ungranted`, used by `spend` and `overspent`).
- **R1 DONE:** `MakeCharInfoValidator.orient(male)` public; `BotCreate` creates Aran with the real `LegendCreator`.
- **R2 DONE:** `BotCreate.ARAN_BRANCHES = {2100, 2110, 2111, 2112}`; an alt avoiding its only line keeps it.
- **R3 DONE:** `life/BotLegend.java`: a Legend at 914xxxxxx levels to 10, advances through `JobAdvance`, warps to Rien (140000000). `BotSeed.place` calls it.
- **I1 DONE:** gear key 211 = polearm (144) only; `BotGear.boosters(144)` has Aran Polearm Booster.
- **I3 DONE:** the 16 Aran books are mastery books in Sly's shop (5M, master 20 or 30); the Explorer `BotShop.book` path buys them. `BotAranBookSimTest`.
- **A5 DONE:** polearm lock = gear key 211. Body Pressure and Snow Charge are buffs the generic buff loop casts (both in `BotJobSkillsAranSimTest`); Snow Charge is Aran-only, so no charge replacement applies. Elemental charge damage is fight logic (BotAran).
- **Tests:** `BotBuildAranTest` (6), `BotAranGearTest` (2), `BotAranBuildSimTest` (10 + 1 disabled), `BotAranBookSimTest` (2, sim), `BotJobSkillsAranSimTest` (4, sim).
- **4th-job books DONE:** only 21120001, 21120002 and 21121003 get a master level at the advance (Skill.wz `masterLevel`, via `setMasteries`); the rest are no free grant. `BotShop.readOwnBooks` (in `book`) reads any 228xxxx skill book in his bag: Maple Warrior 2280003 (given at 2112), Hero's Will 2280002, and Final Blow / High Defense / Combo Tempest / Combo Barrier 2280013 / 14 / 15 / 16 (boss drops: Zakum 8800002, Crimson Balrog 8150000, Skelegon 8190003, ...). Without a book his SP waits, as a player's does. Test `booksInHisBagAreReadAndTheirSkillsGetSp`.

## Economy (all new classes; the generic shop / market code)

- **Audit:** every job, class or weapon-type read in `server/bot/shop`, `life`, `brain`, `party`. The `job / 100 % 10` and `job % 1000 / 100` forms are right for all families (1100 = 11 % 10 = warrior, 2200 = mage); `BotBuild.branch / GEAR / key` route the rest.
- **Fixed, Wind Archer and Night Walker restocked only when empty:** `BotRanged.Spacing.habits` switched on the raw job, so 13xx / 14xx got `restockAtAmmo = 0` (Hunter 800, Assassin 600). It now switches on `job % 1000` (1311 = 311, 1510 = 510, 2110 = 110). Spacing and jump habits of the new classes follow their Explorer counterparts: no client data for them (C3 stays open); the restock level is the part that matters here.
- **Fixed, weapon types per line:** `BotGear.weaponFits` keys the gear by `BotBuild.key(job)`: a Dawn Warrior wears swords only, a Wind Archer bows only (no crossbow), Aran polearms only, Evan wand and staff; a 1st job with no plan still matches any weapon of the branch.
- **Fixed, weapon booster speed:** `BotGear.boosters` carries Sword Booster (DW), Bow Booster (WA), Claw Booster (NW), Knuckle Booster (TB), Spell Booster (BW), Magic Booster (Evan) and Polearm Booster (Aran), so the gear scorer counts their attack speed.
- **Already right, now covered by tests:** potions (`BotPotion.hpLine`, `BotShopData.hpShare`), arrows 2060 for a WA and stars 2070 for an NW (`BotSupply.ammoGroup`, `BotShop.ammo`, `BotMarket` star wants, `BotPlan` star wishlist), scroll pick by main stat (matk for BW / Evan, watk for the rest), `BotValue.rollQuality` weights (ownJob maps a reqJob bit to the Explorer branch with the same main and secondary stat), market and trade offers (`BotTrade` reqJob bit), stall and Free Market browsing, Hammer and Karma (`BotCraft`), cash looks (`BotLook`, `BotWardrobe`: class-free), gifting and errands (no class read).
- **I5 DONE** (no extra code). **I4 DONE:** `BotGear.slotOf` maps dragon ids to -1000..-1003 (`ItemConstants.getDragonSlot`), `BotGear.meets` and `BotTrade.fits` let only an Evan wear or ask for them (reqJob 2 alone would admit every mage); worn through the normal MoveItem packet, spares and outgrown pieces follow the dynamic fate. v84 has no dragon scroll (no scroll id fits 194xxxx-197xxxx, asserted in the test), so nothing scrolls them; quest rewards (lv 20 and 50) and Maker (lv 120) are the only sources, no shop sells them.
- **W4 DONE:** `BotWorld.minute` logs `bots online/roster: explorer a/b cygnus c/d aran e/f evan g/h` once a minute from the pass over `RES` it already makes (no new scan). The level histogram is not logged.
- **Tests:** `BotEconomyNewClassesTest` (6: 2 pure, 4 sim; Cygnus lines, a Wind Archer shop run, Aran, Evan), `BotWorldCensusTest` (1).

## Class and PQ sims (all new classes)

- **Day sims:** `BotDaySimTest` has 22 new specs: Dawn Warrior, Blaze Wizard, Wind Archer, Night Walker, Thunder Breaker at 2nd and 3rd job (L35-40, L72, L110), Aran 2nd, 3rd and 4th job (L35, L72, L125), Evan growths L45, L85, L125, L165. All pass: no tick errors, no idle stretch, every class swings its job skills, potions restock. Evan at L85+ trains on lv48 Kerning mobs because its HP (3k at L125) fails `survives` on stronger maps.
- **Progression sim:** `BotClassProgressSimTest` (7 lines, sim): a fresh Noblesse, Legend or Evan beginner is levelled to its final job through the real `BotClient` level-up and `BotSolo.job`; asserts the advance levels, AP all spent, SP per book (Evan quest SP from Quest.wz, leftover only where every skill waits for a mastery book), Aran quest skills at their level, and attacks with the new skills after each advance.
- **PQ sims:** `BotNewClassPqSimTest` (lobby join of every line for Kerning/Henesys/Ludibrium, LPQ stages 4 and 5 with a mixed party, Night Walker Dark Sight golem room, Teleport rooms by Blaze Wizard and Evan, Aran and Thunder Breaker rooms), `BotKpqStage1NewClassesSimTest` (Cloto coupons, 4 mixed parties), `BotHpqSimTest.newClassBotsBeatTheBushesAndPlantEverySeed`, and `BotKpqTest` party invite accepted by each line.
- **Gap found and fixed:** the Blaze Wizard 2nd-job table put Teleport 4th (60 SP in), so a BW of LPQ's levels (35-50) never had it and could not take the Teleport duty; `BW2` now opens with `{12101003, 1}` like the Explorer mages.

## Final state (2026-12-17) and what was found on the way

- **Live:** all three families in the creation mix (`BotCreate.family`: Explorer 820, Cygnus 90, Aran 45, Evan 45 per mille) on the jar built 2026-12-17 19:56. Before that the server ran an old jar: the DB held 530 new characters in 24 h, all Explorers, and only 10 new-class characters overall. Check the mix in the DB after a day.
- **Mob status effects never landed below 100% (found, fixed 4a8a7b1ca):** `MobSkillFactory` read `prop` as `int / 100`, so Jr. Boogie's Seal/Curse, Alishar's Seal/Darkness, Slow and every other skill under 100% never fired, for players and bots alike. Masks and packet body already matched the v84 client. Still not enforced server-side: a sealed player casting, Slow speed (the client does both). Bots do not model Poison drain, Seduce or Zombify.
- **LPQ stage 8 boxes cleared on the first try (fixed a157b253e):** `2040043.js` passed any `gmLevel() > 1`, and every character in the DB is GM by design.
- **Market (a160e32a8):** the fixed 50k `VALUABLE_MIN` cut is gone; `BotValue.beatsNpc` stalls an item when the market pays over the NPC, a plan wants it, or it is drop-only and nobody lists it. Drop-only gear of a level 40 bot: stalled 967 -> 1633, NPC-sold 749 -> 83. Root of the "assassins keep the level 10 claw": Maple Claw's fair price (40k) was under the cut, so spares went to the NPC.
- **Stars (74680ce8a):** a claw user (Assassin, Night Walker) aims for his own 4-16 full stacks, 8 on average (`BotAmmo.sets`; fewer when his money does not pay them: `BotAmmo.aim`), restocks under half of them. Bullets keep 4.
- **Evan:** Mir follows the client's dragon movement (formulas M); Sly's cash books (Magic Guard, Magic Booster, Critical Magic) are bought and read through `UseCashItemHandler`; Recovery Aura is cast while MP is missing; no Evan Maple Warrior book exists in v84 (master 10). Dragon equips are worn, traded and sold; v84 has no dragon scroll, so they are never scrolled.
- **Thunder Breaker:** crit on knuckle swings and on Corkscrew Blow (`BotKeydown.meleeLine` -> `BotMelee.critPunch`). Not done: Stun Mastery crit; Wind Walk / Vanish damage terms (client 0x7b4e27 / 0x7b4e88: Wind Walk buff, or Dark Sight with Vanish, multiplies damage by the skill's `damage` / 100; bots do not attack from stealth, so not modelled).
- **PQs:** a bot in any party quest never starts a shop trip and drops one under way (`BotShop.tick`, test `aPartyQuestMemberNeverLeavesForAShop`). Blaze Wizard and Evan (22101001) hold the Teleport duty, Night Walker (14001003) the Dark Sight duty.
- **Tests:** run the suite with the pom defaults (`forkCount=1C`, `reuseForks=false`: one fresh JVM per class). A `-DforkCount=3 -DreuseForks=true` run leaks static state between classes and starves the low-priority nav thread; it showed false failures in `BotLpqSimTest.stageNineAlisharAndTheKey` and `BotBeginnerShopHoldSimTest` (both pass alone, LPQ 5/5). With the live server up the CPU sits near 97%, so suite times are roughly double. Speedups (263c5d536 + pom): `ItemInformationProvider.getItemData` remembers misses and keeps the last 8 shared Item.wz images (a miss or an id scan re-read the whole .img from disk, also on the live server), `BotScrolls.scroll` cached per id, `BotValue.index/crafts` read lock-free, Mockito loaded as `-javaagent` (no self-attach JVM per fork). Full suite with the server up: 743 s -> 626 s; scroll dials sim 29 -> 11 s, FM sim 285 -> 93 s. Left: JVM start per class (AppCDS does not fit surefire's random booter jar), real sim work in the map sweep.
- **Fixed in this pass:** `BotAran.tick` read the job on every bot tick (NPE on a mocked character); it now keys on its own state. `BotFairStarSimTest` holds the 8-stack band; `BotScrollDialsSimTest` counts every slot's pick (a careful bot opens with a cheap 60% on a 5k claw, then a 100%).
