# Bot build variants (classic GMS, v84 era and earlier)

Code: `BotBuild.Variant`, `BotBuild.VARIANTS` (one table per 2nd-job line), `BotBuild.variantOf` (pure, by character id), `BotBuild.variant` (read or store `build: <name>` in the bot's `bot_data.notes`, next to `plan:`).
A variant is fixed per bot: first use derives it from the id and stores it, so later share changes never move an existing bot. It only steers future AP and SP; nothing is re-statted or refunded.

## What a variant changes
- **AP**: the cap on the secondary stat (STR for archers, DEX for warriors/thieves/brawlers, LUK for mages). The main stat takes everything else.
- **SP**: optional rows spent first (dexless thieves: Nimble Body 20, its accuracy replaces DEX). Otherwise the line's existing AyumiLove SP builds apply.
- **Hitting mobs**: nothing special. `BotTravelMap.score` already gives 0 to a map whose mobs the bot cannot hit (accuracy vs avoid, `BotFight.hitChance`), and `BotSolo.suits` picks from maps with score above 0. Tested for the dexless sin on real Map/Mob.wz.
- **Gear**: unchanged code. `BotGear` only dresses what the bot meets the stat requirements of, so a dexless or lukless bot wears less and leans on scrolled or stat-bonus gear, as the real ones did.

## Shipped variants (share = of that line's bots; shares are our estimate, see Evidence)
| line | variant | AP rule | SP | gear and funding | share |
|---|---|---|---|---|---|
| Assassin | standard | LUK, DEX 1 in 5 up to 70 (AyumiLove / StrategyWiki thief build) | AyumiLove | normal | 50% |
| Assassin | lowdex | as standard, DEX stops at 50 (the warrior lowdex cap, between 70 and 25) | AyumiLove | DEX gear and DEX scrolls fill the gap to the next piece's requirement, LUK past it | 20% |
| Assassin | dexless | LUK only, DEX stays at the 25 of the job advance (cap 25) | Nimble Body 20 first | DEX gear is scrolled or skipped; accuracy comes from LUK, Nimble Body, level | 30% |
| Bandit / CB | standard | as Assassin, cap 70 | AyumiLove (BOT / Assaulter / Meso Explosion) | normal | 65% |
| Bandit / CB | dexless | cap 25 | Nimble Body 20 first | as above | 35% |
| Fighter, Page, Spearman | standard | 3 STR : 2 DEX to 100 | AyumiLove | normal | 60% |
| same | lowdex | DEX stops at 50 | same | gloves, shoes for DEX | 30% |
| same | dexless | DEX stops at 25, all else STR ("DEX from equips scrolled for DEX/accuracy") | same | funded: DEX gear, gloves | 10% |
| F/P, I/L, Cleric | standard | INT, LUK = level + 3 | AyumiLove | normal | 75% |
| same | lukless | INT, LUK stops at 10 (pure INT) | same | only gear without a LUK requirement: funded or later levels | 25% |
| Hunter, Crossbowman | standard | DEX, STR = level + 5 (Hunter) / level (XBow) | AyumiLove | normal, unfunded | 75% |
| same | pure | DEX, STR stops at 25 (bow minimum) | same | funded: STR from scrolled gear | 25% |
| Brawler | standard | STR, DEX = level + 5 | AyumiLove | normal | 80% |
| Brawler | pure | STR, DEX stops at 25 | same | funded | 20% |
| Gunslinger | standard | DEX, STR = level | AyumiLove | normal | 80% |
| Gunslinger | pure | DEX, STR stops at 25 | same | funded | 20% |

"Perfect" (4/4/4/4 reroll plus a pure build) is the same AP as the `pure`, `dexless` and `lukless` rows plus a good starting roll; no separate row.
Funded vs unfunded is the gear split inside the table: pure, dexless and lukless builds assume funds for scrolled gear, standard builds assume none.
Brawler vs Gunslinger is not a variant: the plan (`BotCreate.BRANCHES`) already splits pirates evenly by job line.

## Perma-beginners (shipped)

About 2.5% of beginners (job 0, level 10 or less) by a per-id hash, which is about 1% of the 3000 roster. Stored as `plan: 0` plus `build: permastr` (60%) or `build: permadex` (40%), set at creation for the new bots and at the first AP spend for existing low-level beginners. `plan: 0` never matches a `JobAdvance` option, so the existing advance flow is untouched and the bot never advances. Trains on Victoria Island maps through the normal map choice. AP: permadex puts all of it in DEX; permastr puts it in STR but keeps DEX at one fifth of STR, because a beginner hits with 0.8 DEX + 0.5 LUK and could not hit what he trains on otherwise. Source: oddjobs "STR Beginner" / "DEX Beginner".

## Documented, not implemented
- **Islanders** (stay on Maple Island): not built, owner decision. Perma-warrior, mage, archer, rogue, pirate: not built, they are normal bots that advance.
- **Joke builds**: STR / DEX mage (INT 20, rest STR or DEX; relies on Poison Mist ignoring caster accuracy), gish, magelet (LUK mage), STR bandit, HP warrior, low-DEX thief anti-build. Each under 1%; the bot could not train usefully.
- Warrior weapon choice, 2-handed vs 1-handed, is already in `BotBuild.handFits` (60/40).

## Headroom and roster
- The `tick over budget` log is not the tick cost: with `wait=false` it times only the grouping and submit of the jobs in `BotRoster.tickAll`, not the bots' work (17 to 43 ms, median about 31, at 1990 to 2300 bots; once a minute at most). It does show the timer thread is starved at 100% CPU.
- Real cost: `bot_event` kind 41 (PERF), one row per bot per 5 minutes, `a` = wall ms in `Bot.tick`. 06:17 to 06:56 on 11 Dec, about 2300 bots: 440 to 870 ms per bot per 5 minutes, rising to 1150 to 1240 ms at the end (06:52 to 06:56), worst single tick 40 to 520 ms (one 4302 ms). That is 1.5 to 4.1 ms of tick wall per bot per second, so 2300 bots take about 3.5 to 9.5 cores of the 14 pool threads.
- The tick is one job per map (`BotRoster.tickAll`: the bots of a map run in turn on one thread, a map still running skips its beat). The critical path is the biggest map, not total / 14: at 4.1 ms/s per bot a map holds about 240 bots before one beat of 16 ms is used up; hotspots (FM, towns) will exceed that first.
- Conclusion: the tick holds 2300 online at the measured per-bot cost and no more on this tick design; 3000 online needs the perf work (BOT-PERF.md) first. So: `BotCreate.RESIDENTS` = 3000 characters (700 new level-1 beginners of every branch and line, so the variants carry them), `ONLINE_MAX` stays 2300 and the rest rotate in via BotWorld; main raises `ONLINE_MAX` after perf lands.
- Bots 2301 to 3000 are created at the next server start by the existing `BotCreate.ensure` (bot2301 to bot3000, background thread, one BCrypt hash each).

## Evidence
No source gives population shares. The shares are our estimate from how often each build is discussed and recommended. They are `percent` in the table, tests check the code against them.
- Dexless sin: DEX stays at the advance minimum, all AP into LUK, DEX from gear; "hits harder, may miss in the late 20s"; recommended first-job SP "Haste and Critical Throw" for dexless. https://strategywiki.org/wiki/MapleStory/Thief/Builds , https://en.wikibooks.org/wiki/MapleStory/Thief_Guide/Builds (standard sin: STR and INT 4, rest LUK, DEX schedule 25 at level 10 to 130 at 90; thief gear needs DEX 2 x level to 40), https://meowdb.com/msclassic/guides/assassin-class-guide
- AyumiLove: thief, assassin, bandit, bowman, mage, pirate skill pages (the SP tables already in `BotBuild`); `ayumilove.net/maplestory-ultimate-stat-build/` for the pre-Tempest secondary-stat rules (secondary stat needed to equip gear; warrior STR/DEX, mage INT/LUK, archer DEX/STR, thief LUK/DEX).
- Dexless warrior ("all AP in STR, accuracy from scrolled gear"): https://lightsoulms.boards.net/thread/42/old-dexless-fighter-guide-nsms
- Mage LUK requirements of gear (Metal Wand 10, Ice Wand 15, level 30 gear 20; "lukless viable only to level 19"): https://meowdb.com/msclassic/es/guides/magician-leveling-guide-1-30 ; magelet and pure INT mages "rely on gear with no requirements": https://oddjobs.codeberg.page/guides/magelet/
- Odd jobs list (perma-X, islanders, STR/DEX mage, LUKless assassin and bandit, LUK bucc, DEX brawler, woodsman, pure builds): https://oddjobs-maple.github.io/odd-jobs.html
- Archer: DEX main, STR only for bow and armour, "STR = level + 5" Hunter, 25 STR for the first bow: https://www.digitaltq.com/maplestory-archer-hunter-ranger-bowmaster-pre-big-bang-skill-build-guide
- Pirate: STR main brawler with DEX capped for gear, gunslinger DEX main: https://digitaltq.com/maplestory-pirate-brawler-marauder-buccaneer-pre-big-bang-skill-build-guide , https://digitaltq.com/maplestory-pirate-gunslinger-outlaw-corsair-pre-big-bang-skill-build-guide
- Not reachable: Basil Market and SleepyWood archives (no pages found by search), so no forum counts. Accuracy numbers in the sources are Classic-era; the server uses the v84 client formula in `BotFight.baseAccuracy`.
