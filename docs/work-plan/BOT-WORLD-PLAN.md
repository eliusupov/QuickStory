# Bot world plan

Goal (owner): the server feels like a live MMO. Bot characters of every class play, gear up, trade,
chat, party, log in and out, and gather near real players without imposing. Real players: the owner
and a few friends. Research behind this plan: `research-explorer-classes.md`,
`research-server-systems.md`. Rules: `BOT-COMPANION.md` (client parity first; features first,
minimum work and tests; no scale hardening).

## Principles

- One engine, many bots. Everything a class needs is data (Skill.wz, Character.wz, build tables)
  plus a small playstyle profile. A new class is never a new engine or a new test harness.
- A bot is a normal character on a normal account, driven through the real handlers.
- The LLM only talks and picks from a fixed action list. Money, prices, trades and items are
  decided and enforced in code.
- Playstyle comes from real play: the recorder (`BotTruth`) already logs every real player's
  packets; habits per class (jump attacks, rope attacks, ledge sniping, spacing) are read from them.
- Start small: a 5-bot party. World population comes last and reuses the same bots.
- Parallel first. Every piece is designed so many agents build and test at once: class-specific things are data read per character (build table, playstyle profile, exclusion set) and one small file per attack family, never edits to `Bot.java`; one owner per file per task; work in worktrees, merged by the orchestrator.
- Tests are independent cases, `scenario x class x level`, seeded, each runnable alone and all runnable in parallel forks. `BotSim` builds a bot of any job and level without the database (tests only; live bots start at level 1).
- Nothing blocks: an item that can't be solved in reasonable time is recorded as open and the rest goes on.

## Owner decisions

- `@jobadvance` is free.
- Every bot starts at level 1 as a beginner and really levels up (Maple Island, first job, onward). One exception: a seeded first generation, created once across a spread of levels with the build, skills, fair gear and mesos of a character that had been playing for months. After that, every new bot starts at level 1 and plays at its own pace; no catch-up rules.
- Bots are normal players (gm 0): shown in `@online` and rankings; trading with the gm 2 humans is allowed for them.
- Anyone who asks can instruct a bot (follow, farm here, go to a map).
- Bots are part of the server, not a security risk: they stay gm 0 characters (no GM perks), but may use any command they need the way the gm 2 human players do (town teleport `@goto`, `!scrollshop`, `!masteryshop`, `@jobadvance`, ...), by calling the function behind the command.
- Bots start like players: 96 inventory slots per tab and 96 storage slots (the server's defaults).
- Training maps: chosen from the bot's damage range (mobs it kills in few hits and survives), by level range; not a fixed list. Map bosses are just strong monsters and are allowed.
- After dying a bot decides for itself: train again, chill in town, sell things, open a shop.
- Bots do not talk to each other. Names look like real player names.
- Pace: no rush leveling. Reference = the owner's own progress with his archer Xpower (a knowledgeable player); bots average about 25% of that rate, spread by type (lazy lower, aggressive higher, never above the owner). They fight as well as a real player while they fight; the pace comes from how much of their time goes to training versus town, shop, idling and being offline.
- Online: the same persistent bots, not fresh ones each time. A player can add bots to the buddy list, whisper them, ask them to come to his map or to a town, and party them. A player's favourite bots are usually online, sometimes not; other bots rotate.
- Buddy requests: accepted. Guilds: undecided.
- No quests. Party quests and instanced bosses later.
- A bot answers about itself in chat when asked (level, mesos, what it is doing).
- Scrolling: one simple rule for all, risk by bot type. Damage slots first (weapon, gloves), best scroll it can afford; white scroll only on an item already scrolled well. Chaos scrolls drop freely: a bot uses the ones it has when it judges it worth it, may dump all of them into one weapon or glove, and an unscrolled item may take chaos. Order matters: chaos only moves stats the item already has, so an item with no attack gets an attack scroll first and chaos after (check the server's chaos rule in `ItemInformationProvider.scrollEquipWithId`).
- Inventory: on town visits sell non-valuables to an NPC, keep valuables in the inventory. No storage use.
- Consumables: HP/MP as now; cures when poisoned/sealed/cursed; attack/accuracy/speed potions and pills when the math says they pay off; percentage potions and elixirs when the pool is big enough to make them the better buy.
- Party: play their role (party buffs are map-wide on this server, so buff sharing needs nothing extra; buffs on request). Each bot picks a spot and fights there, not roaming the whole map; it rotates spots now and then when the map has room (e.g. the player and one bot), and does not rotate when a full party fills the map.
- Town life: look alive: stand and walk near shops and hangouts, sit on chairs, face emotes, hop around, AFK spells, different spots per bot.
- Trade: full negotiation: counter-offers, bundles, item-for-item swaps, memory of past deals, better prices for regulars; limits still fixed in code.
- Haggling limits by trader type (generous / fair / greedy), each with its own numbers in code; shop-sold items always under shop price. Bots never use the 1-meso / unplaced shops.
- Free Market shop: opened sometimes, when a bot has enough spare valuables; it sits there instead of training, then closes and plays on.
- Gifts: fair friend: accepts items and mesos, gives small things when asked nicely (more to buddies and party members), never valuables for free.
- A party bot follows its party to a map that is too strong for it and tries anyway (dies now and then, uses its potions).
- Custom player features (`@loot` auto-loot, `@mylawn` map claims, `@gacha`): bots ignore them. Agreed commands only (goto, shops, job advance, warp to a player).
- gm 0 bots get what normal players get (fame limit, PlayerNPC at max level, normal scroll rates).
- First generation: 100 residents, every Explorer branch and every tier (beginner to 4th job) over the whole level range. All are created; a bot comes online only when its class can really fight. How many are online at once follows the measured cost; bots never count against the login capacity.
- Cash shop: bots spend the NX they pick up (NX cards) like players: a pet with the looting pet equips first, then styles (clothing, hair, face), each bot with its own consistent taste. Seeded bots start plain and earn it all: no cash items at seeding. A purchase is instant; the bot stays on its map.
- First target: 5 bots (a full party), all classes feeling right; world population later.
- Classes: all Explorers, Pirates included (Brawler and Gunslinger lines).
- Playstyle: a written profile per class (jump attacks, rope attacks, ledge sniping, spacing) from known play and guides; the owner corrects what looks wrong. A few types per class (e.g. careful, aggressive, lazy), not one style and not fully unique bots. YouTube footage through a vision model only if profiles fall short.
- Goal of every bot: number go up (more damage, better gear). Mesos go into the character by a fixed priority: potions, ammo, gear, scrolls, mastery books.
- Gear: scroll like players, including white scrolls and chaos scrolls, gambling by type and wealth. Endgame gear comes from the Inkwell shop and has to be scrolled up.
- Prices: haggle inside a range fixed in code. Anything a shop sells (scroll shop / Inkwell) is priced under the shop price, also in a bot's Free Market shop, where prices vary. Items no shop sells can cost more, never absurd: by rarity and by how far above average the item is in the stats that matter for its class (e.g. claw: attack first, LUK second, the rest ignored).
- Selling: when asked (offers what fits the asker's class and level) and through player shops bots open in the Free Market with spare scrolls, equips and useful items.
- Social: occasionally friendly; never imposing. A bot that comes to a real player's map does not attack there unless the player wants it, and never kill-steals. The player can tell it to go away or party with it.
- World: bots near the real players' area plus a steady crowd in the main towns and the Free Market, with logins and logouts.

## Phases

### 1. Many bots (party of 5)
- `Bot`, `BotFarm`, `BotShop`, `BotBrain` state becomes per-bot (today ~60 statics, one bot).
- Handler hooks go from "owner only" to "whoever talks to this bot".
- No spawn command: bots are residents. At server start the system creates the first generation once (5 bots, generated player-like names, levels spread, seeded) and logs the same bots in every start. They live on their own: train, travel, restock, rest in town; players meet, whisper, buddy and party them. `!bot on|off` stays for Basher only.
- Party behaviour: accept invites, follow the leader's map changes, share the map without
  fighting over the same mob, no stealing another player's drops.
- Measure the cost of one fully simulated bot on the owner's PC (answers "how many can I run").

### 2. `@jobadvance`
- Player command, also used by bots. Checks level and current job (1st at 10, mage 8; 2nd at 30 with a branch choice; 3rd at 70; 4th at 120).
- Cygnus (1000 -> 1x00 at 10, 1x10 at 30, 1x11 at 70, 1x12 at 120), Aran (2000 -> 2100/2110/2111/2112 at 10/30/70/120) and Evan (2001 -> 2200 at 10, then 2210-2218 at 20/30/40/50/60/80/100/120/160) take the step of the advance quest scripts with no quest: its medal, weapon and book items, `resetStats`, the Knight "too much SP" check, start+complete of the quest (`client/JobAdvance.java`).
- `client/QuestGrants.java`: on every use and every advance it grants each Aran / Evan skill and SP quest reward (217xx skills, Evan 225xx SP into the growth's book) whose level and job the character meets, and starts+completes that quest so nothing is paid twice. Bots claim at login and each level-up (`BotSolo.job`).
- Uses `Character.changeJob` (SP/AP/HP/MP bonuses are already there).

### 3. Classes (all Explorer branches)
Order = cheapest unlock first. Each step: build table, playstyle profile, damage numbers from
the v84 client, one eval scenario.

| step | unlocks | work |
|---|---|---|
| a. per-class data hooks (main stat, mastery, build tables, buff exclusions) | all | S-M |
| b. weapon multipliers / stats from the client | Page, Spearman, Bandit, Brawler lines (melee) | S-M |
| c. ranged attack + ammo (buy, equip, Soul Arrow, Shadow Stars) | Hunter, Crossbowman, Assassin, Gunslinger | M |
| d. magic attack + client magic damage, Teleport, MP economy | F/P, I/L, Cleric | M-L |
| e. ally-aware casting (Heal, Bless, Hyper Body, Holy Symbol, Dispel) | Cleric, Spearman party value | M |
| f. summons | Priest, Ranger/Sniper, Bishop | M-L |
| g. keydown / charged / special packets (Hurricane, Big Bang, Meso Explosion) | 3rd-4th jobs | L |
| h. movement skills (Flash Jump, Rush, Assaulter) | thieves, warriors 4th | L |
| i. mastery books (4th-job skills) | 4th jobs | S-M |

#### Wiring plan (steps c-h), cut for parallel agents
Build after the many-bots rework (per-bot state) and the physics port. Pure parts are in `BotFight` / `BotBuild`; profiles per branch in `bot-playstyles.md` (each branch ends with its done checklist, written as BotSim `scenario x class x level` cases). P0 goes first and alone; then P1-P6 run in parallel, each in its own new file plus the files it names, so no two pieces edit the same file. Sizes: S hours, M 1-2 days, L more.

| piece | what | owns | size |
|---|---|---|---|
| P0 hook-up (first, alone) | The many-bots rework already adds the attack-family dispatch (`BotMelee`) and `BotStyle` (per-character profile + buff exclusion set). Left: `BotStyle` gets per-branch values from `bot-playstyles.md` (param `snake_case` = field `camelCase`, one to one) and the exclusion set from `BotFight.NOT_AUTO_BUFF`; family test `BotFight.family` (melee = `hit`, no `ball`, not passive; ranged = weapon 45/46/47/49 basic or a skill with `ball`/`bulletCount`; magic = level data `mad` > 0). Owner rule "out -> go refill": `BotShop.tick` phase 0 ignores `cooldownUntil` when he holds 0 MP potions and MP is under the cheapest learned attack skill's `mpCon` (today the 300 s cooldown or a failed `start` leaves him basic-attacking; a run already stops fighting). | `BotStyle`, `BotShop.tick`, `BotFight.family` | S |
| P1 ranged + ammo (c) | ammo gate before a ranged candidate: a USE stack of the weapon's ammo (claw 207xxxx, gun 233xxxx, bow 2060xxx, xbow 2061xxx) with quantity >= bulletCount (x2 SP) and `RangedAttackHandler`'s level gates (Ilbi 50, Hwabi / Balanced Fury 70, bullets `(id % 10) x 20 + 9`, capsules 70), skipped under Soul Arrow / Shadow Stars (else the server drops the packet silently); ranged damage from `BotFight` (D3); engage distance, facing, ledge / platform-edge spots and jump shots from the profile; ammo in the spending order after potions: the town shop that sells the weapon's ammo (shop data), arrows by best attack per meso inside the level gate, stars / bullets via `Shop.recharge`; out of ammo = a supply run like potions. Open RE item: the basic shot's reach (server allows 775 px; until reversed, the profile's `engage_px`). | new `BotRanged` (sibling of `BotMelee`: candidates, `BotPackets.ranged`, lines = max(bulletCount, attackCount), x2 under Shadow Partner), ammo part of `BotShop` | M |
| P2 magic (d) | candidates from `mad`; damage + magic hit chance from `BotFight` (D, D4); Magic Guard share counted in the potion HP line; MP line = next cast (already `BotPotion.mpLine`); wand / staff swing only per the owner rule; hit-and-teleport per profile once P6 has Teleport | new `BotMagic` (sibling of `BotMelee`, `BotPackets.magic`), `BotPotion` | M |
| P3 ally casting (e) | Heal / Bless / Holy Symbol / Hyper Body / Sharp Eyes / Haste / Dispel on party members who lack them or are under the profile line; position-carrying SPECIAL_MOVE (Mystic Door, summons) | new `BotAlly`, `BotPackets.cast` | M |
| P4 summons (f) | cast with a position (`SpecialMoveHandler` reads it only with 5 bytes left), `SUMMON_ATTACK` builder, driver from Skill.wz `summon/attack1/info`; summon damage needs RE | new `BotSummon`, `BotPackets.summon` | M + RE |
| P5 keydown / special (g) | Big Bang, Hurricane, Piercing, Rapid Fire, Grenade, Corkscrew (charge ints exist in `BotPackets`), Meso Explosion builder, Combo / Energy Charge aware choice; Final Attack follow-up (client trigger not decoded) | new `BotKeydown`, `BotPackets` special builders | L |
| P6 movement skills (h) | Teleport (SPECIAL_MOVE + MOVE_PLAYER teleport fragment; record a few real Teleports in `client-truth.log` first and pin the bytes like the jump fragments), Flash Jump, Rush / Assaulter; new nav edge kinds | `BotBody`, `BotNav` (after the physics port) | L |

Wiring notes from the client work: ranged damage takes the projectile's attack through `BotFight.rangedWatk` (bullet attack added before the attack % buff; Item.wz property assumed `incPAD`, unconfirmed); the client element index (1 ice, 2 fire, 3 lightning, 4 poison, 5 holy) is not the server `Element` enum, map it in P1/P2; Sharp Eyes raises magic crit too (P3 matters for mages). Open RE items (record as open, do not block): basic ranged shot reach; rope / ladder attack gate (melee entry 0x988760 gates 0x988a4f / 0x988b06 / 0x988d13 unidentified, ranged 0x98d9ea and magic 0x99d35a not read; profiles keep `attack_on_rope` = no); Shadow Meso, Assassinate, Shadow Partner mirror, Energy Charge / Berserk / Concentrate damage terms; Final Attack trigger; ally Heal amount (not in the client code read, likely server-side).

Done per class = its branch checklist in `bot-playstyles.md` passes as BotSim cases (one case per checklist line, any job and level from the BotSim factory), plus `BotFight` golden rows for its family (physical / ranged / magic test methods) and its `BotBuild` branch test.

### 4. Money: gear, scrolls, shops, potions
- Equip: score an item for the class (stats it uses, requirements, reqJob), wear upgrades from
  drops and shops.
- Scrolls: buy from the scroll shop / Inkwell for the worn gear; policy per risk (100% / 60% / 10%).
- Potions: every kind (flat, percentage, buff pills, cures) by best value per meso; already
  started in `BotShop`.
- Mastery books from the bookshop. Sell junk to NPCs. Inventory never fills up.
- Spending order: potions, ammo, gear, scrolls, books. NX cards picked up; cash shop later.

### Item value (used by phases 4 and 5)
One shared valuation, computed from the server's own data, never a hand-made list:
- Sold in a shop (scroll shop, Inkwell, bookshop, town shops): the shop price is the value; a bot sells under it. Every scroll in the scroll shop counts as valuable.
- Not sold anywhere: value from how rare it really is on this server = `drop_data` chance x the owner's multipliers in `MapleMap.dropItemsFromMonsterOnMap` (equips x3, scrolls x4, stars/bullets x4, mastery books x2, cards x6, etc x2 or off, arrows off, filtered items off; bosses lower) x drop rate, and how hard the dropping mobs are. The multipliers are read from one function shared with the drop code, not copied.
- Throwing stars and bullets are always valuable.
- Equips: on top of rarity, how far above average the roll is in the stats that matter for its class (claw: attack, then LUK; the rest ignored), and scrolled upgrades.
- Keep or sell: a bot keeps valuable items and sells the rest to an NPC (or leaves it). Scrolls first: one he can use on his own gear he uses; one he can't use but that is valuable he keeps to sell to players (asked, or in his Free Market shop).

### 5. Trade and haggling
- Trade through the real trade handler. Price floor and ceiling from shop prices, in code.
- Asked "got anything for me?": offers scrolls and equips that fit the asker's class and level.
- Accepts items it can use, or mesos. LLM does the talk; code holds the limits.

### 6. Living world
- Bot accounts and characters created by the system (names, looks, class, personality, notes).
- Director: who is online, where, doing what (town idle, shopping, training, travelling); logins
  and logouts over the day; some bots always near the towns and maps real players use.
- Off-screen bots are logged in but only estimated; full simulation starts when a real player
  enters or approaches their map.
- Server limits to lift when the population grows: channel capacity (100), autosave of every
  character, timer threads.
- Later: bot-to-bot chat and parties, Free Market shops, cash shop looks, party quests.

## Known server facts that shape the work
- All humans are gm 2; trade between gm 2 and a gm 0 bot is blocked today (`Trade.java:452`).
- Bots at gm 0 show in `@online` and rankings like players.
- `canWearEquipment` has no job check: the bot checks `reqJob` itself.
- Ranged attacks are silently dropped without matching ammo.
- 4th-job skills are capped by master level; most need mastery books.
