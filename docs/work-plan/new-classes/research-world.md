# Scope: new classes (Cygnus / Aran / Evan) - WORLD and ECONOMY side

Repo: D:/games/MapleStory/Server/Cosmic. Read-only research. Paths relative to `src/main/java/server/bot/` unless stated. "Cy" = Cygnus Knights, "Ar" = Aran, "Ev" = Evan. Sizes: S = under a day, M = 1-3 days, L = 3+ days. Quest/job-advance, combat/SP builds are other agents' scope; where my area depends on them it is listed as a dependency.

Verification: everything not marked UNVERIFIED was read in code or WZ this session.

---------------------------------------------------------------------------

## 0. The two gates that decide everything

1. **`fight/BotAttack.java:24` `playable(jobId) = jobId >= 0 && jobId < 600`.** Used as the login gate in `life/BotWorld.java:317` (favourite summon), `:546` (spare accounts / replacement), `:635` (fill). A Cygnus/Aran/Evan resident is never logged in until this is relaxed. Until combat support lands, the whole world work can be built and tested behind this one predicate (turn it on per class by a list, e.g. job/1000 == 1 only when its combat exists). Size S, but the real gate is combat readiness.
2. **`client/JobAdvance.java`**: `options()` returns empty for jobId >= 600, `blocker` says "Cygnus Knights/Evan/Aran advance by quest". `BotSolo.job` (`life/BotSolo.java` ~689-716) returns when `options(c)` is empty, so no new-class bot ever advances on its own. This belongs to the quest agent; the world work below assumes the bot has the right job id at login (see 1.4 for how many are created already advanced).

---------------------------------------------------------------------------

## 1. Creation and roster

### Current behaviour
- `life/BotCreate.java` creates every bot as a **Beginner** at Maple Island: `MakeCharInfoValidator.explorer(gender==0).randomLook(r)` then `BeginnerCreator.createCharacter(BotClient, ...)` (end of file `create()`), `UPDATE characters SET gm = 0`. Account rows are `bot<n>` with a locked hash, 12 slots each.
- The job is decided by a **`plan:` line in `bot_data.notes`** (`plan: 100 110 111 112`) written at creation (`newcomer()` ~l.225, `plan(i)` ~l.165, `alt()` ~l.94-125). `BotSolo.plan/job` (`life/BotSolo.java:688-735`, `DEFAULT_PLAN` l.55) consume it. `BotBuild.permaRoll` makes perma-beginners (`plan: 0`).
- `BRANCHES` (~l.149) is 5 Explorer lines only: `{100,110,120,130},{200,210,220,230},{300,310,320},{400,410,420},{500,510,520}`. `POPULAR` weights (Night Lord 200, Bishop 130, Bowmaster 110, DK 100, Hero 80...) steer the 2nd-job pick. `plan(i)` seeds `i % BRANCHES.length` + tier + level spread using `JobAdvance.levelNeeded` (0->first job 10 (mage 8), x00->30, x10->70, x11->120), `MAX_LEVEL 199`.
- Limits: `DAILY_MAX 500`, `LIVING_MAX 20_000`, `RESIDENTS 3000`, `FIRST_ROSTER 2300`, `SPREAD 2000`, `ONLINE_MAX 5000` (`life/BotWorld.java:80-81`). `BotWorld.java:688-698`: one in four creations is an alt (`BotCreate.alt`), the rest `newcomer`. `alt()` picks "another branch" by `main.getJob().getId()/100` filtered against `BRANCHES` (`BotCreate.java:110-111`).
- `life/BotSeed.java`: `place()` runs at **every login** (`BotWorld.java:732`) and in `startResidents`. `skipIsland` levels a Beginner to the first-job level (8 mage / 10 other) with a Relaxer chair, then warps to a Victoria town. **`place` returns early if mapId >= 100,000,000** (BotSeed ~l.100) so a bot sitting in Ereve (130...), Rien (140...) or the tutorial maps (130030000, 914000000, 900010000) is left alone. Home-town switch `firstJob/100` (l.110): 1 Perion, 2 Ellinia, 3 Henesys, 4 Kerning, 5 Nautilus, `default 104000000` (Lith).
- Server creators exist for all three: `net/server/handlers/login/CreateCharHandler.java` job 0 -> `NoblesseCreator` (start map `STARTING_MAP_NOBLESSE` 130030000), 2 -> `LegendCreator` (`ARAN_TUTORIAL_START` 914000000), 3 -> `EvanCreator` (`EVAN_TUTORIAL_START` 900010000); all go through `CharacterFactory.createNewCharacter(Client, ...)` which only needs a `Client` (BotClient already works for Beginner). **No Cygnus level/account rule, no Aran/Evan one-per-account limit exists in server code**; only `characterslots` (12/account, COLLECTIVE_CHARSLOT false). Name check `[a-zA-Z0-9]{3,12}` (docs/research-server-systems.md ~l.23).
- `MakeCharInfoValidator`: only `explorer(boolean male)` is public; the premium (Cygnus), orient (Aran) and evan MakeCharInfo instances are **private**.

### What breaks / is missing
| | Cygnus | Aran | Evan |
|---|---|---|---|
| Creator | NoblesseCreator, needs public `MakeCharInfoValidator.premium(male)` | LegendCreator, needs `.orient(male)` | EvanCreator, needs `.evan(male)` |
| Look pool (MakeCharInfo.img) | faces 20000-20002, hair 30030/30020/30000 (M) / 31000,31040,31050 (F), start tops 1040002/06/10, weapons 1302000/1322005/1312004 | faces 20100/20401/20402 (M) / 21700,21201,21002 (F), fixed gear: top 1042167, bottom 1062115, shoes 1072383, polearm 1442079 | same faces/hair as Aran-ish set, fixed gear: top 1042180, bottom 1060138 (M) / 1061160 (F), shoes 1072418, weapon 1302132 |
| Skin / hair colour | skins 0-3, colours 0,7,3,2; `BotCreate.skin()` ids (0/3/1/2) all valid | same | same |
| Start map | 130030000 (Noblesse, fieldLimit ok, not CANNOTMIGRATE) | 914000000 (fieldLimit 3009276, **CANNOTMIGRATE**, scripted `aranTutorAlone`) | 900010000 (fieldLimit 2368252, **CANNOTMIGRATE**, scripted evantalk00/mirtalk00) |
| First job | Noblesse 1000 -> advance by quest at lv 10 | Legend 2000 -> Aran 2100 by quest at lv 10 | Evan 2001 -> 2200 at lv 10 by quest |
| `BotSeed.place` | returns early (>=1e8) -> bot is stuck in the tutorial chain | same | same |
| `BotCreate` plan/BRANCHES | needs 5 new lines `{1100,1110,1111}`, `{1200,1210,1211}`, `{1300,1310,1311}`, `{1400,1410,1411}`, `{1500,1510,1511}` (v83: no 4th job for Cy; JobAdvance table lists 1112 etc. as Job enum only) | `{2100,2110,2111,2112}` | `{2200,2210,2211,...,2218}` (10 stages: 2200,2210,2211,2212,2213,2214,2215,2216,2217,2218) |
| `alt()` branch calc | `job/100` of 1100 = 11 -> never equals any BRANCHES `l[0]/100` -> filter keeps all 5 Explorer lines, harmless for Cy as main; but a Cy main never gets another Cy line | 2100/100=21 same | 2200/100=22 same |
| `BotSeed.seed` GEAR lookup | `BotBuild.GEAR.get(path[1]/10)` keys 11,12,13,21..52 only; Cy 1110/10=111 -> null | 211 -> null | 221 -> null |
| `BotSeed.place` home town | `firstJob/100` = 11/12/13/14/15 -> `default` Lith | 21 -> Lith | 22 -> Lith |

### Work items
1.1 **Public look accessors** in `MakeCharInfoValidator` (3 one-line statics). S.
1.2 **`BotCreate.create(kind)`**: pick creator by class (`NoblesseCreator/LegendCreator/EvanCreator` instead of `BeginnerCreator`), look from the matching validator. Aran/Evan have fixed gear so random look only varies face/hair/skin. S-M. Dependency 1.1.
1.3 **Class mix** in `newcomer()` and `plan(i)`: add a class pick before `BRANCHES[r.nextInt(5)]`. S. See share proposal below.
1.4 **Tutorial skip (the key design decision).** Options:
   a. Like commit 9ad81379b (Maple Island skip): at creation/seed, level the bot to its first-job level, **set the job directly** (`changeJob`) and warp it to the class hub. This is the lazy, population-friendly path and consistent with how Explorers are made; it skips quests entirely. Needs the quest agent's agreement that "tutorial skipped, job set by code" is acceptable (Evan: changeJob already creates the dragon, `Character.java` ~1285-1310 `hasSPTable(newJob) && newJob != 2001`; `createDragon()` at `:10528`).
   b. Bots really play Ereve/Rien/Evan tutorial chains. Much larger (quest agent) and the tutorial maps are CANNOTMIGRATE with scripted portals. L.
   Recommended default: (a) for resident seeding and fill, with the real quest chain only as the upgrade for later jobs the quest agent owns. Warp targets: Cy -> Ereve 130000000 (fieldLimit 0, town) or Victoria town; Ar -> Rien 140000000 (fieldLimit 0) then Henesys; Ev -> Henesys / Evan farm 100030100 area (see section 4). `BotSeed.place` needs a `mapId >= 1e8` exception list (130030000, 914000000, 900010000 and their chains 1300300xx, 9140xxxxx, 9000101xx) so a newly created or stranded bot is moved out. M.
1.5 **BotSeed** per-class tables: GEAR (2nd-job gear by `job/10`), home town switch, `levelNeeded` for Cy/Ar/Ev (first job 10, 2nd job 30 for Cy and Ar, Evan has 10 steps: 10/20/30/40/50/60/80/100/120/160 per server `JobAdvance`/quest agent - UNVERIFIED exact levels), and **Cy cap 120**. S-M. Dependency: build/gear agent for the gear tables.
1.6 **`BotCreate.alt` branch filter**: compare class families, not `job/100`. Today an Explorer main never gets another-branch alt of Cy/Ar/Ev (list has only Explorer lines). Decision needed: may a Cy main spawn an Explorer alt, an Explorer main a Cy alt (owner question Q3). S.
1.7 **Account rule for Cygnus**: none in server code (CreateCharHandler checks only name, look, slots). Real v83 required a level-120 ... no: a real Noblesse needs no prior char; nothing to implement. Confirmed no Evan/Aran 1-per-account limit in server code. A real client (not a bot) would see all three buttons. No work, just do not invent a rule. UNVERIFIED: patched client buttons (EVAN-DUALBLADE-SCOPE.md says Evan runs on v83 client via MapleEzorsia; irrelevant to bots).
1.8 **Cygnus 120 cap and rotation**: `Character.getMaxClassLevel()` = `isCygnus ? 120 : 200` (`client/Character.java:5462`); `getMaxLevel` ignores job range because `USE_ENFORCE_JOB_LEVEL_RANGE: false` (config.yaml:243). A Cy bot at 120 stops gaining exp. Impacts: (i) `plan(i)` and `MAX_LEVEL 199` must cap Cy at 120 or seeded Cy would be unreachable levels; (ii) `BotSolo` grind loops that wait for "level X to advance" never trigger; (iii) a Cy sitting at 120 still has full habit playtime, so it hangs around the top-of-content maps (~113 content end per BOT-MAP-SPREAD-PLAN.md) and adds crowd there without any exp reward -> choose behaviour (farm for money/scroll/boss drops only, or leave the daily rotation) - owner question Q2. M.
1.9 **Evan/Aran quest chains are separate**; Evan cash mastery books and skill books are in section 3.

### Class-mix share proposal (OWNER QUESTION Q1)
Population principle in docs says "all Explorers" today. Proposal for newcomer/fill picks (as a starting point only): Explorers 82%, Cygnus 9% (1.8% per line), Aran 4.5%, Evan 4.5%. Reasoning: real private servers skew heavily Explorer, Aran/Evan are less common but visible; Cy is five lines so each line is small. At 500 new/day that is ~45 Cy, ~22 Aran, ~22 Evan a day. LIVING_MAX 20,000 would hold ~1,800 Cy, ~900 Aran, ~900 Evan. Important arithmetic: Cy cap 120 means each Cy line caps out; at lv 120 the Explorer branch 4th-job (120+) share is what keeps PQ/endgame maps populated, so Cy should not take share from the 4th-job population. UNVERIFIED: whether the owner wants class parity (e.g. Evan 10%).

---------------------------------------------------------------------------

## 2. Rotation

### Current behaviour
- `life/BotWorld.java`: `ONLINE_MAX 5000`, `FILL_PER_MINUTE 20`, `FILL_TO 4300`, `LOGOUTS_PER_MINUTE 40`, `PENDING_ALTS_MAX 3`, `ALT_LEVEL 30` (l.80-81). Alt creation at l.574-577: `pendingAlts > 0 && quotaLeft(madeToday) > 0 && r.charId == main.get(accId) && lowest.get(accId) >= ALT_LEVEL && (HARDCORE habit || wait)`. Login choose by habit/weight (`life/BotLife.java` ~150-356), session budget casual 60-120 min, regular 180-240, hardcore 300-360; LIFE_DAYS 40; offline 36 h first in line; map crowding caps 3-12 per training map.
- **No-lifers**: `BotLife.pickNolifers` (`life/BotLife.java` ~207-232). Rows `{accId, charId, level, job}` from `BotWorld.load()` (`BotWorld.java:173-185`). Filter `x[3] >= 100`, **class key = `x[3] / 100 % 10`**, per class top `max(1, round(size * 0.02))` by level then older char id. `benched(accId, charId)` makes a no-lifer's alts never log in. Doc rule (BOT-FEATURES-AND-RULES.md l.43): "no-lifers per class warrior..pirate, at least one each".

### What breaks
- `playable()` gate (section 0).
- **pickNolifers keys merge classes**: 1100/2100 -> key 1 (warrior), 1200/2200 -> key 2 (mage), 13xx -> 3, 14xx -> 4, 15xx -> 5. So Aran/Cy warriors compete with Explorer warriors for the 2% slots; Cy (cap 120) never beats a 150+ Explorer, so **Cy gets no no-lifers**, and Evan mages compete with Explorer mages. And jobs **1000, 2000, 2001** (job >= 100, `/100%10 == 0`) form a spurious **class 0** group: `max(1, ...)` guarantees one level-~1-10 beginner no-lifer who then benches its account's alts (this also hits any bot created at 1000/2000/2001 before advancing). Evan 2001 specifically sits there for the first 10 levels.
- Rows: if the whole world also contains Beginner perma bots (job 0) they are excluded by `>= 100` (correct).
- Alts: the alt trigger works for any class (lowest level >= 30); `BotCreate.alt` result list is Explorer-only (1.6). A Cy main (cap 120) reaches 30 quickly, so Cy accounts will spawn alts as fast as anyone; fine.
- Cap 120 interplay: the "no-lifer" for a class is meant to be the highest-level char; for Cy that is a 120 char that no longer progresses -> a no-lifer playing 8h/day without exp. See Q2.

### Work items
2.1 Replace the class key with a **family key**: Explorer 1-5 (job/100 for job<1000), Cy 11-15 (job/100), Aran 21, Evan 22; compute `families = job >= 1000 ? 10 + (job%1000)/100 : job/100`, exclude 1000/2000/2001 (beginner-stage). Top 2% per family. S. Rule "at least one each" then applies to 5 + 5 + 1 + 1 = 12 families. Risk: Cy no-lifers exist but cap at 120 (they will sit there).
2.2 Rotation weights: add a per-family target share so the 5000-online picture is balanced (online population should mirror the roster; today it just follows habit/weight). Nothing needed unless owner wants class quotas (Q1). S.
2.3 `playable()` list per class gated by combat availability (section 0). S.
2.4 A balance monitor line in BotStats (see 7). S.

---------------------------------------------------------------------------

## 3. Item buying and economy

### Current behaviour (summary)
- Errand/shop runs: `life/BotErrand.java` (`:120` beginner fare discount `getJob().getId()==0`), `shop/` (BotShop, BotPlan, BotGear, BotValue, BotSupply, BotPotion, BotTrade, BotMarket, BotStall, BotStorage, BotCraft, BotScrolls...). Gear choice `shop/BotGear.java`: `meets()` uses `job/100 % 10` for reqJob bits (correct for 11xx/12xx/13xx/14xx/15xx/21xx/22xx, because the client does the same: Cy 11xx->warrior ... 15xx->pirate, Aran 21xx->warrior, Evan 22xx->mage; **no server job check** in `ItemInformationProvider.canWearEquipment` ~1962-2040, bots check it themselves). Item.wz reqJob has only Explorer bits (0,1,2,4,8,16, combos, -1 beginner-only) so every Cy/Aran/Evan item shopping works by branch bits.
- `BotBuild.branch(job, weaponType)` returns **null for `job < 100 || job > 522`** (`life/BotBuild.java` ~663-665). `LINES`/`GEAR` keyed `job/10` for Explorer 2nd-job lines only (11,12,13,21,22,23,31,32,41,42,51,52).

### What breaks (verified by reading each consumer of `branch(...)`)
| Site | Behaviour with null branch / job id | Effect |
|---|---|---|
| `shop/BotSupply.java:157-165` `ammoGroup` (callers `BotPlan.java:188,:374`, `BotShop.java:693`, `BotSupply.java:237,263`) | group 0 | **Wind Archer never buys arrows, Night Walker never buys stars**, no restock. Thunder Breaker (knuckle) needs none; Aran/DW/Ev none. |
| `shop/BotValue.java:~539` `rollQuality` | caster test `b.main()==256` false | Blaze Wizard/Evan rated on the wrong stat (STR/DEX, ignores MAD/INT): wands/staves/mage gear valued wrong, equips mispriced and mis-bought. |
| `shop/BotGear.java:~778` `scrollFor` / `BotScrolled.java:124` | no branch | Picks attack (PAD) scrolls for wands/staves; wasted slots. |
| `shop/BotGear.java:~753` `sec` | null | stat secondary missing (AP priorities for equips). |
| `shop/BotGear.java:~286-300` `weaponFits` | falls to "any warrior Gear weapon" for non-Explorer warriors | Aran may wear/buy sword, axe, spear, mace instead of polearm; Aran skills need a polearm (UNVERIFIED which weapon types skills require; combat agent). Cy warriors may use 1h/2h swords/axes/maces per Cygnus skill set - UNVERIFIED which. |
| `BotBuild.spend` (AP/SP, `:866+`) | skips AP/SP | build agent's scope. |
| `shop/BotShopData.java:272` `hpShare` (`job%1000/100`) | OK | potion HP ratio fine. |
| `shop/BotShopData.java:208` `ammoCount`, `:379` `weaponId` | job independent but ammo via `ammoGroup` | see above. |
| `shop/BotPotion.java:24` `floorPct`: `job/100 == 1 ? WARRIOR_FLOOR 40 : OTHER_FLOOR 55` | 1100/100 = 11, 2100/100 = 21 | Cy/Aran warriors drink at 55% instead of 40% -> over-spend on potions. Fix: `job%1000/100 == 1`. S. |
| `shop/BotTrade.java:660` `bit = asker.job() >= 100 ? 1 << (asker.job()/100 - 1) : 0`, `:669` `g.reqJob() == 1 << (job/100 - 1)` | 1100 -> `1<<10`, 2100 -> `1<<20` | **No equip/scroll offers matched** for Cy/Aran/Evan askers (bots and real players). Fix: `job%1000/100 - 1` (and beginner 1000/2000/2001 -> 0). S. |
| `shop/BotStorage.java:63,:92`, `shop/BotMarket.java:101`, `shop/BotStall.java:70,:102`, `shop/BotCraft.java:99,:170` | pass `bot.getJob().getId()` into `BotValue.value(...)` / `ownJob` | **UNVERIFIED in detail**; all funnel into `BotValue.ownJob` below. |
| `shop/BotValue.java:692-696` `ownJob` | reqJob bit -> Explorer id `x100`; else holder's job | A Cy holder of a "warrior" item evaluates with job 100 instead of 1100, which is actually fine for value maths (branch bits) but then `BotValue.value` sees Explorer id and never accounts for Aran polearm lock or Evan caster. Borderline, mostly harmless. UNVERIFIED. |
| `shop/BotShopNames.java:243` `personal()` uses `c.getJob().name()...` | enum name `DAWNWARRIOR3` -> "Dawnwarrior3 stuff", `EVAN9` -> "Evan9 selling gear", `ARAN2` | cosmetic stall titles broken. Use `GameConstants.getJobName` (`GameConstants.java:324-342`: strips digits -> "Dawnwarrior", "Evan", "Aran"; good enough, Evan lines ("Evan1".."Evan10") all read "Evan"). S. |
| `shop/BotShopNames.java:38` canned title "Cygnus gear cheap" | fine, exists already. | |

### Class-specific buying needs
- **Weapons by class** (item-type id /10000 = weapon type): Cy Dawn Warrior = 1h sword (130) 1h axe (131) 1h blunt (132) + 2h; Blaze Wizard = wand (137)/staff (138); Wind Archer = bow (145) (UNVERIFIED crossbow too? v83 WA is bow only); Night Walker = claw (147) + stars (2070xxx); Thunder Breaker = knuckle (148). Aran = polearm (144) (per skill requirements; UNVERIFIED), Evan = wand/staff (137/138) (Evan 2001 starts with sword 1302132 per MakeCharInfo; Evan skills require wand/staff UNVERIFIED). Item-type -> `BotBuild.Gear` must be extended: one `Gear` entry per new line in `LINES/GEAR`, owned by the build agent; world side only needs `ammoGroup` entries for Wind Archer (arrows 2060) and Night Walker (stars 2070; claws 2070) and 0 for the rest. S, dependency build agent.
- **Potions/food**: unchanged (`BotPotion`, `BotShopData` kinds HP/MP); MP users: Blaze Wizard and Evan are casters, they use `hpShare` mage 0.3 (job%1000/100==2 OK for 12xx/22xx). Cy warrior `hpShare` 0.7 OK. S none.
- **Skill books / mastery books**: `shop/BotShop.java:71` `BOOK_SHOP = 2080001` (Sly), `book()` ~800-840. `BotBuild.bookSkills(chr)` returns empty for `job % 10 != 2 || job/100 == 22` (`life/BotBuild.java:849-851`) -> Evan never buys; Cy (cap 3rd job, no 4th in v83: 1111, `1112`...) and Aran (2112 `% 10 == 2` OK) behave Explorer-like. For Aran 4th job (2112) the AyumiLove table path exists for Explorer jobs only (`BotBuild`); an Aran book table has to be supplied (build agent). Evan: `Skill.isFourthJob()` hardcodes Evan ids 22170001, 22171003, 22171004, 22181002, 22181003 (Evan jobs 2217/2218 are not `%10==2`).
- **Evan Sly shop** (`db/data/166-evan-shops-data.sql` + `176-evan-cash-mastery-books-at-sly.sql`, `EVAN-CASH-MASTERY-BOOKS-SPEC.md`): 17 rows from changeSet 166: 4 skill books `2280026-2280029` + 13 mastery books `2290140-2290152`, positions 156-172, 5,000,000 each (note: docs/bot-money.md says 172 books incl. 4th job + Evan); 3 cash mastery books from changeSet 176: `5620006` Magic Guard lv30 250k, `5620007` Magic Booster lv60 500k, `5620008` Critical Magic lv60 500k (positions 173-175). `BotShop.book` considers only `itemId/10000 == 229` (l.812) and `ii.getSkillStats(itemId, jobId)`, so **cash books (562xxxx, CASH inventory) are invisible to BotShop**, and using them needs `UseCashItemHandler`; `BotCashUse` only handles Hammer/Karma. Evan books must be bought by stage (SP are per stage, `BotBuild.java:811-813` `overspent` skips Evan: moving points between stages would strand them). Work: 3.1 Evan `bookSkills`; 3.2 cash-book purchase + use flow; 3.3 mesos target per stage (total cost 17 books x 5M = 85M + cash 1.25M); Evan will compete with 4th-job Explorers for the 5M book shopping list - makes Evan the largest single book spender; check the bot meso income per level (bot-money.md) so Evan can afford the books at the right stage or buying is delayed (book purchase vs level gating). M-L; depends on quest/build agents.
- **Scrolls** (`BotGear.scrollFor`, `BotScrolled`, Tulcus 1052104 scroll shop, Inkwell): `BotGear.scrollFor` null-branch (above) is the break; the shops themselves accept any class. S after build agent supplies Branch objects.
- **Free Market / stalls / valuation**: `BotMarket` demand keyed through `BotValue.value(item, jobId)`; items bought by class: Cy gear is Explorer gear (same item ids; reqJob bits), Aran polearms (144xxxx) have low Explorer demand (only Spearman polearms) but a new demand source (Aran), Evan wands/staves share demand with mages, **Evan dragon equipment** (`ItemConstants.isDragonItem` 1940000-1979999, slots -1000..-1003, 12 items in Character.wz/Dragon) - `BotGear.slotOf` ignores them, so bots neither wear nor value them. New items bots can sell: Evan hunting drop items already in drops (changeSet 155-159, 168 mastery-book drop data), tradable mastery books (Evan books 2290140-2290152 drop like others). Stall titles (`BotShopNames`, `BotStall`) need nothing. S.
- **Askers**: BotTrade equip/scroll offers broken for new classes (table above). The `BotErrand` beginner fare discount at `:120` (`getJob().getId()==0`) means Noblesse 1000 / Legend 2000 / Evan 2001 pay full ferry fare (low impact, S).

### Work item summary (section 3)
3.A Fix job arithmetic: BotPotion.floorPct, BotTrade bit and classWeapons, BotErrand beginner discount. S (all ~1-line).
3.B `BotBuild.branch/LINES/GEAR` entries for Cy/Aran/Evan lines (build agent) and `ammoGroup` entries for WA/NW. M, dependency build agent. Without these: ammo, scrolls, rollQuality, weapon lock all wrong.
3.C Books: Evan `bookSkills`, Aran 4th-job list, cash book flow. M-L.
3.D Dragon equip slots (optional): `BotGear.slotOf` for -1000..-1003 + valuation. M. Can be skipped at launch (dragon naked, which is the default state anyway) - recommend skip.
3.E `BotShopNames.personal` job-name. S.
3.F Economy sim: re-run `BotJobSkillsSimTest`-style and meso-income sims per new line (docs mention per-Explorer-job sim). M.

---------------------------------------------------------------------------

## 4. Travel and training maps

### Current behaviour
- Graph: `life/BotTravelMap.java` portals + `@goto` links: `linksOf` (:257-273) adds a link to every `GameConstants.GOTO_TOWNS` value (`constants/game/GameConstants.java` ~75-90, **includes "ereve" 130000000 and "rien" 140000000**) when `n.gotoOk()` and (`t >= MAINLAND(100_000_000)` or `map < MAINLAND`); `gotoOk = !MiniDungeon && !(fieldLimit & 0x10 CANNOTMIGRATE)`. So a bot in Victoria can @goto Ereve and Rien (both fieldLimit 0, towns, verified WZ) and back. There is no ferry ride needed for the bot (it uses @goto), although `life/BotTravel.java:145` `RIDES` models boats (Orbis, Ellinia, Lith->Rien `FROM_LITH_TO_RIEN 200090060`/`FROM_RIEN_TO_LITH 200090070`, `FROM_ELLINIA_TO_EREVE 200090030`...). UNVERIFIED whether the graph builds rides for the Ereve/Rien ships (grep shows constants in MapId only, not in RIDES).
- Training pool: `life/BotZones.java` ZONES table has no Ereve/Rien/Evan farm zone; `BotZones.trainable` excludes areas >= 900 (EVENT_AREA) and `!walkable`; unknown areas fall under OTHER (weight 0.3). `BotWorldTown.pickTown` (:44-58) treats `getMapId()/1_000_000 <= 2 && !sails` as Maple Island. `life/BotTown.java`/`BotHangout.java` list town hangouts.
- BOT-MAP-SPREAD-PLAN.md: training pool is the classic 321-map list (UNVERIFIED location of the list: not found in BotZones; likely a generated table / `BotTrainingMaps` class not located), content thin above lv 70 and ends ~113; hot-map caps 3-12 per map; "G2 no goto into continent 0".
- Verified WZ map facts: Ereve 130000000 portals: east00 -> 130030006 (-> 130030005 tutorial chain), no mobs; Rien 140000000: walkable to 140020000 (lv3 Murupa x21), 140020100 (lv5 Murupia x12), 140020200 (lv7 Murumuru x18), 140010100 (lv1 Muru x3), 140010200 (lv9 Murukun x13); Ereve Tino/Tiv/Timu/Tiru/Tiguru maps 130010000 (lv1-3), 130010100 (lv5-7), 130010200 (lv7-9) (reached from the Noblesse tutorial chain, UNVERIFIED connectivity from 130000000 - the BFS from Ereve town reaches only 130030005/6); Evan farm 100030000 (lv7-10 pigs/mushrooms x62), 100030001 (lv20-22 x23), 100030103 (fox lv7), 100030300 (lv4 Stump x8), 100030310 (lv7 Pig x20), 100030320 (lv10 x27) - all not CANNOTMIGRATE (100030100 fieldLimit 0x2422ec ok, 100030300 fieldLimit 4); 100030000 portals link to 100020000 (Henesys hunting), 100040000, 120010000, 100030400/100030001. Evan start 900010000 (CANNOTMIGRATE). Aran start 914000000 (CANNOTMIGRATE).

### What breaks
- The first-job levelling band 1-10 for Cy/Aran/Ev: Explorers do this on Maple Island (skipped by `BotSeed.skipIsland`). If we warp new-class bots past the tutorials (1.4a) they arrive in Victoria with job + level 10 and join the normal training maps; they have no early-level map spots of their own -> **no new map work needed** for lv10-120.
- Ereve and Rien are reachable but never chosen: no zone in `BotZones`, so unless a quest agent needs them (job-advance NPC: Cygnus 2nd/3rd job NPCs are in Ereve? UNVERIFIED which maps hold Cy job advancers; Aran job advance NPC (Lirin) is in Rien and Aran 1st-job quest rooms, Evan job via Mir in 100030xxx / Henesys? UNVERIFIED), the bots will not travel there. `BotZones` OTHER weight 0.3 might send a few.
- Ereve-specific: Cy 2nd/3rd job quests may need Ereve NPCs (UNVERIFIED), so travel must support `want = Ereve` for quest steps (quest agent).
- Level ranges: Aran/Evan from 120-200 compete in the same thin 100-113+ content as Explorer 4th jobs; hot-map caps (3-12) will push them to more maps. Cy (cap 120) will pile at lv 100-120 maps (Aqua Road/Temple of Time-level maps UNVERIFIED which maps in the pool). If `bot-population` plan keeps content filled for 100-200, adding a cap-120 class increases demand at 90-120 but supplies no 120+; a class-mix choice (Q1) affects crowd. Quantify: say Cy 9% of ~5000 online = 450 on-line Cy; if all 450 sit at 100-120 they use 12+ top maps at cap 12 -> 36 maps ... hot-map crowding is the risk. The seed table for Cy must spread them over 10-120, not only the top (`plan(i)` tiers 0-4 for Explorers; Cy needs its own tiers up to 3).
- Boat rides: Cy/Ar/Ev can use the same RIDES; fares are discounted only for jobId 0 (`BotErrand.java:120`).

### Work items
4.1 Verify `RIDES` covers the Rien and Ereve ships or use @goto only. S (verify).
4.2 Add Ereve (130000000) and Rien (140000000) as hangout/town entries (BotHangout/BotTown) so Cy/Aran bots appear there naturally. S-M. Small mobs in Rien/Ereve areas (lv 1-9) are outside the Explorer lv10+ training range; skip as training.
4.3 Cy cap-120 map choice rule: no training maps above level 120 for Cy (they cannot level); route them to farm for drops. M (design).
4.4 Evan: farm area 100030xxx connected into the existing Victoria graph (portals from 100030000) - verify the training maps filter lets bots enter it (it holds lv 20-22 mobs 100030001: Blue Mushroom, Horny Mushroom x23 - an extra lv20 map). S.
4.5 Class-specific early spots: none needed if skip (1.4a). L only if tutorials are played.
Risk: tutorial maps 130030000, 914000000, 900010000 are CANNOTMIGRATE or scripted; a bot stranded there cannot @goto; BotSeed must warp via `changeMap`. See 1.4.

---------------------------------------------------------------------------

## 5. Parties and PQs

### Current behaviour
- `party/BotKpq.java`: `JOBS` map keys are Explorer ids only (l.67-72); `jobName(job)` (l.154) `JOBS.get(job % 100 == 0 ? job : job - job % 10)` returns null for 1xxx/2xxx -> `phrase()` returns null -> **`BotKpq.join` (l.161) and `BotKpq.wanted` (l.184) refuse**. `BotLpq.wanted` and HPQ call `BotKpq.wanted` (UNVERIFIED for HPQ path; per summary BotLpq.wanted delegates). Consequence: **every Cy/Aran/Evan bot is excluded from all KPQ/HPQ/LPQ lobbies**, so "every PQ stays populated" does not extend to new classes and, worse, they take no lobby slots away. But KPQ is lv 21-35, HPQ 10+, LPQ 35+, so Cy/Aran/Evan at those levels play no PQ at all.
- Lobby text: `party/BotKpqLobbySpam.java:17` `WANTED = {"mage","cleric","sin","warrior","bowman","thief"}` and `say(level, job, ...)` where `job = jobName(c.getJob().getId())`, so a new-class bot would print `null`->NOOB beginner phrase (`job != null ? job : NOOB[...]`). Lobby rule: "varied jobs, one branch at most a quarter" (`BotLpq.wanted`, BOT-FEATURES l.48-110).
- `party/BotLpq.java:138` `branch(job) = job%1000/100` (correct family), `:142` `magic()` = branch 2 (Evan 22xx and Blaze Wizard 12xx count as mage), `:146` `darkSight(bot)` = skill 4001003 learned, `:152` `wanted`, `DARK_SIGHT = 4001003` (:60). `BotLpqLead.java:30,:141,:176`: duties = first mage **with Teleport** (`BotSkillMove.teleportRange(o.bot) > 0`), Dark Sight thief, shooter. `move/BotSkillMove.java:22` `TELEPORT = {2101002, 2201002, 2301001}` (Explorer F/P, I/L, Cleric); verified in String.wz: **Blaze Wizard has Teleport 12101003, Evan has Teleport 22101001**, not in the list -> BW/Evan mages are never "the Teleport mage" and cannot Teleport in LPQ stage 4/5 or on maps (movement planner never uses their Teleport either). **Night Walker has Dark Sight 14001003** (not 4001003) -> not counted as the Dark Sight thief. UNVERIFIED: whether v83's LPQ stage rooms accept Cy classes' skills - the stage logic checks position/skills only via bot code, not server.
- `party/BotAlly.java:57-70` `Role.of(job)` switch on `job/10`: only Explorer lines -> Cy/Aran/Evan -> `NONE` (no party buffs; Maple Warrior 22171000 for Evan at 2217, Cy have Cygnus-specific buffs; Recovery Aura 22161003; Blessing of the Onyx 22181000; Meditation 12101000 BW; Final Attack etc. are combat agent). `party/BotSummon.java:334-337` already handles `job/1000 == 1` stat formula for Cy warrior/thief/pirate (DEX flat) - Cy-aware; mage `g==2` paths cover Evan/BW. That code is for summon damage maths (UNVERIFIED which skill it belongs to; likely combat scope).
- PQ roster: `BotLpqLead` always includes a Teleport mage, Dark Sight thief, shooter; a lobby of 6 may be built from Explorers only if new classes cannot fill duties. That is safe (no PQ regression).

### What breaks / missing
- `BotKpq.JOBS/jobName`: **no new-class bot ever enters a PQ lobby.** Fix: make `jobName` map by branch family: warrior/mage/bowman/thief/pirate from `job%1000/100` (1100/2100 -> "warrior", 1200/2200 -> "mage", 1300 "bowman", 1400 "thief", 1500 "pirate"), keep Cleric/Sin... which are Explorer 3rd-job phrases only for Explorer ids. S.
- LPQ duties: Evan/BW mages have Teleport (verified ids 22101001/12101003) -> add to `TELEPORT` array (movement + LPQ duty); Night Walker `14001003` Dark Sight -> accept both ids. S each, but touches `move/BotSkillMove.java` and `BotLpq` (combat/movement agent's overlap). Dependency: those skills learned via the build agent.
- Party roles (`BotAlly.Role.of`): add Cy/Aran/Evan buff lists (Evan: Magic Guard 22111001? that is self; party buffs: Maple Warrior 22171000, Recovery Aura 22161003 (UNVERIFIED who benefits), Blessing of the Onyx 22181000; Dawn Warrior Soul/Combo etc. self only; Wind Archer Soul Arrow 13101003 self; Cy Maple Warrior? Cygnus `Empress's Blessing`? UNVERIFIED). M, combat agent.
- Rule "one branch at most a quarter of the lobby" works on `job%1000/100` so Cy warriors count together with Explorer warriors; fine.
- HPQ and KPQ hand-off: 'Cy/Aran bots need job-name text' only.
- PQ level pool: KPQ lv 21-35 / HPQ 10+ / LPQ 35+ are populated by Explorers; adding Cy/Ar/Ev changes composition only after the fix; the "every PQ populated" requirement does not depend on new classes since the Explorer fill already works.

### Work items
5.1 `BotKpq.jobName` family mapping (+`BotKpqLobbySpam` NOOB fallback stays). S.
5.2 TELEPORT / DARK_SIGHT ids extended (BW 12101003, Evan 22101001, NW 14001003). S.
5.3 `BotAlly.Role.of` for new lines. M (needs skill ids from combat agent).
5.4 PQ share check: ensure a cap-120 Cy can still do KPQ(21-35)/HPQ/LPQ(35+): none blocked by level (Cy is lv 120 max) - OK. S.
Risks: LPQ stage logic leans on Explorer skills (Teleport, Dark Sight). If extra classes are allowed to take those duties, the stage may fail where the extra skills move differently (UNVERIFIED Evan Teleport range = same formula? `BotSkillMove.teleportRange(level)` uses Explorer data: 130 + 2*(lv-10); verify WZ for 22101001/12101003).

---------------------------------------------------------------------------

## 6. Towns, hangouts, chat, persona, names

- **Names**: `life/BotNames.java:12-16` `JOB` word filter already lists "noblesse", "cygnus", "nightwalker", "thunderbreaker" (a name never contains a class word) but not "aran", "evan", "legend", "dawn", "blaze", "wind", "combo", "dragon", "mercedes", "evan" etc. Names are generated class-free (Beginner at creation), so the 3 new classes need only: add "aran", "evan", "legend", "dawnwarrior", "blazewizard", "windarcher" to `JOB` if the owner does not want class-ish names (`"Dragon"` is in the ANIMAL list, a fine name). Real players do use "Evan"/"Aran" as IGNs, but the existing rule is "no job word". S.
- **Persona**: `brain/BotPersona` (shop, social, talk, risk, generous traits) has no class-specific traits (UNVERIFIED by full read; grep for job in BotPersona shows none). Habit/playstyle (bot-playstyles.md) is Explorer-only: per-job playstyle table (HP potion thresholds, mob selection) - combat agent. S-M if a new class needs a style preset.
- **Chat that prints the job**: `party/BotParty.java:247` LEVEL answer `"lvl N " + getJob().name().toLowerCase()` -> "dawnwarrior3", "evan9", "aran2"; `brain/BotBrain.java:149,497,506,516,577`, `brain/BotChatter.java:56`, `brain/BotReact.java:296`, `life/BotBrowse.java:264` (log), `life/BotShopNames.java:243` use `getJob().name()` raw enum (LLM prompt FACTS and chat). Real players say "lv 70 dawn warrior", "evan lv 100". Fix once: helper `jobLabel(Job)` using `GameConstants.getJobName` ("Dawnwarrior", "Evan", "Aran") - still awkward for DW ("dawnwarrior"); a small display-name map would be better (Dawn Warrior, Blaze Wizard, Wind Archer, Night Walker, Thunder Breaker, Aran, Evan). S-M, 8 call sites. Risk: LLM FACTS prompt strings; no behavioural dependence.
- **Chat lines**: `life/BotHangout.java:72` lines like "just got my 3rd job!!", "lf party for ludi pq" are class-neutral; `BotKpqLobbySpam` WANTED list "sin/cleric" is PQ-composition. `life/BotShopNames.java:25,38-40,131-132` canned stall titles mention Explorer classes generally ("Cygnus gear cheap" already present). Optional flavour lines for new classes (e.g. "aran combo ftw", "evan dragon cute", "cygnus lvl 120 cap lol"): S, low value. Cap-120 chat: a Cy hitting 120 should say "maxed ... where do i go"? Q2.
- **Look/style**: `life/BotLook.java`, `BotStyle.java`, `BotSalon.java` operate on face/hair ids (`face/100%10` lens digit, hair colour `id%10`), class-agnostic. Verified MakeCharInfo faces/hair for Cy/Ar/Ev are normal ids except Aran fixed gear; `BotSalon` face change `face/1000*1000 + lens*100 + face%100`: Aran faces 20100/20401/20402, 21700, 21201, 21002 - the lens digit scheme works, but a few Aran-only faces (21xxx female) are not in Explorer face lists, so the salon may swap them to a non-Aran face; harmless. UNVERIFIED which hair/face lists the salon draws from.
- **Equipment look**: Aran/Evan start with fixed outfits; bots buy clothes by `BotWardrobe` (UNVERIFIED), mercedes none.
- **Hangouts**: none needed; Rien (140000000) and Ereve (130000000) could be flavour hangouts (4.2).
- **Megaphone / spam** (`BotMegaphone`, `BotSpam`): job-neutral (verified by grep: no job words).
- `Evan` special: dragon (Evan job >= 2200) spawns a Dragon map object; bots never send `MOVE_DRAGON` (`net/server/channel/handlers/MoveDragonHandler.java` handles it for real clients) -> the dragon sits at its spawn point while its owner moves, visible to real players on that map. UNVERIFIED how `Dragon` position follows (it is set from the packet). Cosmetic bug; see 8.

---------------------------------------------------------------------------

## 7. Stats and reporting

- `BotStats` / `BotTruth`: grep found **no job grouping** (no `/100`, no per-class counters) - they report totals, so nothing breaks (UNVERIFIED for any dashboard that groups by `job`).
- `Bot.java:298-317` emits `BotEvents.Kind.JOB` with raw job id when the job changes; `BotRoster.java:171` LOGIN event logs `chr.getJob().getId()`. Logs are raw ids; any consumer that decodes `/100` assumes Explorer (UNVERIFIED consumers: scripts in `tools/`? not searched).
- Needs: class-family counters in the BotWorld minute log (online/roster by family: Explorer 5, Cy 5, Aran, Evan) so the class mix (Q1) can be watched; no-lifer count per family; per-family level histogram to verify "every level range populated" for lv 10-200 and the Cy 120 wall. S-M. `BotWorld` already has `online`/`roster` lines; add family tally. Without this the owner cannot see whether Cy at 120 pile-up exists.
- Bot-economy sims (`docs/work-plan/bot-economy-plan.md`, `BotJobSkillsSimTest`): per-Explorer-job test data; new lines need entries (build agent).

---------------------------------------------------------------------------

## 8. Performance

- Budgets (docs/BOT-PERF.md): live 2,300 bots about 50 us per bot-tick, ~7 of 14 pool threads; FM map 388 bots 9.4 ms/beat critical path; 3000 bots about 4.6 of 16 cores, p95 beat about 10 ms of 16; movement broadcast per bot every 510 ms (`BotBody.SEND_MS`).
- 5000 online is the owner target; BOT-PERF numbers (3000 bots = 4.6 cores) extrapolate to ~8 cores at 5000 (UNVERIFIED linear). The new classes do not change per-bot logic cost by themselves.
- **Evan dragon**: `Character.createDragon` (Character.java:10528) and map `addPlayer` spawn a Dragon object per Evan >= 2200 owner (UNVERIFIED exact spawn path), but the bot sends no MOVE_DRAGON, so cost is one spawn packet per map entry per viewer (like a pet); zero per-tick cost. If the combat agent decides dragons should visually follow (a `BotDragon` that emits move packets every ~500ms), that doubles movement broadcast for Evan bots (one extra broadcast each 510 ms): with 4.5% Evan of 5000 = 225 bots, +225 broadcasts/0.5 s, a ~4.5% increase in broadcast volume. Acceptable. S-M if implemented.
- **Aran combo**: Combo Ability counter (21000000) and Combo Attack buff packets: the combo state is server-side (buff stats) and in v83 combos send `GIVE_BUFF`/combo update packets per hit; for bots hitting 2-5 times/s this is 1 packet per hit per viewers on the map. UNVERIFIED packet path; ~equal to Crusader Combo (Explorer, 11111002? no). Combat agent decision. Risk low.
- Class-crowd skew: Cy at 100-120 piling in the same maps (hot-map cap 3-12) - performance is map-bound (FM-like 388 bots 9.4 ms): spawn caps (4.3) prevent pile-ups.
- Login churn: `FILL_PER_MINUTE 20`, `LOGOUTS_PER_MINUTE 40`; no new cost. BotSeed.place per login: extra DB reads for new classes none.
- Per-bot SP/AP: Evan SP per stage (10 jobs) leads to more `BotBuild.spend` work at advances only.
- Size: S (monitor), no L item expected.

---------------------------------------------------------------------------

## 9. Job-id arithmetic sites in server/bot (non-fight) that assume Explorers

Source: grep (`jobsites.txt` in scratchpad: job getId / `/100` / `%1000` etc., excluding fight/ and physics/), each classified by reading. J = jobId. Cy = 11xx-15xx, Ar = 21xx, Ev = 22xx, B = 1000/2000/2001.

| # | Site | Expression | Intent | Wrong for | What happens | Fix |
|---|---|---|---|---|---|---|
| 1 | `fight/BotAttack.java:24` | `J >= 0 && J < 600` | playable gate | all new | never logged in | relax per class (combat) |
| 2 | `life/BotWorld.java:317,546,635` | calls `playable` | login | all new | never logged in | follows #1 |
| 3 | `life/BotLife.java:226` | `x[3]/100 % 10` | no-lifer class | Cy, Ar, Ev, B | merged into Explorer classes; 1000/2000/2001 = class 0; Cy never wins | family key (2.1) |
| 4 | `life/BotCreate.java:110-111` | `main.getJob().getId()/100` vs BRANCHES `l[0]/100` | alt other branch | Cy 11-15, Ar 21, Ev 22 | no match; alt list is Explorer only | family compare (1.6) |
| 5 | `life/BotCreate.java` BRANCHES, `plan(i)`, `newcomer`, `POPULAR` | `i % BRANCHES.length`, `r.nextInt(5)` | pick lines | all | Explorer only | add lines (1.3) |
| 6 | `life/BotSeed.java:110` | `switch (firstJob/100)` 1..5, default Lith | home town | Cy 11-15, Ar 21, Ev 22 | default Lith (104000000) | tables (1.5) |
| 7 | `life/BotSeed.java:64` | `GEAR.get(path[1]/10)` or `path[0]/100*10+1` | seed gear | Cy 111.., Ar 211, Ev 221 | null Gear | build agent |
| 8 | `life/BotSeed.java:172` | `job % 100 == 0 && job != 200 && branch(job,type)` | weapon check | Cy/Ar/Ev | branch null -> fine/skip | build agent |
| 9 | `life/BotSeed.java` ~100 | mapId >= 100,000,000 early return | keep players in place | tutorial maps 130030000, 914000000, 900010000, Ereve/Rien | not moved | exception list (1.4) |
| 10 | `life/BotBuild.java:663-668` `branch` | `job < 100 || job > 522` -> null; `LINES.get(job/10)` | per-line build | all new | no AP/SP, no mage detection, no ammo, no scrolls | LINES entries |
| 11 | `life/BotBuild.java:645` `GEAR`, `:624` `LINES` | keys 11..52 | 2nd-job gear/lines | all new | missing | build agent |
| 12 | `life/BotBuild.java:616` | perma only `job == 0` | perma-beginner | B (1000/2000/2001) | never perma | OK (perma only Explorer Beginner) |
| 13 | `life/BotBuild.java:682` | `job > 0 && job % 100 == 0 ? BotSolo.plan` | first-job line | B at 1000/2000/2001 (`%100==0`) | tries the plan; `BotSolo.plan` Explorer ids | resolve with quest agent |
| 14 | `life/BotBuild.java:688` | Fighters/Pages `job/10 == 11/12` | weapon pick | Cy 111x/112x (job/10 = 111, 121) | OK no clash (Cy 1110/10 = 111); but 1100/10 = 110, no | none |
| 15 | `life/BotBuild.java:812` | `job == 2001 || job/100 == 22` | skip overspent refunds | Ev (OK, already Evan-aware) | OK | none |
| 16 | `life/BotBuild.java:849-851` `bookSkills` | `job % 10 != 2 || job/100 == 22` | 4th-job books | Ev; Cy (no 4th job -> none OK); Ar 2112 OK | Evan books never | Evan table (3.C) |
| 17 | `shop/BotPotion.java:24` | `job/100 == 1` | warrior floor | Cy 11xx, Ar 21xx | 55% floor instead of 40% | `job%1000/100 == 1` |
| 18 | `shop/BotTrade.java:660` | `1 << (job/100 - 1)` | reqJob bit of asker | Cy, Ar, Ev | bit 1<<10, 1<<20; no offers matched | `job%1000/100 - 1` |
| 19 | `shop/BotTrade.java:669` `classWeapons` | `g.reqJob() == 1 << (job/100 - 1)` | class weapons | same | no class weapons | same fix |
| 20 | `shop/BotSupply.java:157-165` `ammoGroup` | `branch(...)` + LINES loop | ammo group | WA, NW | 0 | ammo mapping |
| 21 | `shop/BotValue.java:~539` `rollQuality` | `branch(job, type).main()==256` | caster stat | BW, Ev | wrong stat rating | Branch for new lines |
| 22 | `shop/BotValue.java:692-696` `ownJob` | reqJob bit -> `bit*100 ...` | holder job for value | Cy/Ar/Ev | evaluates as Explorer job | OK mostly |
| 23 | `shop/BotGear.java:131` | `job/100 % 10 == 2` mage | mage test | OK for 12xx/22xx | | none |
| 24 | `shop/BotGear.java:230,286,645` | `job/100 % 10`, `job % 100 != 0 ? GEAR.get(job/10)` | gear fits | OK for family; own GEAR null for new lines | weaponFits fallback to any warrior weapon (Aran) | GEAR entries |
| 25 | `shop/BotGear.java:~753,~778` | `branch(line, type)` | secondary, scrolls | BW, Ev (mage), all new | null / wrong PAD scroll | Branch |
| 26 | `shop/BotScrolled.java:124` | `branch(job, itemId/10000)` | scroll gain | all new | same | Branch |
| 27 | `shop/BotShopData.java:272` `hpShare` | `job % 1000 / 100` | HP/MP split | OK | | none |
| 28 | `shop/BotShopData.java:355` | `getJob() == Job.BEGINNER` | beginner MP | B | Noblesse/Legend/Evan(2001) MP logic differs; not beginner | include 1000/2000/2001 |
| 29 | `shop/BotOrders.java:50` | `job >= 100 ? job/100 % 10 : job` | branch 1..5 | OK; B (1000 -> 0, `job>=100` 1000/100%10 = 0) -> 0 branch value; 2001 -> 0 | no issue | maybe |
| 30 | `shop/BotStorage.java:63,92`, `shop/BotMarket.java:101`, `shop/BotStall.java:70,102`, `shop/BotCraft.java:99,170` | `getJob().getId()` into `BotValue.value` | valuation | all new | via #21/#22 | UNVERIFIED line detail |
| 31 | `life/BotErrand.java:120` | `getJob().getId() == 0` | beginner fare | B 1000/2000/2001 | pay full fare | include B |
| 32 | `party/BotKpq.java:67-72,154` | `JOBS.get(job%100==0 ? job : job - job%10)` | phrase | all new | null: never joins PQ lobby | family mapping |
| 33 | `party/BotKpq.java:161,184` | join/wanted via phrase | lobby | all new | refuses | #32 |
| 34 | `party/BotLpq.java:138-146` | `branch=job%1000/100`, `magic`, `darkSight` skill 4001003 | PQ roles | NW (14001003), BW/Ev Teleport | not Dark Sight, no Teleport | add ids |
| 35 | `move/BotSkillMove.java:22` | TELEPORT = {2101002, 2201002, 2301001} | Teleport skill | BW 12101003, Ev 22101001 | never teleports | add ids; HASTE {4101004, 4201003} also: NW Haste 14101003 |
| 36 | `party/BotAlly.java:57-70` | `switch (job/10)` 11..52 | party buffs | Cy 111x?: 1110/10 = 111 (no clash), Ar 211, Ev 221 | NONE | roles |
| 37 | `party/BotSummon.java:334-337` | `job%1000/100`, `job/1000 == 1` | damage formula | already Cy-aware | OK (Cy warrior/thief/pirate DEX); Ar/Ev none | combat agent |
| 38 | `client/JobAdvance.java` | options empty >= 600; blockers | advance | all new | no advance | quest agent |
| 39 | `life/BotSolo.java:~689-716` | `options(c).isEmpty()` | advance loop | all new | stuck | quest agent |
| 40 | `life/BotShopNames.java:243`; `brain/BotBrain.java:149,497,506,516,577`; `BotChatter.java:56`; `BotReact.java:296`; `party/BotParty.java:247` | `getJob().name()` | chat/prompt | all new | "DAWNWARRIOR3", "EVAN9" | display-name helper |
| 41 | `life/BotNames.java:12-16` | job word filter | names | Aran, Evan, Legend... not in list | cosmetic | add words |
| 42 | `Bot.java:298-317`, `BotRoster.java:171` | event logs raw job ids | | consumers assume Explorer? UNVERIFIED | | |
| 43 | `life/BotLife.java` ~207 benched | same as #3 | | | | |

Also checked clean (no job arithmetic): BotStats, BotTruth, BotHangout, BotTalk, BotSpam, BotMegaphone, BotLook, BotStyle, BotSalon (face/hair digit math only).

---------------------------------------------------------------------------

## 10. Open questions for the owner

Q1. **Class mix**: proposed Explorer 82 / Cygnus 9 / Aran 4.5 / Evan 4.5 percent of new residents and fills; alts: can an Explorer main spawn a Cy/Aran/Evan alt (and vice versa)? Which?
Q2. **Cygnus cap 120**: what should a Cy at 120 do - keep farming in 100-120 maps (crowding hot maps), do PQs/boss only, or leave rotation faster (shorter habit)? Should Cy ever get no-lifers (2% of Cy would sit at 120 all day)?
Q3. **Tutorial skip**: new-class bots are created already advanced and warped past tutorials (like the Maple Island skip), or play Ereve/Rien/Evan tutorial chains for real? The skip is far cheaper; real chains are quest-agent work (L) and CANNOTMIGRATE maps.
Q4. **Evan books**: should Evan bots buy all 17 + 3 cash books (88M+ total), staged by level, making Evan the heaviest book spender? OK to ignore cash books at launch?
Q5. **Dragon**: Evan bots without MOVE_DRAGON leave a static dragon visible to real players - accept at launch, or build a dragon follower (+4.5% broadcast load at 4.5% share)?
Q6. **Weapon lock**: Aran bots must hold a polearm and Evan a wand/staff (UNVERIFIED skill requirements); accept strict lock (buy/keep only those), or leave the Explorer fallback?
Q7. **Name words**: add class words (aran, evan, legend, dawn, blaze, wind) to the blocked list so bot names are class-free, or allow Evan/Aran names?
Q8. **LPQ/PQ duty coverage**: let BW/Evan (Teleport 12101003/22101001) and NW (Dark Sight 14001003) fill LPQ duties or keep those duties Explorer-only?
Q9. **Ereve/Rien as towns**: add them to hangout/town rotation (Cy/Aran hometowns), or keep every bot in Victoria?
Q10. **Online share**: ONLINE_MAX 5000 stays; do the 500/day and 20,000 cap stay unchanged with new classes added (so Explorer new-per-day falls ~18%) or increase LIVING_MAX?

---------------------------------------------------------------------------

## Summary table (size order)

| # | Item | Size | Depends on |
|---|---|---|---|
| 0 | `playable` gate + class list | S | combat readiness |
| 1.1-1.3 | public MakeCharInfo accessors, create by class, class pick | S-M | none |
| 1.4-1.5 | tutorial skip, seed tables, BotSeed place exceptions | M | quest agent (job set by code) |
| 1.8 | Cy cap 120 handling in seed/rotation | M | owner Q2 |
| 2.1 | no-lifer family key | S | none |
| 3.A | 4 one-line job-arithmetic fixes (Potion, Trade x2, Errand) | S | none |
| 3.B | Branch/GEAR/LINES + ammoGroup entries | M | build agent |
| 3.C | Evan books + Aran 4th-job books + cash books | M-L | build, quest |
| 4.x | travel/hangouts (Ereve/Rien), Evan farm check | S-M | quest agent |
| 5.1-5.2 | KPQ jobName family map, Teleport/Dark Sight ids | S | combat/build |
| 5.3 | BotAlly roles | M | combat agent |
| 6.x | names, display-name helper (8 sites) | S-M | none |
| 7 | family counters in logs | S | none |
| 8 | dragon follower (optional), perf monitor | S-M | owner Q5 |

Total world/economy: roughly 8-12 working days excluding dependencies; critical path is the build agent's Branch/GEAR tables (3.B) and the quest agent's advance chain; the world side can be fully built and tested behind the `playable` list with Explorer-only logins.
