# Bot features and rules (source of truth)

One line per decided rule, with the number and the file that owns it. Paths are under `src/main/java/server/bot/` unless noted. Details live in the plan docs next to this file; if a plan contradicts this page, the code wins and this page follows the code.

## Population
- Up to 2500 online at all times (flat, no daily wave), on 3 channels (owner, 2026-12-27): `ONLINE_MAX`, `life/BotCreate.java`. Each job keeps the share online that it has among all bots who could log in: `BotWorld.seats`. Under 2150 living bots the world makes 20 newcomers a minute outside the daily quota (`BotWorld.FILL_TO`); past that the rest arrive with the daily stream. Fill 500 logins/min max, 40 logouts/min: `life/BotWorld.java`.
- To scale: change those two numbers and `channels` in `config.yaml` (now 3 for Scania), then wipe.
- Every account (player or bot) has 12 character slots and a 96-slot storage: changeSet in `src/main/resources/db/changelog-tables.xml`.
- Play budget per day by habit: casual 60-120 min, regular 180-240, hardcore 300-360, fresh pick each day in 15 min steps; offline 36 h = logged in first: `life/BotLife.java`.
- Map crowding: 10 mobs per bot, cap 3-12 bots per training map, spread over channels: `life/BotZones.java`.
- Off-hours: no code slows farming when no real player is online. The only quiet mode is bot-to-bot deals running without delay or walking when no real player is on the map (`shop/BotDeal.java`).

## Fresh start
- Wipe = a Liquibase changeSet with a NEW id each time that runs `src/main/resources/db/wipe-bots.sql` (last: `bot-wipe-gender-skin-mix`), or `wipe-bots.cmd` at the repo root (server stopped, asks YES, gzips a backup first). Real players keep their data; accounts named `bot...` are the bots.
- Names are class-free, player-style (owner): one word first (anime, pop culture, plain words like Happy or Doritos), two words when taken; never numbers for letters or xX..Xx. At boot every bot with such a name is renamed through `Character.doNameChange` (a made-up name only when no player knows him): `life/BotNames.java`, `BotCreate.ensure`.

## Looks
- 30% female: `FEMALE_PCT`, `life/BotCreate.java`.
- Skin: 56% light, 24% pale, 10% tan, 10% dark: `BotCreate.skin`.
- Cash taste (`life/BotStyle.java`): zeal 0 = 40% no look, 1 = 50% themed outfit and colours, 2 = 10% all-out (every slot, haircut, face). 8 themes: CUTE, DARK, SCHOOL, STREET, ROYAL, SPORTY, WINTER, ORIENTAL.
- Skin restyle at the salon: only the all-out (zeal 2, ~10%) bots change skin, so the creation mix holds (`life/BotSalon.java` `wants`).

## Cash fashion
- Bots buy only with NX they earned from NX cards; seeded bots start plain: `life/BotLook.java`, `life/BotPet.java`.
- Spend order by personality (`BotStyle.spender`): greedy traders permit first, fashion bots look first, the rest a pet first. A trader (merchant, greedy, or goods worth a shop) of level 16+ without a permit wants it before everything else: he saves for it, skipping Gachapon and salon spending, and buys it at his next cash shop visit (`BotLook.wantsPermit`).
- Salons (Henesys, Kerning, Orbis, Ludibrium): coupon from the Cash Shop, then the NPC script (hair colour, lens, skin; zeal 2 also a haircut and a face), one change per visit, town maps only: `life/BotSalon.java`.
- Pets: pet + Meso Magnet + Item Pouch + a pet equip, summoned, fed, loots via PetLootHandler; Wing Boots with them. Pets walk at the owner's speed.
- Cash rings go in the ring slots worn rings use; bots wear the cash equips they buy.
- How a bot with a look builds it (`BotStyle.kind`): 40% his theme's pieces, 35% one named shop set (Guan Yu, Mesoranger, SF Ninja, Nurse, Snowboard...; one colour of it when it comes in several), 25% one colour family; missing slots filled from black, white, grey. A quarter of theme and colour looks wear the Transparent Hat to show their hair: `life/BotWardrobe.java`, `BotLook.piece`.
- Sets and colours are read from the on-sale items' String.wz names at load (set = one name on a hat, a top or overall and a third slot), so new Commodity items join on their own. Fix or extend in `src/main/resources/bot/cash-looks.tsv` (set, noset, colour, skip, theme lines; format in its header).

## Rates
- Mob exp share 1.25 (every kill at x1.5 the base rate, as it was before Dec 10; never under 1x; quests and PQ rewards untouched): `MOB_EXP_SHARE`, `server/life/Monster.java`.
- Quest exp: 1x under level 40, 2x from 40, 3x from 70: `GameConstants.getQuestExpRateForLevel`.
- Drops (`MapleMap.dropMultiplier`, normal / boss): equips 1.5 / 0.15, scrolls 4 / 0.4 (Chaos 60% unchanged), stars and bullets 3 / 0.3, mastery books 2 / 0.5, cards 5 / 1, ETC 1.5 (0.015 with !toggleetc off, never in an event), mesos 1 / 1, arrows 0. World rates (`config.yaml`): mesos 2, drops 1, boss drops 10.
- Player-cast buffs last 5 times their WZ time, Nimble Feet 10 minutes; cooldowns, mounts, chairs, summons, doors, mists and monster debuffs keep theirs: `StatEffect.isTimedPlayerBuff`.

## Free Market
- Stalls fill channel 1 first, then 2.. when full; room 1 first (rooms 910000001-022); spots outward from the door `out00`, 8 px grid, tight; a shop opens only standing on the spot's foothold, never on a rope or in the air; claim on arrival, online claims only: `life/BotStall.java`.
- Stall titles: ~410 FM-style names (30 chars max): `life/BotShopNames.java`.
- Stall owners shout every 60-240 s: `BotStall`.
- ETC (owner): bots sell and buy only Magic Rock and Summoning Rock, the two a skill uses up; no stall, advert or trade offer for the rest, which goes to the NPC on a shop visit: `BotValue.junkEtc`.
- FM standers (40%) spam map chat in bursts, one of five styles per visit (REPEAT, ALTERNATE, CAPS, PRICE_CHECK, BURST), 600 ms map gap, 70 chars max: `life/BotSpam.java`.
- Free Market rooms hold only shops and buyers (owner): a bot with no stall and no shopping trip stands at the channel 1 entrance; a full entrance sends him to a town, never into a room or another channel's Free Market (`BotWorldTown.fmTarget`).
- No-lifers (owner): at each start the top 2% of each class (warrior .. pirate, at least one each) of bot accounts by their best character (`BotLife.pickNolifers`) play that character nonstop: logged in first, 10-16 h budget and session (never rotated out), breaks 5x rarer, no alts; an AFK or idle town pick becomes training 85% of the time (he still idles now and then), town whenever his plan wants an item; shops, stalls, trades, scrolls and gear as anyone.
- Chat balloon slots: a talker takes about his text's width (6 px a char, 200 px max) and talkers stand apart, FM spammers and KPQ lobby alike: `BotSpam.slot`.
- Real players' shops and hired merchants draw 2.5x the bot visits: `REAL_WEIGHT`, `life/BotBrowse.java`.
- A real player's shop also draws the bots that want what it sells (or would make an offer on it). One shared list of real shops, rescanned every 10 s; each bot's check samples 3 of them. Owner decision: bots keep browsing bot shops at random, also in downtime (shows traffic); smart routing is for real players' shops only: `BotBrowse.wantedRoom`.

## KPQ

- Stages 2-4 (owner): the first try is areas 1-3; later tries take the combo the bots walk least to. With too few bots for a combo (two players, two bots) the bots take their areas at once and wait for the players; they keep them when a player steps off, and when no combo fits who stands where. Never back to the start mid-stage. Each combo once until the clear.
- Stage 1 (owner): a coupon from a non-leader player's own kill is his until he has his pass; the leader's kills and coupons a player drops are the party's.
- Bot-only runs (owner): about every 2 h (12 a day in the world, one at a time) 4 bots of the Kerning lobby, level 21-35, form a party; one leads like a player: Lakelis, hunts with the others on stages 1 and 5 until the party holds the passes, picks up the passes and hands them to Cloto, checks each puzzle combo with Cloto once the three stand in it 2 s, walks the portals, hunts the bonus 2 min, out through Nella; the party breaks up in Kerning. Runs past 50 min are broken up. Data: ~50 new bots a day, so 12 runs keep capes and cape scrolls rare: `party/BotKpqLead.java`.
- Kerning PQ has 6 lobbies a channel (was 1); bots hold at most one, so 5 stay open for players: `scripts/event/KerningPQ.js`.
- Cloto's prize (owner's pool, for everyone): 1 roll, 2 rolls 30% of the time; per roll Ragged Black Cape 3% (never twice), Old Raggedy Cape 20%, the 4 Ragged colour capes 10% each, cape STR/INT/DEX/LUK 100% 6% each, 60% 3.25% each: `server/partyquest/KerningPqReward.java`.
## LPQ

- Ludi PQ is level 35 and up, no cap (was 35-50); 6 lobbies a channel (was 1): `scripts/event/LudiPQ.js`.
- Arturo's prize (owner's pool, for everyone): 1 roll, 2 rolls 30% of the time; per roll a 60% ATT scroll 45% or a 10% one 9% (any of the 16 weapon types, same chance each), a 60% armor scroll 45% (any of the 18, same chance each, never by his class; STR: topwear, overall, shield; DEX: helmet, earring, overall, bottomwear, gloves; INT: helmet, eye, earring, overall, gloves MATT, shield MATT; LUK: earring, topwear, overall, shield; all Tulcus-shop scrolls, no capes/rings/belts), Altair Earrings 1% (never twice). Every 10th clear adds Broken Glasses; the count is the progress of quest id 30113 (not in Quest.wz) and Arturo shows x/10. The bonus stage is unchanged: `server/partyquest/LudiPqReward.java`.
- Bots (`server/bot/party/BotLpq*.java`): the town lobby keeps varied jobs (one branch at most a quarter of it). A bot-made party of 6 covers the duties, picked from who is there, never a fixed list: Teleport (mage), Dark Sight (thief), a shooter whose range reaches the stage 7/9 ledges (archer or thief); the leader is one whose duty another member also covers. A player party is never refused for a missing job.
- Traditions: a bot leader works like a member (owner: he never stands and watches: mobs, boxes, rooms, snipes) until the party holds the stage's passes, a real player's counted, then waits at the balloon and members bring them; members split over the rooms (each says its number), a mage takes the Shadow Eye rooms, weapons the Dark Eye ones; stage 5's golem room is the thief's (Dark Sight past the golems, boxes broken in the open); "lf lpq", "need mage", "gg".
- Coins: no bot knows an answer. Stage 6's boxes are learned from every box use, a bot's (ChangeMap) or a player's (the client's USE_INNER_PORTAL, read by `InnerPortalHandler`): up a row is the answer, back to the start is wrong. A coin by a box not seen wrong is the answer; a bot coins only a box seen to send someone up, never a second one in a row. A room's door gets its coin when a bot goes in (claimed), not when he comes out. Coins are 10 mesos (the least a player can drop), never picked up.
- Ledges: the jumps players use (a running jump off a floor's end, a drop steered back under it, a jump off a rope at a height, Teleport up) are found by running the bot's own physics once per map and stats (`BotLpqReach`, cached), and the same controller drives him.
- Stage 7/9 snipes: archers shoot standing (never in the air), assassins also at any height of their jump's rise; a Ratz no spot reaches gets another look once it walks. A linked mob (Mob.wz `info/link`) takes the link's animations it lacks (`LifeFactory`), as the client draws it with the link's frames: it walks, flies and has a death delay (was: immobile, 0 ms death).
- Stage 6: a bot presses up at a box from the row's floor under it (no jump onto it); his row is read from the floor under him, box tops included. A bot leader fights Alishar too; his death ends the run (LudiPQ.js), so under half his potion line he steps back to the balloon until he is healed.
- A leader's moves, map changes and hits reach only his followers (`BotRoster.followers`: the bots of the party he leads, and those that took him as leader, indexed by `Bot.lead`), not a scan of every bot; PQ hunts look at the bots of their map only (`BotRoster.on`).
- Party words: "dont follow me" / "stop follow me" / "leave me alone" end following (he goes back to his own job, the quest), never read as follow or stay (`BotParty` UNFOLLOW). "come here" from another map of the same run takes the party's way in (as a stage change), not a walking route. "give passes" (coupons, keys) in any party quest: each bot holding the run's items (`EventInstanceManager.getExclusiveItems`) brings them all to who asked (`BotKpq.handOver`); a Ludi member also brings his passes when they complete the count, even if he cannot walk right up to the leader. The chat brain is told it is in a party quest and how many of its items it holds. In a party quest a "wait" ends when the leader moves to the next stage: the bot goes with the party (`Bot` stay).
- Ludi PQ stage 4: a bot takes a free room of his damage type first, else any free room, else helps in a taken room not done yet; he never trails the leader while a room is open (`party/BotLpq.rooms`).
- Play as a member (owner): "join pq" (any "join", "let me in", "take me", "count me in", "can i come"; not "join my ...") in Kerning City, Eos Tower 100th floor or Henesys Park: a lobby bot of his channel leads a quick party of lobby bots (KPQ 3, LPQ 5, HPQ 3), invites him, keeps leading when he joins, asks "ready?" in party chat (again every 45 s, up to 5 min) and on his yes ("ready", "go", "ok"...) takes the party to the entry NPC; his "wait"/"no" gets "k, say ready when u are" (no stay order). Invite unanswered 90 s, he leaves or takes another party: the run ends. One player run per PQ at a time beside the bot run. Also his Maple slang when he is in no party: "J > pq", "want/need/lf pq", "looking for party", "pq?" (the dispatch tries BotPqJoin before BotRecruit; `BotPqJoin.WANT`); the run's bots take no party orders (errand, stay...) until he is in. Recruiting or trade lines ("R > pq", "lfm", "need 2 more", "inv me", "who wants pq", "S>"/"B>") and any other party call there still make him the leader (`party/BotPqJoin.java`, the `joined` run in `BotKpqLead`/`BotLpqLead`/`BotHpqLead`).
- A bot that walked into his town activity (lobby) is no longer "travelling": `BotWorld.tick` ends the trip on arrival, since BotTrip, which clears it, never runs while a town activity owns him. Before, every lobby bot failed the PQ join runs' `fit` (`!travel.active()`) and a player's "j>pq" got "not enough ppl for kpq rn" (`BotLobbyJoinSimTest`).
- Every party quest (Kerning passes, Ludi passes and key, Henesys cakes): a bot keeps what he collects until the party holds the stage's full count (leader + dropped + everyone of the run on the map, players too), then they all bring it to the leader together, not one at a time (`party/BotKpq.gathered`); "give passes" still brings them at once.
- In a party quest the chat brain's "Doing" is the bot's live quest task, not a farming line (`brain/BotBrain.prompt`).
- "go do the pq" (a go with no map named) inside a run sends him back to his part of the stage, not "which map?" (`party/BotParty.go`). In party chat the party answers an order once: the same line from a second bot within 5 s is not said (`BotParty.say`).
- A boss a real player's client controls stays his: a bot's damage lead does not hand it to the server driver (`life/Monster.aggroSwitchController`). Each hand-over and back snapped the boss across the floor (Alishar slid around); the player's client runs it as in the real game, and bot hits do not knock it back there.
- A shop visit a player asked for owns the bot also on the tick his trip there ends: the town idling never sends him elsewhere then (`life/BotWorldTown.idleTown`).
- A player's chat lines to a bot are gathered 3-10 s after the last one and read by the model as one message (`brain/BotBrain.answer`); the party rules still act at once.
- In the PQ a following bot never warps after the leader into a Ludi side room (trap room, stage 4/5 rooms): he was warped back into the trap room 14 ms after climbing out while the player was still in it.
- On the leader's map a following bot walks to him on his own feet (routes, jumps, ropes); the leader's movement packets are copied only on a map his body cannot walk (`BotFollow.replay`): a copied move put him where the leader was, floating across the map. Map changes still follow.
- A following bot never warps into an event map of a run he is not in (`BotFollow`): a leader's old warp replayed after the bot left the PQ took him back to Arturo for a second prize.
- Sims: `BotLpqSimTest` runs every stage on the real maps and scripts, about 40 s in all.
## Population stream

- 500 new a day (BotCreate.DAILY_MAX) made steadily through the day, 3 in 4 new accounts: enough that the HPQ, KPQ and LPQ lobbies always hold a full party (math in BotCreate). At most 20,000 living (LIVING_MAX = DAILY_MAX x 40-day life), else the cap throttles the stream.
- An account quits for good after an exponential life of mean 40 days from its first character (BotLife.gone); no-lifers never quit. Any account (no-lifers too) sometimes takes 1-5 days off (BotLife.away, 3% a day to start). A real player's favourite or a summoned bot still logs in.
- No-lifers open alts like hardcore accounts.

## Air attacks and pets

- Owner: an assassin's jump throw comes early in the jump, a quarter second in, or at its top (one of three per jump); a shot at a mob on a ledge above waits for the top. His movement is sent before the throw, so viewers see it from the air.
- Owner: a bot's pet takes a pile at the pace of a real pet: after each pick-up it waits a gap drawn from the recorded ones (client-truth.log PET_LOOT, median ~66 ms, up to ~1.1 s), not 30 ms. Player pets are untouched.

## Loot

- Owner: fight a while, loot it all, fight again; strive to leave nothing on the ground. Once drops have lain 5.3 s (`BotLoot.round`) he finishes his mob and takes every drop before the next one. Party quests keep their own loot rules.
- A bot leaving a map takes the drops on his way before any new mob (`BotEngage.lootOnTrip`).
- Prized drops (equips, scrolls, stars, NX cards) beat the fight at once; an NX card needs no bag room.
- `BotLootShareSimTest`: 91-100% of his drops taken within 15 s (was 75-100%; shooters and mages were the ones leaving loot).
- Mob density: `MOB_DENSITY` in config.yaml (0.75; 1.0 = normal), for every hunting map (`MapleMap.mobCap`); timed bosses and party quest respawns ignore it. Respawn stays 10 s.

## Weapon choice

- Owner: a bot wears the weapon that does the most damage a second among the types his branch's skills use (BotBuild.GEAR: Spearman spear/polearm incl. Frozen Tuna and snowboards, Fighter sword/axe, Page sword/blunt, mages wand/staff, ...); no lock to the type he wields.
- The score counts his own mastery skill for each type (step and accuracy), the weapon's speed and his booster for that type, never under the client's speed floor of 2 (BotTiming.speed).
- Speed counts only for his branch's weapons (a bare-handed bot's fallback weapon is not preferred for being fast).
- Rings are scored in the ring slot they go to.

## Minigames

- Owner: a town idler rolls every 1-3 min to open an Omok, Match Cards, fame or defame room at 35%, up to 4 rooms a map, only while a real player is on the map.

## Rare items

- Owner: an item with no NPC shop, no craft and no mob drop (63 of the gachapon pool, PQ prizes) is never sold to an NPC: fate KEEP (unless he wears it), never the bag-room sale, and a stale stall listing waits at its floor instead of giving up (BotValue.rare). Any item a mob drops is not rare, even when its droppers give no meso to price it by (Mouse, 4000047, from Terrified Wild Boars): junk goes to the NPC, never an advert.
- Ads read the spelled-out weapon slots: "Two-handed BW", "one handed sword", "2h bw", "1h axe" (trade-slang.tsv); before, "Two-handed BW for accuracy 10%" read as any of 11 accuracy 10% scrolls and a buyer bid once per scroll. A scroll name that already says its rate is not given it twice ("accuracy 10%", not "accuracy 10% 10%"). A buyer's cap at all he can spend is rounded down as a player writes it (41k, not 41787): `BotDealFsm.cash`.

## HPQ
- Bot runs (owner): like KPQ, about every 2 h, one at a time, 4 bots of the Henesys Park lobby (level 10-20; anyone 10+ may enter, 15% of their activities, 12 at once, "lf hpq" calls by Tory); a bot leads: Tory, the seeds, Growlie's ten cakes, Tory's prize, back to the park. Bot runs skip Tommy's bonus: `party/BotHpqLead.java`.
- In the quest (real or bot leader): bots beat the bushes for the seed colours still needed (a swing that hits nothing, then the reactor hit), drop each seed on its flower, then fight the mobs and bring the cakes to the leader's feet; on the clear map they wait up to 2 min for a real leader (Tommy's bonus) before Tory: `party/BotHpq.java`. 3 lobbies a channel (was 1): `scripts/event/HenesysPQ.js`.
- Tory's prize (owner's pool, for everyone, like KPQ's capes): a Rice Cake every clear (10 = the hat, was 20; 1 hat, was 20) and one roll: Work Gloves 20%, Grey Work Gloves 10%, Red/Blue/Yellow/Purple Work Gloves (a stat) 5% each, White Bandana 20%, Pink/Grey/Red Bandana 5% each, Brown Bandana (ACC +5) 3%, Blue/Yellow/Black/Purple Bandana (a stat) 3% each; no Brown Gloves (7 slots), no Green Bandana (10 slots), no scrolls: `server/partyquest/HenesysPqReward.java`.
- Lobby spam: bursts of 3-6 lines, 3-6 s apart, then a 20-60 s pause: `party/BotKpqLobbySpam.java`.
- Ready for the PQ (owner): a bot stocks up as he takes a lobby spot (`BotWorld.decide`); a player's invite and walking into a lobby town no longer send him shopping, so nobody leaves a lobby party or a run for potions.
- No shop runs from a PQ (owner): in an event instance, or in a PQ lobby town in a player's party, `BotShop.tick` never travels; low on potions with mesos he buys from the potion shop command's shop where he stands (`inPlace`, sells nothing). KPQ barrels: a jump onto a narrow platform brakes against its momentum on landing (`BotRoute.steer`, NARROW_PX) and the puzzle's walk onto the spot steers per physics step (`BotKpqPuzzle.step`), so a late tick does not carry him off.
- Surviving a boss (Alishar deaths ended whole runs): a bot drinks MP up to the line his buffs wait for (`BotBuff.MP_FLOOR_PCT`, `BotHeal.drink`), so Hyper Body, Bless and Magic Guard come back mid-fight; Magic Guard recasts whenever he can pay for it. Low on both HP and MP he drinks the one further under its line, HP when under half of his; under half his HP line he drinks three times as fast. A bot pulled back and forth between a drop and the brace against a mob beside it takes the drop after 3 s (`BotEngage`, BRACE_LOOT_MS). A death leaves a `death` note (mob, MP, last hits) that PQ sim failures print.
- Gear decisions (owner: one rule, only damage counts): every option (use a scroll now, keep an owned scroll for the next piece, buy a piece, a craft project, save) scores damage gained x how long he enjoys it / what it costs him. How long is read off the damage, never set per slot: a piece lasts until the first piece he can reach (shop stock or a drop, by level, job and requirements) beats its number (`BotGear.Horizon`, `Span`), so an attack glove or a high-roll drop lasts long and earns the good scrolls. An owned scroll costs its market value. The pick is a weighted roll (`BotGear.roll`, weight = score squared, saving = 1), so bots in the same spot differ; a perfect player takes the best. Per-bot `sight` dial (how far ahead he looks, x1/4 to x4), shortened when he is rich or struggles to kill. Failed slots on a piece make the next scroll's risk count more. Spread test: `BotGearTest.botsInTheSameSpotChooseDifferentlyAndWealthAndSightShiftIt`.
- Aran chain: a Triple Swing is valued with the strongest finisher it opens (`BotAran.finisherDamage`, added to its damage % in `BotMelee.swing`), so Arans chain Triple Swing into Final Charge / Toss / Blow instead of only spamming Double Swing or Rolling Spin.
- Fights look like a player's (owner: backs to the mobs, a dragon that lags, mobs in a heap): a swing waits until other players see him turned (all jobs); Arans step and dash with their swings and fight on the ground; Mir follows on every tick; a breath hits who is in front at the release; mobs chase, pass through him and get pushed by the client's rules. Evan's Blaze no longer stuns (Skill.wz has no stun; it held whole packs for good, for players too). `BotLooksSimTest` watches as another client; rules in `bot-client-formulas.md` G, H, K, M.
- Nimble Feet (owner): cast whenever it is off and payable (10 MP), past the 30% MP line that holds other buffs; Haste or more speed up skips it (`BotBuff.covered`).
- Party buffs (owner: an assassin cast Haste nonstop): a bot recasts one when a stat it gives is missing on a member or runs out within 20 s (40 s for Spearmen; at most a quarter of the buff's time). A member is covered by any buff giving at least as much of each stat, whoever cast it, and its own end time counts, not that of a stronger buff on top such as Nimble Feet (`BotAlly.lacks`, `Character.getBuffTimeLeft`).
- Towns and the Free Market (owner): no speed buff (Nimble Feet, Haste) and no Teleport or Flash Jump on a map with the WZ `town` flag, so a player can walk up to a bot; in fields they use them as usual (`BotBuff.nextBuff`, `BotSkillMove.send`).
- Party quest scrolls (owner, 2026-12-28): a prize scroll (Cloto, Arturo) is for any class's stats, picked at random, not by the receiver's class.
- Outgrown gear (owner: no level 46 hunter in starter shorts; lower gear is fine once scrolled; weapon defense is useless, main stat and attack are everything): clean clothes 30+ levels under him with no attack on them (`BotGear.outgrown`) count as an empty slot and the looks pick (`BotGear.look`) replaces them with a piece of his level; a scrolled piece is never outgrown. No scroll goes on a slot while a better base is on sale to him (`BotScrolls.plan`, `soon` = 0): the overall with 5 STR is bought first, then scrolled.
- Tulcus's 100% scrolls cost 250k (owner, 2026-12-29, set directly in the database; changeSet 215 says 350k; the other tiers as in 195).
- Lobbies always stocked (owner: a player can PQ any time): under 3/4 of its cap (KPQ 18 of 24, HPQ 12 of 16, LPQ 18 of 24: 3 parties each) every fit bot deciding his next activity goes to the lobby; above that the lobby chance. A party that goes in drops the lobby under the floor and the next deciders refill it: `BotKpq.comes`. Lobby bots accept any player's party invite (`BotHooks.acceptPartyInvite`). Supply (2026-12-17 DB, Little's law on online hours): 500 new bots a day (`BotCreate.DAILY_MAX`) spend about 5 online hours in 10-20, 15 in 21-30 and 40 in 35-50, so about 100, 300 and 800 are online in the HPQ, KPQ and LPQ bands at any time; HPQ is the tightest and needs at least ~200 a day.
- Stage 1: in the invincibility window after a hit the bot steps toward the middle, off the edge the next knockback would throw him over (edge 110 px): `party/BotKpq.java`.
- Stage 5: a waiting bot stops 30 px short of the ledge edge.
- No jumping in place: town hops only while walking, the lobby idle never jumps (`life/BotTown.java`).
- Brace ("tank through"): when `BotPhysics.knockLanding` says a hit would throw him off the platform, he walks through the mob toward the middle, then resumes attacking; failed hops avoided 30 s: `fight/BotEngage.brace`, `BotRoute`.
- Melee jump attacks only to push through a mob standing between him and his target, never in place: `fight/BotEngage.blocked`.
- Air attacks by class (owner): magicians and archers never (`BotEngage.airborneAttacks`); assassins jump-attack freely (standing jump-shots + route hops); bandits, warriors, pirates only on a route hop of their own movement (`BotMove.inMotion`, one swing per hop, while fighting).

## Behaviour
- Emotes only in reaction to chat and events, never at random: `Bot.java`.
- Bots never say "cc" or ask players to change channel, and never swear: every AI line and most scripted ones pass `brain/BotVoice.swears` (the client's own `Etc.wz/Curse.img` list plus common swears); `BotVoiceTest` scans every scripted string.
- Bots pick the best-damage skill; ties only within 3%: `fight/`.
- Bots in a party quest never shop; they stock up before it and keep PQ items.
- A seated bot stands up before any move off his seat, whatever moved him: `life/BotChair.java`.
- showChair only names the chair; the viewer's client draws or drops it when a type 11 movement fragment plays (v84 0x9c0375), so a bot sends one each time he sits or stands, and swings only once the viewers have played it: `BotChair.changed` / `holds`.
- Minigames (owner: they played too well): 20% of his omok moves he does not look at the other side's threats, and a Match Cards card he remembers slips his mind 20% of the time: `life/BotMiniGame.MISS_PCT`.
- A beginner (no job branch) takes any weapon he can use, e.g. a snowboard over his first axe; later jobs keep the type they wield: `shop/BotGear.java`.
- The trip's 60 s still clock counts only steps the trip owned, so a deal or a stay no longer fires a false STUCK warp: `life/BotTrip.watch`.
- A portal up a ladder that hangs off a ledge's end (Eos Tower's top00): the trip walks to the ledge's takeoff and catches the ladder in a running jump, not to the floor under the portal: `BotNav.ropeFoot/ropeTo`, `life/BotTrip.tick`. A floor with no way off (the pit under New Leaf City) is left by the touch portal over it, as the client does: `BotMove.touchOut`. The hunt's stuck clock starts over on each map, so a party bot arriving is not 'stuck for minutes' at its first target and does not drop the hunt to follow: `fight/BotTarget.stuck`.
- A shooter with no ammo left buys the cheapest kind the shop sells that his weapon takes (pistol pirates stood at snails with none): `shop/BotShop.ammo`.
- Shop gear is bought only when better as it is: scrolls go only on worn gear, so a piece better only once scrolled was sold and re-bought every visit: `shop/BotGear.best`.
- Bots yield a real player the spot, not the map (owner): mobs on that platform within half a screen (400 px) of the player are not theirs, a camped stretch there is swapped for a free one, the rest of the map is hunted on. Asked "can i have this spot / map / boss" the nearest bot says go ahead and moves over. Only "go away" sends one off the map (30 min): `fight/BotTarget`, `fight/BotCamp`, `life/BotPartyYield`, `brain/BotStrangers`; `BotYieldSpotSimTest`.
- Field bosses (owner): a bot fights a boss up to 10 levels above him whose hits he survives (the map choice's own rule, `BotTravelMap.survives`), before the other mobs of the map; a bot party takes it together, never one on the way past. Before, campers stood beside a boss they never hit. A boss map is a real player's while he is on it: bots leave the boss at once and train elsewhere until he is gone. Bots in his party stay and help, and the boss's drops are the player's: `fight/BotTarget.takesBoss`, `brain/BotStrangers.yieldMap`, `fight/BotLoot.belongsToPlayer`; `BotBossSimTest`.
- Steep ramps (Eos Tower 5th floor, the only way up): a floor that every tried jump slid off gets a finer look for takeoffs that hold, and check runs from a ramp's foot nobody can stand on no longer reject a way: `move/BotNavGraph.addTightJumps/slidesOff`; `BotEosTowerSimTest`.
- KS is counted only against a real player on the map: `fight/BotEngage`, `fight/BotLoot`.
- A mob a real player hit drops for him even if a bot did more damage (`Monster.lootOwnerId`); bots never take a player's drops.
- Party drops (owner): a real player's kill is his alone for the 15 s ownership window, party members and their pets included (`MapItem.canBePickedBy` refuses an owner-type monster drop to anyone else); party quests and bot kills stay party-shared (`MapleMap.partyDrop`).

## Market and prices
- Shops (2026-12-13, owner: more shops): a stall session runs 30-90 min (60-180 dropped bots under half their time training, the floor `BotLifeShareSimTest` holds); the Free Market shop activity weighs twice what it did (`BotLife.SPLIT`); 100k of spare goods is enough to open (`BotTrade.OPEN_MIN`). A stall that ends early (sold out, nothing to relist) ends the activity: no bot stands at the entrance with nothing to sell. A gear visit taken on the way to the Free Market no longer cancels the trip: the bot travels on once it is done (`BotWorld.tick`, "left before it opened" was ~20% of trips).

- **Rule:** the market price falls when a buyer could not pay, or when a stall listing at or under it sat a whole stall session (10 min) unsold (`BotLedger.unsold` from `BotStall`; a sale in the same 10 minutes holds it). Without the unsold half every price only rose, to what rich bots have (all stars from Kumbi up at ~937k).
- **Rule (2026-12-13 incident):** a sale under the price never lowers it: sellers ask under the price, so that rule spiralled every price to the floor in hours (`BotLedgerTest.salesUnderThePriceNeverLowerIt` guards it). Any price or trade change: run `BotMarketSimTest` before it ships.
- Fair price = shop-share model with eased supply/demand pressure: x0.5 to x3.0, half-life 1 h, memory 8 sales, outliers outside 0.5-2x ignored: `shop/BotPrices.java`.
- Bots never want, advertise, buy or list items in `ItemConstants.ITEMS_TO_FILTER_OUT` (removed from the game); one already held goes to an NPC: `shop/BotItems.java`.
- A planned scroll is bought only when the plan needs more than he holds (an owned chaos scroll no longer triggers a buy): `shop/BotPlan.java`.
- Stars priced per full stack: shop-sold stacks at 1.5x the NPC price; drop-only stacks start at 15,000 at attack 17, x1.75 per attack point: `shop/BotValue.java`; from there the market moves them.
- Stars (owner, 2026-12-29: more attack, more value; 4-16 sets each, 8 the sweet spot and average): each claw user carries his own fixed number of sets (`BotAmmo.sets`). A new set takes the place of his weakest, so he pays up to the attack it adds x what a point of attack is worth to him in damage / his sets (`BotSupply.starLimit`, `BotPlan.starPoint`), never over the market. Every star worth its price to him is in his plan's wants, which is the demand that moves the price. Sets past his number are sold: Subi to the NPC, stars no NPC sells at his stall. His best stars go to the front of the bag at each shop visit (`BotAmmo.bestFirst`), because the first slot is thrown first.
- Before that a thief wanted no star past one better set, so nobody counted as a buyer and every star no NPC sells sank to the NPC's price (Kumbi 1,847); changeSet 217 starts those prices over at their estimate. From there only demand and supply move them, and a better star never costs less than a worse one, sold already or not; while no stall has the better one, its old price holds nothing down (`BotLedger.ladder`, `meet`).
- Asks keep the learned floor: the persona spread never goes under `fair x BotLearn.LO`; changeSet 211 reset all `bot_learn` asks once: `shop/BotAsk.java`.
- Near store alternatives price alike: a listing is worth what a store item that is no worse costs, plus a premium for its few missing stats (rarity of rolling them): `shop/BotValue.java`.
- Equips no store sells (Maple weapons) have no price cap from their farm cost, nor from a store alternative cheaper than what an NPC pays: both froze them at the NPC price. Sales and demand move them, from 1.1x the NPC price up: `shop/BotWorth.clean`.
- No bot sells to anyone under what an NPC pays plus 10% (a haggle ended at 0.8x fair, 56k for a Lama Staff an NPC buys for 80k): `BotEcon.price`.
- White scrolls (owner, 2026-12-27) never go under 500k (Inkwell sells them at 2.5m): no bot asks, takes or lists less, and none goes to an NPC, an unsold one waits at 500k; sales lift it from there: `BotPrices.least`.
- Item tooltip prices start only after the saved market prices are read (`BotEvents.start`), else the first 5 minutes after a start show starting guesses: `shop/PriceTooltip.java`.
- A real player's new listing is bought at once, no grace (owner, 2026-12-27); bots in town look every minute for a player's shop that sells what they want, not one they saw in the last 8 min (a shop opened again since counts as new): `BotBrowse.wantedRoom`.
- A player opens a shop or merchant (owner, 2026-12-29): the interested come at once. The bots in the Free Market look into it within 2 s and those in other towns within 15 s (a look at a full shop costs about 2 ms, so never all in one tick), whatever they were at (chair, crowd, spam, AFK, a browse of other shops); bots with a stall of their own keep it. At most 10 are on their way to one shop at a time (`COMING_MAX`), the others look again a minute later: `BotBrowse.opened`, `BotWorldTown.wanted`.
- Sold before he got there (owner): a bot whose wanted items are all gone turns away, on the walk and in the line too. In a player's shop he buys, or leaves when he wants nothing, within 1-2 s; only an offer or a price line keeps him longer (`REAL_DWELL_MS`).
- Of the bots that come to a player's shop about 15% want nothing in it (owner: 10-20%), never the first ones; the others of that kind pass it: `BotBrowse.mix`.
- A player's shop (or merchant) with no free seat (owner): a bot that wants something in it looks at another shop in the same room and comes back; with no shop left to see it waits beside it, first come first served, at most 5 min. Bots that want nothing there pass, also while others wait: `life/BotBrowse.full`.
- An offer in a player's shop always names the item: `SHOP_ASK_LOWER` in `bot/deal-lines.tsv`.
- Better never cheaper (owner): within one kind of ammo or equip, an item no worse in every stat, need and slot and better in one never costs less than the worse one; every 10-minute tick a broken pair meets at its sales-weighted price (`[ladder]` log), so scarcity moves a price only inside the gap. NPC-sold or crafted items and cash items stay out (their store sets the cap): `shop/BotLedger.ladder`, `BotValue.better`.
- Party quest prizes (owner): a prize with no shop or drop source (Kerning PQ's Ragged capes) starts at a quarter of the training mesos its runs cost (`KerningPqReward.perRun`, a 22 min run at the live mesos a training minute, `BotValue.pqCost`), never the 1 meso an NPC pays; sales and demand move it from there.
- Gear he already owns is compared as it is (unbought scrolls count as no stats): `shop/BotGear.java`.
- Scroll worth scales with wealth: a gain is worth its share of what he owns (`mesos / MESOS_PER_FULL_DAMAGE`, all of it for double damage): `shop/BotScrolls.java`.
- Look ahead in time, not levels: a future piece is worth `1 / (1 + hours / 3)` of its worth to him (`BotGear.aheadShare`), hours = play hours to reach its level from the server's minutes per level (`bot_event` LEVEL) and his own pace against them; one future piece per slot, none while another waits in his bag; at share under 0.5 only from spending money: `shop/BotPace.java`, `BotGear`, `BotPlan`.
- Offers on a listing above his limit: 85-97% of its worth to him, only when he wants it that much (never under 75% of worth), has the mesos, and never under the NPC price: `shop/BotPlan.opening`.
- Price lines at a real player's shop (owner: learn the range; one line per shop and item every 5 min, none when the market knows no price past the NPC's): a bot that wants a listing but makes no offer and finds it over 1.1x what it goes for names the item (its game name) and its number ("Work Gloves for 2m? id do 600k max"); one that buys cheap says nothing (the player learns the market himself); no name, no line. Once per bot per item at that price: `BotPlan.dearLine`, `BotBrowse.say`.
- Bids by chat (an answer to a player's S> ad, a trade, a WTB of one item) open over what an NPC pays (`BotPrices.floor`), up to his limit: under it the seller just sells to the NPC. `BotEcon.price/overNpc`.
- Quick sales by chat (owner): a bot that wants mesos now sells by chat/whisper 20-30% under its shop ask (short of potion reserve 25-30%, saving for an item 20-25%, fixed per bot), never under the NPC price; patient bots and merchants ask the shop price; shop stalls are untouched. Short-of-reserve bots now advertise their valuables instead of none. Buying by chat already opens at 0.8x limit (own use) and merchants cap at ~0.6x: `BotEcon.sells/quickCut/quickAsk`, `BotPlan.saving`.
- Megaphones (owner): every kind (plain: his channel; super, item, triple: all channels) is read by the map-ad parser and logged word for word (`[mega]` line + AD event: what it parsed to, how many bots could fill it, how many answered). Up to two bots that can fill it answer, in map chat on his map, else by whisper: a megaphone invites whispers, so no buddy needed (only the answering bots): `BotTradeChat.megaphone`, `BotAdLog.megaphone`.
- Trader types GENEROUS 0.9-1.0, FAIR 1.0-1.1, GREEDY 1.1-1.25 of fair; undercut 1-5%: `shop/BotTrade.java`, `shop/BotAsk.java`.
- Scrolled equips: value = clean + the sure scrolls' cost + a luck premium; dead slots cost 0.5 each. A 100%-scroll result is worth only what it cost, no premium; only luck (successes above the failing scroll's expected) earns one: `shop/BotScrolled.java`.
- Craftsmen scroll to sell and gamble only at positive expected value: `shop/BotCraft.java`. A craftsman pays for a clean base at most what a clean copy is worth (BotPlan.hi), never the scrolling profit: `BotPlan.judge`.
- Everyone strives (owner: a 5 attack glove tries for 8, for 10; a number-go-up game): the craftsman's project runs for every bot on his own slots. An outcome counts as the more of its sale and what wearing it instead of his own is worth to him at his wealth (`BotCraft.plan` with `keep`, `BotGear.gain`), within BUDGET of his spendable mesos; the better of the two stays on (`BotShop.craft`), the other is sold. The same sum stops him when no outcome beats what he wears.
- A chat bid on an ad with a success rate ("cape for dex 100%") names only that scroll, not its 10%/60% namesakes; the poster re-posting his unpriced ad mid-deal gets no reply: `BotTradeChat.reading`, `BotTradeChat.heard`.
- "I have a 5att work glove, trade + 200k?" is a swap (his item and mesos for the bot's), not 200k over the bot's price; a swap offered after a deal is agreed and before anything is traded reopens the haggle: `BotDealIntent` (offersHis), `BotDealFsm.agreedText`.
- A scrolled item's scrolls are read from the stat they price only (5 att in 5 passes = five 100% scrolls, about base + 5 x scroll); other stats over clean are base rolls: `BotWorth.instance`.
- Merchants: 10% of FAIR and GREEDY bots (~8% of all) buy underpriced listings and relist above cost; 1:1 trades lowball at 0.65, open high at 1.10-1.25 of fair, 3 B> adverts: `shop/BotMerchant.java`.
- Bots never sell to each other in a trade window, only in shops (owner, 2026-12-27: those trades closed at about 0.6x the market price); with a real player they still trade.

- A running jump to a rope standing off a floor's end: the client catches a rope in the air only falling, so when the planned takeoff would pass it still rising he takes off where his own speed and jump (`VecCtrlJump.justJump`) bring him past it halfway down (Ludi PQ stage 1's fourth rope, every map alike): `move/BotBody.ropeTake`.
- In the air on a rope edge he holds UP only beside that edge's own rope (or a planned chain of catches, `via`): off a rope's top, UP held would catch the next rope he falls past instead of the floor (Henesys Hunting Ground I, a beginner looped there for minutes): `move/BotBody.keys`. Off a rope or a drop he steers onto the landing spot, against his drift too.
- On a jump to a floor he taps the key against his drift (the client's air brake, 2 x floatDrag2 / mass, `CalcFloat`) only while his flight would carry him off its far end (Henesys PQ's flower 0 block): `move/BotBody.airSteer`.
- PQ lobby waiting spots are on the floors near the sign, never on stair steps narrower than two spots (Eos Tower 101st floor): `party/BotKpq.candidates`.
- PQ lobby paths are short (owner): one climb to his spot, then he waits on that floor. He looks for a clear place for his balloon only once he stands on his spot's floor (`life/BotWorldTown.lobby`), once a burst (`life/BotSpam.Place`), and no spot or place is so near an open end that he walks off it (`move/BotNav.standable`): `BotLobbyWaitSimTest`.
- A bump or a short run-up on the way to a takeoff (the box in Eos Tower's 101st floor) does not send him back for another run when the jump lands from his speed there (`move/BotBody.lands`), he keeps to the takeoff he chose (`move/BotRoute.toward`), and the air brake counts the slide after landing (`move/BotBody.airSteer`). That also opens New Leaf City's Free Market portal from the street on foot.
- A slope too steep to walk is jumped on the spot; when that puts him back before it he backs up and takes it at a run (`move/BotBody.runUp`; Ant Tunnel 105070001 and 105040304, he stood there for good). On the way to a portal he steers in the air to the portal, not to where it leads (`move/BotBody.keys`).
- `BotRouteSweepTest` fails on any route that does not arrive (full: `-Dbot.sweep=full`, 960/960).
- The PQ exit rooms (Ludi 922010000, Kerning 103000890, Henesys 910010300) have no portal out: their NPC is a ride in the travel graph (`life/BotTravel.RIDES`).

## Tests
- `src/test/java/server/bot/shop/BotMarketSimTest.java` is the future-proof market simulation; run it after any price or trade change.
- PQ sims report each stage's time and each bot's share of active time and its stand-stills of 15 s+ to `target/pq-report.txt` (`party/PqWatch.java`).

## Monitoring
- `docs/work-plan/live-monitor-2026-12-10.md` does not exist in this tree.
- Never `SET @t = (SELECT MAX(at) FROM bot_event)` on the live DB: see `BOT-LOGS.md`.

## Gear choice: money, knowledge, temperament (2026-12-14)

One chooser (`BotGear.pick`) serves starter outfits, shops, stalls, drops and the goal planner.

- Defense (WDEF / MDEF) counts nothing, on gear and on scrolls. Damage first, then avoid.
- An upgrade is weighed against his own money: +100% damage is worth `WEALTH_X` (10) times what he can spend, never under 20M. A level 35 dexless assassin with 5M buys the 500k Bamboo Hat for +3 LUK; with 600k he does not.
- Savvy, fixed per bot from his id (`BotGear.savvy`), no-lifers always perfect: 25% perfect (best within 1%), 65% normal (anything within 4%; has not heard of 10% of items his own shops do not sell), 10% careless (within 10%, keeps what he wears while the best is within 10%, unaware of 20%).
- Cheapskates (10%, `BotGear.cheapskate`): an upgrade counts at 30% of its worth, nothing paid for looks, and the saving goal reaches 30 times his spendable mesos instead of 10.
- A bare slot gets a cheap piece (at most a tenth of his spendable): hat, top, bottom, shoes, gloves for looks; other slots only a piece his scrolls will raise.
- Goal candidates: per slot the 10 pieces doing the most for him (was: the 10 asking the most level).
- New bots are dressed by the same chooser (`BotGear.outfit`, gear free). The bots created 2026-12-12 are re-dressed once at their next login (`bot_redress` table, `BotSeed.redress`).
- Proof: `BotSavvyGearSimTest`. Scroll styles: `SCROLL-DIALS-PLAN-2026-12-14.md` (not built).

## Scrolls: nerve and love (2026-12-14)

Owner: "Everyone loves scrolling, some more, some less." No fixed styles; each bot has two dials from his id (`BotGear.dials`).
- **nerve** 0..1 within his temper (CAREFUL 0-0.5, LAZY 0.25-0.75, AGGRESSIVE 0.5-1). Felt chance `p^(1.4-0.8n)`, loss weight `2-1.5n`. Gachapon rate `12% x (0.5+1.5n)`.
- **love** 0..1. Gain weight `0.7+0.8l`; one scroll session may spend `(0.2+0.6l)` of what is over his potion reserve.
- One value per scroll (`BotScrolls.plan`): felt x gainW x gain - price - (1-felt) x lossW x (curse% x item value + the slot unless a white scroll keeps it). White scrolls and chaos (+-half the stat range, owned only, weapon / glove) by the same numbers. So 10% on cheap bases, 30% / dark on cheap items by the bold, 60% / 100% by the careful, whites on good items come out of the numbers.
- Guards: no cursed scroll on his only weapon unless he has a spare or the money for another. A gain counts less when the slot's next shop piece is near (`HALF_HOURS`; careless bots skip this). A failed base is replaced by a clean copy when cheap (open-slot tie-break in `BotGear.pick`).
- Owned scrolls no shop sells are priced at market (`BotScrolls.market`); a scroll is USE only when his plan uses it at 70% of market (`BotValue.KEEP_SHARE`), else the stall / NPC rules. Scroll wants rank by felt value per meso next to gear.
- Not scored, so sold: defense, speed, jump and HP scrolls.
- **Wealth scales the gain (2026-12-16, meso sink):** +100% damage is worth `5 x` the mesos still left in his scroll stake (`BotScrolls.means`), re-read after every planned buy. The old cap at 20M made every rich bot feel the same: they filled slots with 100k 100% scrolls and stopped. Now a 5M bot takes 100%s, a 13M one 60%s on the weapon, a 50M one 10%s (sim: 1.9M / 4.8M / 18.4M spent on a lv50 set). `5` is the owner's nami2 bound (BotGearTest).
- **Clean slates:** a worn piece out of slots with failed ones takes a slate (owned, shop, or bought from players at market) when felt odds x what the slot back nets beat its price and the felt curse risk. Slates not held become market wants.
- **Dynamic market (2026-12-16):** each 10-min ledger tick moves a price by `STEP x push`, push = the event's side over the whole market: up (a sale, or scarcity: wanted by a plan and nobody listing) `(wanted+1)/(wanted+listed+1)`, down (unsold, a buyer short of mesos) `(listed+1)/(wanted+listed+1)`. A lone seller of a wanted item starts at the market's high; markdowns find the price. Scarcity never runs away (owner, 2026-12-28: an unlisted Old Raggedy Cape went 167k to 3b in a day once equips lost their farm-cost cap): with no store ceiling it lifts a price to at most 2x the last price a sale or a markdown set (the anchor, saved in `bot_price.weight`); equips saved before that restart once at their estimate when over 2x it (`[runaway]` log): `BotLedger.SCARCE_MAX`, `BotLedger.restart`.
- **Scrolls at players' prices (owner, 2026-12-25):** a scroll he owns costs him what players pay for it, not the store's price (white scrolls: 111 vs 2.5M, so nobody used them); his plan prices every scroll at the cheaper of store and players, so he asks players for it; the store visit skips a scroll a stall lists for less: `BotScrolls.cost`, `BotPlan.playerPrices`, `BotShop.scroll`.
- **Desire (impulse buys, `BotDesire`):** one rule for every whim: `use x (1 + 0.2 min(1, appetite))`, within `appetite x allowance` and spendable. use = a finer chair, gear he grows into (`aheadShare`), scored stat scrolls for a worn piece's class (x how near its next piece is), white scrolls and clean slates. appetite = `love x (1 + mood) x (1 + herd)`; mood from his luck (windfall share of his mesos, levels, scroll results, deaths), herd from the market's buys of the item, both halving every 30 min of play. He keeps what he stocks (a scroll up to the slots of the piece it fits, whites / slates up to his weapon's) and sits on his favourite chair (its own WZ recoveryHP). O(1) per event and per look, nothing per tick.
- **Price spiral fix:** `BotLearn.sold` pulls a seller's ask multiplier back toward 1 on every sale (quick sales toward 1.11); before only quick sales did, so unsold markdowns ratcheted 79% of asks to the 0.48 floor.

## Mastery books (2026-12-14)

- At 4th job a bot's SP goes into his AyumiLove table (`BotBuild`) up to each skill's master level; SP for a skill still at its cap waits.
- On a gear visit (`BotShop.book`) he buys the book for the first such skill in his table that Sly (2080001, the `@masteryshop` shop) sells and that he can read (lowest master level first, `reqSkillLevel` met), reads it through `SkillBookHandler`, then spends the waiting SP.
- A failed read (the book's success rate) buys again on the next visit. Sim: `BotMasteryBookSimTest`.

## Teleport as the client does it (2026-12-14)

- Range from the skill level (Skill.wz: 130 px to level 10, +2 a level, 150 at 20).
- The next Teleport waits 600 ms after the last landing (v84 0x9863f5); before, bots chained one per 300 ms cast gap and the effects piled on the body.
- Up/down (v84 0x9960a8): straight up onto the first floor under the point `range` px above, or down onto the first floor below within `range`, only onto the platform the route leads to (BotSkillMove.tryTeleportUpDown).
- On a trip a bot does not stop to kill a mob whose body hangs or flies above a swing from the floor (BotTarget.aloft; Eos Tower's Trixter hangs 154 px up). Before, every passing bot chased it 5 s before dropping it, on almost every Eos floor.

## Build variety (2026-12-14)

- Builds per stage (1st/2nd/3rd/4th), a bot picks by id, build 0 twice as likely: Hero 2/1/2/2 (warrior 1st job 2), Paladin 2/1/2/2, Dark Knight 2/1/1/3, F/P 2/4/3/1, I/L 2/4/3/1, Bishop 2/2/4/2, Bowmaster and Marksman 3/1/2/2 and 3/1/1/1, Night Lord 1/2/1/2, Shadower 1/1/4/2, Buccaneer 2/2/2/2, Corsair 2/2/5/2 (Outlaw).
- Sources: AyumiLove pre-Big Bang blog (ayumilovemaple.wordpress.com: the Dark Knight Early Berserk build) and DigitalTQ's "Before Big Bang" guides (digitaltq.com/maplestory-<class line>-pre-big-bang-skill-build-guide), her pre-BB guides republished. Each table cites its URL in BotBuild.java.
- Not found, one build left: F/P and I/L Archmage, Marksman (only the DigitalTQ page, already used); Fighter, Page, Spearman, Dragon Knight, Hunter, Crossbowman, Sniper, Hermit, Bandit, Marauder 2nd/3rd job (DigitalTQ's builds there exceed the v84 max levels or name skills of another job). Rows past a skill's v84 max level are capped, nothing else changed.

## Skill use per job (2026-12-14)

- `BotJobSkillsSimTest` (sim, per Explorer job, 1st–4th): builds the bot from his SP table and trains him on pigs. Every attack he levels must be offered by his attack pick (the damage formula still chooses), and every buff, summon and burst must get cast. `SITUATIONAL` lists the skills a training player does not cast either, each with its reason.
- Buffs: Infinity, Enrage and Shadow Stars are cast only with a mob in the fight box (Enrage needs full orbs, Shadow Stars needs stars). A buff whose stats are already up at least as high from another skill is skipped (charges and boosters replace each other).
- Reagent skills (Silver Hawk, Golden Eagle, Summon Dragon, Shadow Partner) are cast when the reagent is in the bag. `BotShop.rocks` buys Summoning Rocks at Tulcus or Inkwell.
- Hero's Will (and Pirate's Rage) is cast when he has a status no item in his bag cures.
- Attacks: Assassinate (like Rush, no `hit` node) and Rapid Fire (a keydown with an afterimage) are pickable. Meso Explosion stays out of the generic list and only fires on piles (`BotMesoExplosion`).
- Shadower boss prep: on a PQ boss hunt, with the boss where a pile at his feet reaches it, he drops 50k stacks (the most one drop takes) until one explosion's worth lies there (attackCount, at most 15), then Meso Explosion. Only mesos past his restock reserve (`BotPlan.reserve`) are spent; broke, he fights on. Training piles come from Pickpocket.
