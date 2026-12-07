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

## Owner decisions

- `@jobadvance` is free.
- Every bot starts at level 1 as a beginner and really levels up (Maple Island, first job, onward). No created-at-level characters.
- Bots are normal players (gm 0): shown in `@online` and rankings; trading with the gm 2 humans is allowed for them.
- Anyone who asks can instruct a bot (follow, farm here, go to a map).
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
- Spawn several: `!bot on <name>` per bot; each is its own character, created at level 1 (beginner play: Maple Island, leave by ship, first job via `@jobadvance`).
- Party behaviour: accept invites, follow the leader's map changes, share the map without
  fighting over the same mob, no stealing another player's drops.
- Measure the cost of one fully simulated bot on the owner's PC (answers "how many can I run").

### 2. `@jobadvance`
- Player command, also used by bots. Checks level and current job; Explorers only
  (1st at 10, mage 8; 2nd at 30 with a branch choice; 3rd at 70; 4th at 120).
- Cygnus, Aran and Evan stay quest-driven (confirmed in research): the command says so.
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
