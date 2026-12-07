# Server systems research (for many-bot plan)

Read-only inventory. Repo `D:/games/MapleStory/Server/Cosmic`, branch `bot-companion`. Paths relative to `src/main/java` unless noted. DB queries were SELECT-only.

## Top risks (read first)

| # | Risk | Evidence |
|---|---|---|
| 1 | `CHANNEL_LOAD: 100`, world 0 has 1 channel: 100+ online bots makes `isWorldCapacityFull()` true and rejects every human login (error 10) | `World.java:669` (`channels * CHANNEL_LOAD` vs `players.getSize()`); checked in `CharlistRequestHandler:40`, `CharSelectedHandler:90`, `CharSelectedWithPicHandler:65`, `RegisterPicHandler:74`, ViewAllChar handlers. Bots are counted via `wserv.addPlayer` |
| 2 | `TimerManager` = 4 threads shared by everything; Bot tick is `synchronized static` at 16 ms for ONE bot | `server/TimerManager.java`, `server/bot/Bot.java` ~304-345. 1000 bots x 62.5 ticks/s = 62.5k ticks/s: infeasible. Needs coarse/LOD scheduler + own executor |
| 3 | `Bot` is static single-bot state (40 non-final statics in Bot, 11 in BotFarm, 10 in BotShop) | `server/bot/*`. Multi-bot = refactor to per-bot instances (ticket 107 parked) |
| 4 | Hourly `CharacterAutosaverTask` saves ALL chars serially on one timer thread | `World.java:238`; `saveCharToDB` (`Character.java:8521`) is `synchronized`, ~55-col UPDATE + items/skills/keymap/quests in one tx |
| 5 | Trade GM gate: human is gm 2, bot gm 0/1 -> blocked ("cannot trade with this GM") unless GM level >= `MINIMUM_GM_LEVEL_TO_TRADE` (4) | `server/Trade.java:452-459`. Bots at gm>=2 are hidden from rankings/@online but get GM perks (`isGM()` = gm>1) |
| 6 | Maps with only bots count as occupied: mobs respawn, item monitors, 200 ms stat task keep running | `MapleMap.respawn` (3731) returns early only when `characters.size()==0` |
| 7 | Bot spawn skips real-login side effects (see item 1) | `Bot.java` ~163-203 vs `PlayerLoggedinHandler` |
| 8 | NX cards drop from every mob; bots using `pickupItem` earn NX for free | `drop_data_global`, `Character.pickupItem` ~2043-2121 |

## 1. Accounts / characters / Bot.spawn

- DB now: 21 accounts, 47 chars (37 gm2, 10 gm6), 6485 inventoryitems, 3266 skills, 110 shops, 4367 shopitems, drop_data 22500. All accounts `characterslots=12`.
- `accounts` table: id, name varchar(13), password, pin, pic, tos, birthday, characterslots tinyint (default 3), loggedin, banned, nxCredit/maplePoint/nxPrepaid, hwid, ip, macs, etc. Only insert in code: `LoginPasswordHandler:82` (`INSERT INTO accounts (name,password,birthday,tempban)`), i.e. auto-register on login. A bot account can be created by plain SQL insert (rest default).
- Slots: `Client.gainCharacterSlot` caps at 15 (`canGainCharacterSlot`, ~1390-1410) but column is tinyint, direct DB set can exceed 15. `CharacterFactory.createNewCharacter` returns -3 if `getAvailableCharacterWorldSlots() <= 0`. `COLLECTIVE_CHARSLOT: false`.
- Create path: `CreateCharHandler` (job 0 Cygnus `NoblesseCreator`, 1 Adventurer `BeginnerCreator`, 2 Aran `LegendCreator`, 3 Evan `EvanCreator`) -> `client/creator/CharacterFactory.createNewCharacter(Client, name, face, hair, skin, gender, recipe)`. Name regex `[a-zA-Z0-9]{3,12}`, blocked substrings (e.g. "gm"), unique. `MakeCharInfoValidator` checks starting equips. Needs only a `Client` with accId + world, so `BotClient` works. Broadcasts "[New Char]" tip to GMs.
- Shortcut: `client/creator/veteran/{Warrior,Magician,Bowman,Thief,Pirate}Creator.createCharacter(c,name,face,hair,skin,gender,improveSp)` makes a level-30 first-job char (Perion, 100k meso, 100 white + 100 blue pots). Unreachable from `CreateCharHandler` but callable directly.
- `Bot.spawn` (`server/bot/Bot.java` ~163-203): requires `accounts.loggedin==0` (does NOT set it to 1); `new BotClient(world,channel)`, `setAccID`, `Server.loadAccountCharacters`, `Character.loadCharFromDB(id, bc, true)` (sets loggedIn), `cserv.addPlayer`, `wserv.addPlayer`, `changeMap`, `buffExpireTask/diseaseExpireTask/skillCooldownTask`, `BotBuild.spend`, `TimerManager.register(Bot::tick,16)`.
- Skipped vs real login: `wserv.loggedOn` (buddy notices), guild/alliance online notice, party LOG_ONOFF, family notice, `expirationTask`, `questExpirationTask`, pet hunger, Duey notice, rate reset (`setPlayerExpRateByLevel`), `receivePartyMemberHP`. `Client.java:695` `Bot.blocksLogin(accId)` blocks a human login on the bot's account.
- Despawn: `forceDisconnect()` -> `disconnectInternal`: removePlayer, saveCooldowns, `saveCharToDB(true)`, logOff, `updateLoginState(NOTLOGGEDIN)` (UPDATE accounts).
- Per real-login timers (each ~per bot): buff/disease/cooldown 1.5 s each, questExpiration 10 s, expiration 60 s (iterates inventories) = ~2.2 runs/s/bot. Optional autoloot 500 ms.
- Per occupied map: itemMonitor 5 min, expireItems 10 s, characterStatUpdate 200 ms (`MapleMap.startItemMonitor` ~962-1010).
- Global: `RespawnTask` 10 s (all channels -> `MapManager.updateMaps`), `TimeoutTask` 10 s (BotClient.getLastPacket returns `BotClock.now()`, so not kicked), `CharacterHpDecreaseTask` 2.5 s, `CharacterDiseaseTask` 777 ms, `RankingLoginTask` hourly (one UPDATE per char x 22 job ranks), `RankingCommandTask` 5 min, misc 1 min/10 s world tasks (`World.java` ~232-245, `Server.java:1001-1018`).
- `Server.loadAccountCharacters` loops all world characters on first account login: O(chars) per spawn.
- Anti-cheat: `USE_AUTOBAN false` (log only), 200 ms chat spam gate (`AutobanManager.spam(7)`), wrong-slot equip -> `AutobanFactory.PACKET_EDIT.alert` + GM tip. IP/HWID/multiclient checks all off or login-time (bypassed by BotClient).
- Broadcast cost: `USE_MAXRANGE true` -> map broadcasts reach all players on map; bot move packets every 510 ms (`BotBody.SEND_MS`).

## 2. Visibility

| Where | Behavior |
|---|---|
| `@ranks` / `RanksCommand` | top 50 from `Server.loadPlayerRankingFromDB` (830-870): `gm < 2 AND banned = 0`, by level/exp/lastExpGainTime, refreshed 5 min |
| Hourly ranking | `RankingLoginTask` writes rank/jobRank for `gm < 2` chars |
| `@online` | lists every non-GM char per channel/map (1000 bots = 1000 lines); `!online2` gm3 |
| Status/pop counts | `players.getSize()` |
| `/find` whisper | gated by gmLevel |
| Fame | `GiveFameHandler` (GM bypass :55) |

Hide-vs-trade tradeoff: gm 0/1 bots show in ranks/online but cannot trade with gm-2 humans; gm>=2 hides them.

## 3. Shops

- Tables `shops(shopid,npcid)`, `shopitems(shopid,itemid,price,pitch,position)`; `ShopFactory` caches; `!reloadshops` gm3. `Shop.buy(c,slot,itemId,qty)`: price*qty meso check, `checkSpace`, `addById`; rechargeables (stars/arrows/bullets) bought as full slotMax stack for unit price; no stock limits. `recharge` = `ceil(unitPrice*(slotMax-qty))`. `sell` uses `ii.getPrice`.
- `!scrollshop` (`client/command/commands/gm2/ScrollShopCommand.java`, gm>=2): opens shop 1052104 (Tulcus), 375 scrolls (204xx), optional filter by stat (luk,str,dex,int,watk,matk,hp,mp,acc,avoid,speed,jump,wdef,mdef,spikes) or weapon type (1h/2h sword/axe/blunt, dagger, wand, staff, spear, polearm, bow, crossbow, claw, knuckle, gun).

| success | count | price |
|---|---|---|
| 100% | 88 | 70k-500k |
| 70% | 90 | 1.2M |
| 60% | 52 | 500k-1M |
| 30% | 92 | 2M |
| 10% | 53 | 200k-2M |

- Custom shops: `!gmshop` shop 1337 (86 items at price 1: All Cure, White Scroll, 100% scrolls, mounts, dragon weapons...). `!masteryshop` shop 2080001 Sly (Leafre) 175 items, mastery books 250k-5M. Shop 1338 Mu Mu (food/potions, VIP rock 1.5M). Shop 9000069 Inkwell (Henesys + Free Market entrance, 78 items: Chaos 60% 1M, White Scroll 2.5M, Onyx Apple 10M, Power Elixir 10k, Elemental wands/staves 1-8M, capes/gloves). Shop 57 Rudi junk at 500. Shops 9999992-9999999 Polar bear Poch.
- Potion towns (shops sell Red 2000000 ~50 HP/47-50 meso, Orange 2000001 ~152-166, White 2000002 ~304-332, Blue 2000003 ~190-208, Mana Elixir 2000006 589-644): Lith Harbor Mina (104000002), Henesys Luna (100000102), Perion Arturo (102000002), Ellinia Len (101000002), Kerning Dr. Faymus (103000002), Florina Valen, Nautilus Gali, Ereve Kiriwing, Rien Puri Puri, Orbis Edel (200000002), El Nath Glibber, Ludi Misky (220000002), Omega Dr. Pepper, Aquarium Oannes, Korean Folk Bung's Mama, Leafre Sly, Mu Lung Dalsuk, Ariant SagaT, Ellin Mayoren, Showa Shinta/Doran, etc. Arrows 2060000/2061000 (~32 shops), stars 2070000 (~30), bullets 2330000 (~24), Return Scroll 2030000 (~30).
- Buff pots in many shops: Dex 2002000, Speed 2002001, Magic 2002002, Warrior 2002004, Sniper 2002005, Warrior Pill 2002006. Food flat: Apple 2010000 (+30), Watermelon 2001000 (+1000), Ice Cream Pop 2001001 (+2000 HP), Sundae 2001002 (+2000 MP), Melting Cheese 2020012 (+4000 HP), Reindeer Milk 2020013 (+5000), Sunrise/Sunset Dew 2020014/15, Barbarian/Sorcerer Elixir 2002025/24 (+1500). Percent pots: Power Elixir 2000005 (100%), Ginger Ale 2002023 (75%, 3800), Onyx Apple 2022179 (90%, Inkwell/gmshop), Mapleade 2022195. All Cure 2050004 at 1337/Inkwell.

## 4. Economy / commands / config

- NX: `drop_data_global` 26 rows (continent -1, every mob, roll `nextInt(999999) < chance*chRate`): NX_CARD_100 4031865 chance 2000 (0.2%, +1000 NX), NX_CARD_250 4031866 chance 500 (0.05%, +2500 NX). Consumed on pickup -> `getCashShop().gainCash(1,..)` (`Character.pickupItem` ~2043-2121). `ForceVacCommand` uses 100/250 (inconsistent). Other global drops: Chaos 60% (2000), White Scroll (1000), Gachapon Ticket 5220000 (5000), Clean Slate 20% (100), Onyx Apple (100), ~17 "Super ..." scrolls (70 each). No level gating.
- NX storage: `accounts.nxCredit`; `CashShop.save` UPDATEs accounts + items on each char save (`server/CashShop.java:483`). Purchases: `CashOperationHandler` action 0x03 (item/package): reads useNX, SN; `canBuy` = onSale && price <= cash; then `gainCash`, `addToInventory`. Requires `cs.isOpened()` (`open(true)` on cash-shop entry). Commodity.img: 9063 entries, 2070 on sale with price>0 (median 3200, max 43500). Cash shop rules: store permits need level 16, MapleLife items level 30.
- Rates (world 0): exp 1, meso 10, drop 1, boss drop 10, quest 1, fishing 10, travel 10; plus Eli curve `USE_ADD_RATES_BY_ELI` (`GameConstants.getExpRateForLevel`, x1.5 at <14 up to x15 at 150).
- Config customs: `AUTOLOOT_DELAY_MS 3000`, `ITEM_LIMIT_ON_MAP 200`, `ITEM_EXPIRE_TIME` 3 min, `USE_ULTRA_NIMBLE_FEET/RECOVERY/THREE_SNAILS`, `USE_EQUIPMNT_LVLUP 1` (disabled), `PARTY_BONUS_EXP_RATE 5`, `USE_AUTOASSIGN_STARTERS_AP true`, `USE_PARTY_FOR_STARTERS false`, `USE_AUTOSAVE true`, `USE_CPQ true`, `USE_DUEY true`, `USE_MTS false`, `USE_FISHING_SYSTEM false`, `USE_FULL_ARAN_SKILLSET false`, `MINIMUM_GM_LEVEL_TO_TRADE/STORAGE/DUEY/DROP = 4` (only Trade and Duey enforce; storage/drop do not), `USE_ENFORCE_MERCHANT_SAVE true`, `CHANNEL_LOAD 100`, `WORLDS 1`.
- Gachapon: `server/gachapon/*` per-town tables; `@gacha`.
- Commands: `@` for all, `!` for GMs; permission `gmLevel() < rank`. gm0: help, droplimit, time, uptime, gacha, dispose, changel, equiplv, showrates, rates, online, gm, reportbug, points, joinevent, ranks, str/dex/int/luk, toggleexp, mylawn, bosshp, mobhp, loot, mobskill. gm1: whatdropsfrom, whodrops, buffme, goto. gm2: autoloot, bot, scrollshop, masteryshop, gmshop, warp*, heal, item, drop, level, job, sp, ap, maxskill, setstat, buff, hide, jail, id, search... gm3: recharge, givenx/vp/ms, fame, spawn, kill, ban. gm4: rates, itemvac, proitem. gm5-6: setgmlevel, saveall, shutdown, addchannel/addworld.
- All 47 existing chars are gm 2 or 6, so every human has rank-2 commands.

## 5. Trading / shops / storage

- `server/Trade.java`: CREATE -> `startTrade`; INVITE (mode 2) -> `inviteTrade(c1,c2)` (InviteCoordinator TRADE; `tradeInvite` packet to a BotClient is dropped, so a bot needs a hook in `inviteTrade`); VISIT (4) accept; DECLINE (3); SET_ITEMS 0xF (ivType,pos,qty,targetSlot 1-9); SET_MESO 0x10; CONFIRM 0x11 -> `completeTrade` (two-party handshake); CHAT 6; EXIT 0xA.
- Fee `getFee(meso)`: 0.8% >=100k, 1.8% >=1M, 3% >=5M, 4% >=10M, 5% >=25M, 6% >=100M. Rules: cash/pet items untradeable, drop-restricted needs karma, unique/space checks.
- Player shops/merchants: `PlayerInteractionHandler` (Actions CREATE 0, INVITE 2, VISIT 4, CHAT 6, EXIT 0xA, OPEN_STORE 0xB, SET_ITEMS 0xF, SET_MESO 0x10, CONFIRM 0x11, ADD_ITEM 0x16, BUY 0x17, PUT_ITEM 0x21, MERCHANT_BUY 0x22). Create types 1 omok, 2 match cards, 4/5 shop. Shops only in FM rooms (`GameConstants.isFreeMarketRoom`: map 910000001-22) and need the permit item in CASH. `server/maps/PlayerShop.java` (`addItem`, `buy`, `visitShop`), `HiredMerchant` + `HiredMerchantTask` 10 min. Item rules: `perBundle*bundles <= 2000`, price > 0 else autoban alert.
- Duey enabled (gm gate). Storage `Storage.java`/`StorageProcessor` (tables `storages`). Drop-trade possible: no drop GM enforcement. `USE_ERASE_UNTRADEABLE_DROP true`.
- Bot hooks in handlers are owner-only (`Bot.isOwner`).

## 6. Party / buddy / guild / chat

- `PartyOperationHandler`: 1 create, 2 leave, 3 join, 4 invite (level >=10 unless `USE_PARTY_FOR_STARTERS`, max 6), 5 expel, 6 leader. Bot accept only via `Bot.acceptPartyInvite` if `Bot.isOwner(player)`.
- Chat: `GeneralChatHandler` (map; 200 ms spam gate), `MultiChatHandler` (0 buddy, 1 party, 2 guild, 3 alliance), `WhisperHandler` (hook `Bot.isOwner(user) && target==Bot.bot()` -> `BotBrain.onOwnerChat`). Bot replies broadcast directly, bypass `ChatLogger`. LLM brain = LM Studio qwen3-8b :1234.
- Buddy: `BuddylistModifyHandler` 1 add, 2 accept. Guild: `GuildOperationHandler`; create needs `CREATE_GUILD_MIN_PARTNERS 6` + 1.5M meso. `InviteCoordinator.InviteType`: FAMILY, FAMILY_SUMMON, MESSENGER, TRADE, PARTY, GUILD, ALLIANCE.

## 7. Job advancement

- `Character.changeJob(Job)` (`Character.java:1175`): no level/quest check, no DB save. SP +1 (+2 for Evan or jobId%10==2). AP: Cygnus +7 after first; others +5 only if `USE_STARTING_AP_4` or jobId%10>=1. +4 inventory slots/tab unless GM. Random HP/MP gain (warrior 1st 400-500 HP; mage 1st 200-300 MP; others 1st 200-300 HP/50-100 MP; later warrior 600-700 HP, mage 900-1000 MP, others 600-700 HP/300-400 MP). Also recalc stats, party/guild/family broadcast, masteries, Evan dragon.
- `!job <id>` (gm2, `JobCommand`) calls `changeJob`. No player-facing job command exists.
- Explorer: 1st at lv10 (NPCs 1022000 warrior, 1012100 archer, 1032001 mage, 1052001 thief, 1090000 pirate; `canGetFirstJob` always true because autoassign AP). 2nd at lv30: letter 4031008, instructor test (1072000-1072007) 30 Dark Marbles, quests 100003-100005, item 4031012. 3rd lv70 (`3rdJob_*.js`, items 4031057/58/59, NPCs 2020008-2020013). 4th lv120 Leafre NPCs 2081100-2081500, quest 6904, `changeJobById(+1)` + `teachSkill`, mastery books (Sly 5M).
- Cygnus: quests 20100-20105/20200-20205/20300-20315/20400-20408; level checks in scripts (e.g. 20201 SP check, 20311 level 70). Aran: quests 21101 (2100), 21201 (2110), 21302 (2111), 21401 (2112). Evan: quests 22100-22109 -> 2200 at lv10, then 2210@20, 2211@30, 2212@40, 2213@50, 2214@60, 2215@80, 2216@100, 2217@120, 2218@160. Other: 23011 (Battle Mage 3200), 2570 (Corsair).
- `Job.maxId = 22`. `Character.levelUp` max level via `getMaxClassLevel`; non-GM at max triggers PlayerNPC autodeploy if `PLAYERNPC_AUTODEPLOY` (GM bots skip it).

## 8. Equipment / scrolls

- Equips come from `drop_data` (22500 rows) + global drops, rolled via `ii.randomizeStats` (`USE_MULTIPLE_SAME_EQUIP_DROP true`).
- `ScrollHandler` -> `ii.scrollEquipWithId(equip, scrollId, whiteScroll, 0, chr.isGM())` (`ItemInformationProvider.java:1133`); null = curse (equip destroyed). Success/cursed from Item.wz; tablet rates `getTabletRates`; chaos `randstat` range 5; vega upgrades. `USE_PERFECT_SCROLLING false`. Slot consumed on fail unless white scroll / clean slate.
- `ItemInformationProvider.canWearEquipment` (:1910): slot validity (wrong slot -> autoban alert + GM tip), reqLevel, reqSTR/DEX/INT/LUK, reqPOP (fame). Job check is commented out (~1877-1880): bots must check `reqJob` themselves (`getEquipStats(id).get("reqJob")`). Only caller: `InventoryManipulator:531`.
- Helpers: `getEquipLevelReq`, `getEquipStats`, `getPrice` (:512), `getUnitPrice` (:504), `getSlotMax`, `isDropRestricted`. Equip leveling disabled.

## 9. Travel

- `@goto` (`gm1/GotoCommand`): `GameConstants.GOTO_TOWNS` ~35 towns (southperry, amherst, henesys, ellinia, perion, kerning, lith, sleepywood, florina, nautilus, ereve, rien, orbis, happy, elnath, ludi, aqua, leafre, mulung, herb, omega, kft, ellin, nlc, showa, shrine, ariant, magatia, singapore, quay, kampung, amoria, temple, square, neo, mushking); GMs also `GOTO_AREAS` (fm = 910000000, boss maps, dojo...). Blocked in events/mini-dungeons/`CANNOTMIGRATE` maps, when dead. Uses `saveLocationOnWarp` + `changeMap`.
- `!warp`, `!warpto`, `!summon` gm2/3. NPC taxis (e.g. 1012000 Henesys cab, price list per town, beginner 90% off). Ships/trains/genie via events `Boats/Trains/Genie/Cabin/Subway/AirPlane/KerningTrain.js`. FM entry portals `market01..20` (`saveLocation("FREE_MARKET")`, `warp(910000000)`).
- Bot warp API: `chr.changeMap(map, portal)` directly.

## 10. Scheduling / per-bot cost

- `server/TimerManager.java`: `ScheduledThreadPoolExecutor`, 4 threads, `register(r,period[,delay])` fixed rate, `schedule`, `scheduleAtTimestamp`; tasks wrapped in `LoggingSaveRunnable` (catches Throwable); remove-on-cancel; core threads time out 5 min. `ThreadManager` pool core 20/max 1000/queue 50. `net/server/services/BaseScheduler` = lazy coalescing scheduler (monitor task, cancels when idle) used by `CharacterSaveService`, `EventService`, `MobStatusService`, etc.
- Coarse existing loops (reuse model): RespawnTask 10 s, TimeoutTask 10 s, InvitationTask 30 s, RankingCommandTask 5 min, hourly autosaver/ranking.
- Per-bot cost today: 16 ms tick (`BotMobs.tick`, `BotPhysics.forMap`, think, drive, hazards, regen) + map broadcast 510 ms + ~2.2 timer runs/s from login tasks + periodic saves. At 1000 bots that is ~62.5k ticks/s + ~2.2k timer runs/s on 4 threads. Plan: dedicated executor, per-bot instances, coarse decision loop (about 1 s) with simulated outcomes when no human is on the map (LOD), batched/staggered saves, own capacity (`CHANNEL_LOAD`/channels).
- Docs: `docs/work-plan/BOT-COMPANION.md` (architecture, tickets 101-111, owner char "Basher" id 53, account `eliusupov5` id 18).
