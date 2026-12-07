# Bots for every Explorer class: gap analysis (read-only research)

Scope: what `src/main/java/server/bot/` (branch `bot-companion`) can already do for Warrior / Magician / Bowman / Thief / Pirate, 1st-4th job, and what is missing. Evidence = file:line in this repo or Skill.wz/Character.wz (repo `wz/`). Size: S = hours, M = 1-2 days, L = several days / needs client RE. Nothing here was run; the server was not touched.

## 0. Bottom line

- The engine is melee-only by wiring, not by design. Physics, nav, farming, potions, shop, hit/avoid, regen, mob AI, timing (all weapon families) are class-free. Ranged/magic packet builders exist and round-trip but are called from nowhere.
- One character, one static singleton: `Bot.BOT_CHAR_ID = 53` (`Bot.java:63`), everything in `Bot` is `static` (`Bot.java:152`...). Another class = another character id + multi-bot (parked ticket 107) or a swap of the id.
- `BotBuild.spend` returns at once for any job but 100/110 (`BotBuild.java:52`), so every other class piles up AP/SP.
- Damage is client-computed and the server trusts it (autoban ceilings only: `AbstractDealDamageHandler.java:920-950`). So parity per class = reversing the v84 client formula for that class. Reversed so far: physical player->mob for warrior weapons (D2). Not reversed: magic damage, ranged/thief/pirate weapon multipliers, crit, element, summons, heal.
- The cheapest unlock order is: data/stat hooks (S) -> ranged+ammo (M) -> magic (M + L RE) -> party/buff engine (M) -> summons (M+RE) -> special skills and movement skills (L each).

## 1. Attack families: handlers and what the bot has

Wired today: `Bot.attack` (`Bot.java:845`) builds `BotPackets.closeRange` and feeds `CloseRangeDamageHandler` (`Bot.java:878`). Buffs go through `SpecialMoveHandler` with a bare `int,int,byte` packet (`Bot.java:781-795`, no position).

| family | server handler (evidence) | bot status | what is missing |
|---|---|---|---|
| Close range, plain | `CloseRangeDamageHandler` | done (Fighter) | skills must pass `BotFight.melee` (`BotFight.java:38`: has `hit`, no `ball`) and `damage>0`, `attackCount>0`, no statups, `hp==0` (`Bot.java:641-655`). No `weapon` node check (Skill.wz `weapon=43/44` for Spear/Pole Crusher, `=45/46` bow/xbow skills, `=47` claw, `=33` dagger, `=49` gun). No finisher/orb gating (Panic/Coma need Combo orbs, `CloseRangeDamageHandler.java:86,165` returns with no damage at 0 orbs). Passive Final Attack (1100002 etc, `hit`, `damage=105`, no ball) passes `attackEffect` and the unit test (`BotSkillsTest.java:140`) does not list it: likely a latent mis-cast once FA is learned (not seen live; Basher has not learned it yet). |
| Ranged | `RangedAttackHandler` | builder `BotPackets.ranged` (`BotPackets.java:58`) + head bytes pinned to 429 real rows (bot-client-formulas.md F2); never called | pick projectile, check ammo, build hits with `lines = max(bulletCount, attackCount)` (server cap `AbstractDealDamageHandler.java:944`), x2 lines under Shadow Partner (`RangedAttackHandler.java:144-146`, option byte 8 is already set `Bot.java:877`), ranged reach and facing, `rangedirection` byte for Hurricane/Pierce/Rapid Fire (`RangedAttackHandler.java:219-223`). Bot filter `BotFight.melee` excludes every `ball` skill, so no ranged skill is ever a candidate. |
| Magic | `MagicDamageHandler` | builder `BotPackets.magic` (adds the second 8-word block, `BotPackets.java:88-91`); never called | everything: candidates (mage skills carry `mad`, not `damage`, so `attackEffect` rejects them by accident: `e.getDamage()<=0`), MDamage client formula (section 3), magic reach (server allows 800k sq, `AbstractDealDamageHandler.java:229-231`), MP economy. `MagicDamageHandler.java:77-92` also runs MP Eater passive server-side (free). |
| Keydown / charged | same handlers; `charge` int read for Big Bang x3, Grenade, Corkscrew, Evan breaths, Poison Bomb (`AbstractDealDamageHandler.java:650`); extra int for Hurricane / Piercing / Rapid Fire (`:670`) | `BotPackets.charged` / `keyedRanged` already write those ints (`BotPackets.java:70-78`) | choice of charge value, hold time (Skill.wz `keydown`/`prepare` frames), per-line damage spread for Hurricane/Rapid Fire. Not decoded from the client. |
| Summons | `SummonDamageHandler` (client sends `SUMMON_ATTACK`; no server AI) | none | (a) cast with a position: `SpecialMoveHandler.java:135` only reads a position when 5 bytes remain, and `StatEffect.java:1133` creates a Summon only if `pos != null`; the bot packet has none, so no summon ever spawns. (b) `SUMMON_ATTACK` builder (layout `SummonDamageHandler.java:77-98`). (c) driver: range `lt/rb`, `attackAfter` per summon are in Skill.wz (e.g. 3111005 `summon/attack1/info`), the damage the client rolls is not reversed (server only caps: `SummonDamageHandler.java:129-158`). (d) summons must follow the owner (client sends MOVE_SUMMON). |
| Meso Explosion | `ChiefBandit.MESO_EXPLOSION` branch, `parseMesoExplosion` (`AbstractDealDamageHandler.java:660,1020-1050`) | no builder | own packet layout, needs mesos on the floor and their oids (`removeExplodedMesos`), formula per pile unknown. |
| Energy Charge (Marauder/Buc) | server: `handleEnergyChargeGain` per hit (`CloseRangeDamageHandler.java:~115`, `RangedAttackHandler.java:78`) | works free with close-range hits | client damage bonus when charged is a buff-array term (not reversed); only the server ceiling uses it (`:780-784`). |
| Combo orbs (Crusader/Hero) | server grants orbs in close-range handler | free | orb damage factor only in server ceiling; finisher selection needs orb count (`BuffStat.COMBO`). |
| Berserk, Dragon Roar HP cost | `Dragon Roar x=59` -> `hpR = -x/100` (`StatEffect.java:853-855`), cost applied in `applyTo` | skill would be picked as a normal attack; `attackEffect` checks only `hpCon` (`Bot.java:650`), so a 59% max-HP cost is not seen (HP line logic never prices it) | add `hpR` to the affordability check. Berserk is a passive buff on `BuffStat.BERSERK` (`Character.java:1878`), free. |
| Power Guard, Magic Guard, Meso Guard, Mana Reflection, Achilles, Stance | applied inside `TakeDamageHandler` (`:173,293-310`) | free, but `BotHit` damage and the potion HP line do not know them | Magic Guard moves damage to MP: the mage potion line must count MP drain (section 7). |
| MP Eater | `MagicDamageHandler.java:77-92`, passive | free once magic is wired | - |
| Heal (Cleric) | cast via SPECIAL_MOVE applies the party heal (`StatEffect.java:1019,1645`); a MAGIC attack with the same skill only damages undead (`AbstractDealDamageHandler.java:182,725`) | `attackEffect` rejects it (`getHp()>0`); `nextBuff` ignores it (no duration/statups) | party-heal trigger (section 5), heal-on-undead damage (unreversed). |
| Mystic Door | `SpecialMoveHandler.java:136-155`, needs `chr.canDoor()` and item 4006000 (`StatEffect.java:1026-1031`) | none | position packet, reagent stock, `DoorHandler` use (optional; a bot never needs to go through its own door). |
| Shadow Partner | `BuffStat.SHADOWPARTNER`, doubles lines/bullets server-side | `option` byte only (`Bot.java:877`) | double lines, 2nd half at 50% (`AbstractDealDamageHandler.java:915-921`). Needs item 4006001 per WZ `itemCon` (`StatEffect.java:1026`). |
| Teleport, Flash Jump, Haste, Dark Sight, Infinity | SPECIAL_MOVE buff; movement via MOVE_PLAYER commands | Haste/Booster/Nimble Feet feed physics speed/jump (`Bot.java:436-437`, `BotPhysics.java:285-288`) | see sections 4 and 5. |
| Pets | out of scope | - | - |

Class x attack families (WZ ids from `wz/Skill.wz/*.img.xml`; "builder" = packet code already in `BotPackets`):

| branch | basic attack | skill attacks | extra |
|---|---|---|---|
| Fighter/Crusader/Hero | close (swing/stab) | Power Strike, Slash Blast, Panic/Coma (finish), Shout, Rush(move), Brandish | Combo orbs, FA (passive), Berserk-none |
| Page/WK/Paladin | close | Charged Blow, Charge buffs (element + damage ceiling `:828-848`), Blast, Heaven's Hammer (cd 310) | Charge swap rules |
| Spearman/DK/DrK | close (stab/swing by weapon) | Crusher (weapon=43/44), Dragon Fury, Sacrifice (HP, `CloseRangeDamageHandler.java:~133`), Dragon Roar (59% HP) | Beholder summon, Berserk, Hyper Body |
| F/P, I/L Mage | close wand/staff swing | Magic Claw, Fire Arrow, Poison Breath, Explosion, Cold Beam, Thunder Bolt, Ice Strike, Thunder Spear, Element Composition, F/P Elquines/Ifrit summon, Paralyze, Chain Lightning, Meteor/Blizzard, Big Bang (keydown) | MP Eater, Infinity, Teleport, Mana Reflection |
| Cleric/Priest/Bishop | close | Holy Arrow, Shining Ray, Angel Ray, Genesis, Big Bang, Summon Dragon, Bahamut, Heal | Heal/Bless/Dispel/Holy Symbol/Resurrection/Mystic Door/Doom |
| Hunter/Ranger/Bowmaster | ranged bow | Arrow Blow, Double Shot, Power Knock-Back, Arrow Bomb, Inferno, Strafe, Arrow Rain, Hurricane (keydown), Dragon's Breath | Soul Arrow, Puppet, Silver Hawk, Phoenix, Sharp Eyes, Concentrate |
| Crossbowman/Sniper/Marksman | ranged xbow | Iron Arrow, Strafe, Blizzard, Arrow Eruption, Piercing Arrow (keydown), Snipe, Dragon's Breath | Golden Eagle, Frostprey, Sharp Eyes, Blind |
| Assassin/Hermit/NL | ranged claw | Lucky Seven (bulletCount 2), Drain, Avenger, Shadow Meso, Triple Throw, Ninja Storm, Shadow Stars (buff, 200 stars) | Haste, Dark Sight, Shadow Partner, Flash Jump, Meso Up |
| Bandit/CB/Shadower | close dagger | Double Stab, Savage Blow, Steal, Assaulter (move), Band of Thieves, Meso Explosion, Boomerang Step, Assassinate | Pickpocket, Meso Guard, Chakra, Shadow Shifter, Smokescreen, Taunt |
| Brawler/Marauder/Buccaneer | close knuckle | Flash Fist, Backspin, Double Uppercut, Corkscrew (keydown), Energy Blast, Energy Drain, Shockwave, Dragon Strike, Barrage (6 lines; server x2 ceiling per line j>3 `:900`), Demolition, Snatch, Energy Orb (ranged, `RangedAttackHandler.java:73`) | Energy Charge, Dash, Transformation, Speed Infusion, MP Recovery (HP->MP, `SpecialMoveHandler.java:108`), Oak Barrel |
| Gunslinger/Outlaw/Corsair | ranged gun | Double Shot, Burst Fire, Invisible Shot, Blank Shot, Recoil Shot, Grenade (keydown), Flamethrower / Ice Splitter (capsule), Homing Beacon, Bullseye, Rapid Fire (keydown), Aerial Strike, Battleship cannon/torpedo | Octopus/Gaviota/Wrath summons, Wings, Elemental Boost, Battleship |

## 2. Projectiles / ammo

Server rules (all in `RangedAttackHandler.handlePacket`, `:107-250`):

| rule | evidence | bot gap |
|---|---|---|
| Ammo is read from the first matching USE slot: star for CLAW, bullet for GUN, arrow for BOW/CROSSBOW (Magical Mitten takes both) | `:140-167` | bot has no ammo notion; equip/ammo selection never runs. If no projectile and no Soul Arrow/Shadow Claw/skills 11101004, 15111007, 14101006, 4111004, 13101005, the whole packet is silently dropped (no broadcast, no damage) | 
| `item.getQuantity() >= bulletCount` (bulletCount x2 with Shadow Partner) | `:143-147` | check before sending, else bot "attacks" with nothing happening |
| Star level gates: Hwabi/Balanced Fury need lvl 70, Crystal Ilbi lvl 50 | `:155` | pick by level |
| Bullet gate `level > (id % 10) * 20 + 9`; Blaze/Glaze capsule lvl 70 | `:159-166` | pick by level |
| Consumption `bulletCount` (or `bulletConsume` x SP) per attack, skipped under Soul Arrow, Shadow Claw (Shadow Stars) | `:183-196` | free (server does it) |
| Shadow Stars cast removes `bulletConsume` (200) stars from one stack | `StatEffect.java:1081-1105` | must hold a >=200 stack; skill is a buff with no `hit`: `nextBuff` would try it. |
| Soul Arrow (Bow 3101004 / Xbow 3201004): no arrow use, buff `time 30` | `:179` (+ `BuffStat.SOULARROW`) | free via `nextBuff` |
| Flamethrower / Ice Splitter `itemConsume` 2331000/2331001 (capsule) | no server code reads `itemConsume` (grep) | client gates on having it; bot should too, server does not charge it |
| Restock: stars/bullets are rechargeable, `Shop.recharge(Client, slot)` | `Shop.java:52-69,258` | `BotShop` only buys HP/MP potions from the return-town potion shop (`BotShop.java:29-50,240`); no arrow purchase, no star recharge, no weapon-store lookup |
| Reagents: Magic Rock 4006000 (Mystic Door, Doom), Summoning Rock 4006001 (Silver Hawk, Golden Eagle, Shadow Partner, Summon Dragon per WZ `itemCon`) | `StatEffect.java:1026-1031` | restock list + stock check before `nextBuff` |
| Meso cost: Shadow Meso `moneyCon` (`RangedAttackHandler.java:121-131`), Meso Guard, Pickpocket gain | | meso check |

Ranged gear selection needs the weapon + ammo equipped before the bot runs: `ITEM_MOVE`/equip is "missing" (BOT-COMPANION.md parity table), so ammo and weapon are owner-provided per character.

## 3. Damage formulas

In `bot-client-formulas.md` (v84 client, emulated or disassembled):

| item | where | state |
|---|---|---|
| mob->player physical + magic damage | A | done, EMU |
| mob->player dodge (phys / magic) | B | done, EMU |
| player ACC / EVA base per class (all Explorer branches incl. Brawler 51x, Gunslinger 52x) | C | done, DIS |
| player->mob physical hit chance | D | done, DIS (generic path) |
| player->mob magic hit: `acc = 5(INT/10 + LUK/10)`, `x = U(0.5p, 1.2p)` | D (0x7b6ee5, 0x7b5da8) | DIS only, not coded in `BotFight` |
| physical per-line damage, mastery, skill %, PDD, weapon mult for item types 30-44 | D2 | done, EMU, 400 cases 0 mismatches (`BotFight.damage`) |
| regen / fall / traps / knockback / mob AI / attack packet head (ranged rows) | E, 1, 2, F, F2, G, H | done |

Missing for parity (each is client RE, size L unless noted):

| missing | needed by | note |
|---|---|---|
| MDamage: player magic per-line damage (MAD, INT, spell `mastery` field, skill `mad` %, mob MDD, Element Amplification, element modifier) | all mages, Cleric Holy Arrow/Shining Ray/Angel Ray/Genesis, Heal on undead, Mage 4th Big Bang/Meteor/Blizzard | Skill.wz level data has `mad`, `mastery` (e.g. 2001005 Magic Claw `mastery=1`, Big Bang `mastery=5`). Server only has a ceiling formula (`AbstractDealDamageHandler.java:683-684`) |
| Magic accuracy coded | mages | formula known, not in `BotFight` (S) |
| Weapon multipliers for item types 33 (thief dagger), 45 bow, 46 xbow, 47 claw, 48 knuckle, 49 gun | all thief/bowman/pirate | D2 table stops at 30-44 (`BotFight.mult`, `BotFight.java:94-103`). Fallback today = community `WeaponType` (`client/inventory/WeaponType.java`: bow 3.4, xbow 3.6, claw 3.6, dagger thief 3.6 vs doc says type 33 = 4.0, knuckle 4.8, gun 3.6): unverified. Run the same Unicorn jump-table trick (0x7b52a6). S-M |
| Main/secondary stat per weapon: thieves claw/dagger use LUK main + (DEX+STR) (server `Character.java:804-806`); `BotFight.attacker` uses STR main for everything except bow/xbow/gun (`BotFight.java:84`) | Thief lines, also knuckle/gun check | confirm in client then fix (S) |
| Mastery skill map: `BotFight.masterySkills` knows only the warrior line (`BotFight.java:201-211`); needs Bow 3100000, Xbow 3200000, Claw 4100000, Dagger 4200000, Knuckle 5100001, Gun 5200000, plus 4th Bow Expert 3120005 / Marksman Boost 3220004 (`mastery=11`), and mage spell mastery | all others | data (S) |
| Crit: Critical Shot 3000001 (`prop=12 damage=105`), Critical Throw 4100001, Sharp Eyes 3121002/3221002, Assassinate `criticalDamage`, Shadower; Cosmic shows negative damage on crit (`AbstractDealDamageHandler.java:931-934`) | Bowman, Thief | "Fighter has no crit" noted in D2; crit path unreversed |
| Buff multiplier arrays / percent buffs in PDamage (WK Charge, Energy Charge, Combo, Berserk, Concentrate, Enrage, Shadow Partner halving) | many | D2 "Not modelled" |
| Element weakness / mob elemAttr / skill `elemAttr` (e.g. Fire Arrow `f`, Inferno `f`) modifier at 0x7b5444, 0x7b52f6, 0x7b54b4 | mage lines, Charge, Inferno, Blizzard | only "identity for physical" known |
| PDD-ignore skill list (compare chain 0x7b4a03) | e.g. fixed-damage skills | not enumerated |
| Final Attack: when the client fires it (prop %, weapon match, packet shape: same close/ranged packet with FA skill id; server code `AbstractDealDamageHandler.java:194-197` sets mobCount 15) | Fighter/Page/Spearman, Hunter/Xbow | not decoded |
| Fixed/percent-of-HP skills: Shadow Web (`monster.getHp()/(50-lv)`), Snipe (195000+rand), Shadow Meso (`moneyCon*10*1.5`), Meso Explosion, Body-count skills | thieves, Marksman | server-side only |
| Summon attack damage (client `pad`/`mad` of the summon) | all summoners | server cap `SummonDamageHandler.java:129-158` only |
| Heal amount and heal-on-undead | Cleric | server formula `AbstractDealDamageHandler.java:725-729` "still a bit wonky" |
| Ranged reach: which mobs a projectile hits, travel/range, facing | all ranged | server just allows 775 px (ranged +400k sq, `:229-231`); Afterimage bow/crossBow/gun do have `lt/rb` boxes (`wz/Character.wz/Afterimage/bow.img.xml`) but those are the swing flash, not projectile range |
| Truth data | | `logs/combat-truth.log` has 429 real RANGED rows of the owner's lvl-31 Crossbowman, Arrow Blow only (3001004). No MAGIC, thief or pirate rows. Extra owner play on those classes = free validation data |

## 4. Movement skills that change navigation

`BotNav` edge kinds: DROP, JUMP, ROPE, LADDER, PORTAL (`BotNav.java:35`); `BotBody` emits movement commands 0 (normal), 1 (jump), 14+15 (down-jump) only. Server accepts the others (`AbstractMovementPacketHandler.java:68-125`).

| skill | class | what it does | needed to unlock | note |
|---|---|---|---|---|
| Teleport 2101002 / 2201001 / 2301001 | F/P, I/L, Cleric 2nd job | SPECIAL_MOVE with target position, MOVE_PLAYER teleport elements (cmd 3 disappear / 4 appear) | new nav edge kind (range ~130-ish `range` field, `mpCon 60`), new SPECIAL_MOVE+movement packets | without it mages walk like warriors: acceptable for v1 (they have rope/jump), Teleport is optional speed. L |
| Flash Jump 4111006 | Hermit only in this Skill.wz (411) | cmd 6 movement | optional. M |
| Rush 1121006 / 1221007 / 1321003 | 4th warrior | cmd 9, attack+move | attack-with-movement; skip first. M |
| Assaulter 4211002, Assassinate 4221001 | Chief Bandit, Shadower | cmd 7 / 8 | same; skip first |
| Dash 5001005 | Pirate 1st job | buff `DASH`/`DASH2` statups (`StatEffect.java:745-750`) | buff only; movement burst is client key-driven (not modelled) |
| Wings 5201005 | Gunslinger | flight | skip |
| Recoil Shot 5201006 | Gunslinger | cmd 13 jump-back + shot | attack; skip first |
| Battleship 5221006 | Corsair | mount | skip (also excluded from `isMonsterRiding`? not filtered, see section 5) |
| Double Jump | none in v84 Explorers | - | confirmed absent from Skill.wz list of the 41 Explorer jobs |
| Speed/Jump buffs (Haste 4101004/4201003, Nimble Feet, Speed Infusion, Transformation) | thief/pirate/any | change speed/jump | already feed `BotPhysics.speedStat/jumpStat` (`Bot.java:436-437`); jump height changes `BotNav.MAX_JUMP_UP` assumptions: nav edges are computed at base jump (`BotNav.java:33`), bot may ignore the extra reach. S |

## 5. Buffs, party skills and special targeting

Engine today: `Bot.nextBuff` (`Bot.java:812`) = any learned skill with `duration>0` and statups, not monster-riding, not beginner-only, MP above potion line, recast when the buff is off. That already covers self-buffs for every class (Iron Body, Booster, Magic Guard, Meditation, Focus, Soul Arrow, Haste, Maple Warrior, ...). Party buffs are map-wide on this server.

| case | status | gap |
|---|---|---|
| Boosters, Rage, Power Guard, Magic Armor/Guard, Soul Arrow, Focus, Iron Body, Dragon Blood, Meditation, Spell Booster, Haste, Maple Warrior, Concentrate, Speed Infusion, Elemental/Charge buffs | self-buff path works | Charge buffs (WK) must match mob weakness (server ceiling `AbstractDealDamageHandler.java:828-848`); Spell Booster / Speed Infusion cost HP too (`hpCon` handled in `nextBuff` line 822) |
| Party buffs for allies: Hyper Body 1301007, Bless 2301004, Holy Symbol 2311003, Sharp Eyes, Haste, Rage, Speed Infusion, Maple Warrior, Meditation | server applies to party in `lt/rb` | bot only checks his own buff (`chr.hasBuffFromSourceid`); needs "ally in range lacks it" (owner/party list) so a Cleric/Spearman actually serves the owner and does not spam |
| Heal 2301002 | cast = party heal | no HP-threshold trigger over allies; `hp=10`% x level; cooldown none; MP economy |
| Dispel 2311001, Resurrection 2321006 (cooldown 3420 s), Hero's Will | cast = effect | trigger: ally has a debuff / is dead; Dispel is `prop 34` |
| Reagent buffs: Shadow Partner, Silver Hawk, Golden Eagle, Summon Dragon, Mystic Door, Doom | server consumes (`StatEffect.java:1026-1031`) | bot never checks/restocks 4006000/4006001; failed cast returns false and bot retries every 30 s (`Bot.java:793`) |
| Summon buffs (Puppet, Beholder, Hawk, Eagle, Phoenix, Frostprey, Elquines, Ifrit, Bahamut, Octopus, Gaviota) | no spawn without position | see section 1 |
| Must NOT be auto-cast although they match `nextBuff` | not filtered | Dark Sight 4001003 (cancelled by the first attack: `CloseRangeDamageHandler.java:~195`, `RangedAttackHandler.java:~210`, so it would loop cast/cancel), Oak Barrel 5101007 (morph 1002, no attack for a real client), Transformation / Super Transformation (ok to attack, but a choice), Battleship 5221006 (mount), Infinity (cooldown 600, drains MP, only when mobs pile), Meso Guard (consumes mesos, hits `TakeDamageHandler.java:293`), Shadow Stars needs star stack, Chakra (heal-over-time on use), Smokescreen (area, cooldown). Exclusion/priority list = data per class |
| 4th job skills only after a book | see section 6 | - |

## 6. Build data and job advancement in this server

### AP / SP builds

| piece | today | for other classes |
|---|---|---|
| AP rule | `BotBuild.nextAp(str,dex)` = STR unless DEX*4 < STR (`BotBuild.java:36-38`) | per class main/secondary (see below); needs classic (pre-Big Bang) guides; `BotBuild.java:22-23` records that ayumilove has none for Fighter, so sources must be found per class |
| SP order | static `{skillId, target}` tables, SWORD and AXE only (`BotBuild.java:24-31`) | one table per branch and per weapon; `nextSkill(levelOf, job, axe)` already stops at jobs the character cannot hold (`s[0]/10000 <= job`) |
| hook | `Character.levelUp` -> `BotBuild.spend` if client is a `BotClient` (`Character.java:6654-6656`) | `spend` returns for any job except 100/110 (`BotBuild.java:52`) |
| existing alternative | Ronan Lana autoassigner for AP, equip-aware, class tables for MAGICIAN / BOWMAN / GUNSLINGER / CROSSBOWMAN / THIEF / BRAWLER (`AssignAPProcessor.java:57-420`), reads an inbound packet and `USE_SERVER_AUTOASSIGNER` | possible AP shortcut (S) but not "classic guide" order |
| stale constants | `constants.skills.Warrior` has 3 old v83 ids (`BotBuild.java:18-21`); `Rogue.NIMBLE_BODY/KEEN_EYES` = 4001000/4001001 vs Skill.wz 4000000/4000001. Checked all 318 explorer constants vs Skill.wz: 7 mismatches (those 5 + Noblesse SPACESHIP/SPACE_DASH), so per-class skill constants are otherwise safe |
| Main stats (server `Character.calculateMaxBaseDamage` `:795-812` and AP unlocks) | Warrior STR/DEX, Mage INT/LUK, Bowman DEX/STR, Thief LUK/DEX(+STR), Pirate: Brawler STR/DEX, Gunslinger DEX/STR |

### Job advancement (how Cosmic does it)

| step | requirement | evidence | bot route |
|---|---|---|---|
| 1st job | level 10 (Magician 8) + first-job stat (STR 35 / INT 20 / DEX 25 / DEX 25 / DEX 20) unless `USE_AUTOASSIGN_STARTERS_AP: true` (it is, `config.yaml:230`) | `scripts/npc/1022000.js:126` (warrior), `1032001.js:126`, `1012100.js:125`, `1052001.js:127`, `1090000.js` (pirate), `AbstractPlayerInteraction.java:1160-1203` | no NPC talk in bot |
| 2nd job | level 30; quest items 4031008 -> trial NPC 1072000-1072005 (quest 100003-100005 ...) -> 4031012 back to the instructor; thieves 4031011 style, bowman dark marbles 4031013 x30 (`1072004.js:45`) | `1022000.js:52-62`, `scripts/npc/1072000.js` ... `1072008.js` | combat/travel quest, not in bot |
| 3rd job | level 70; two tests: clone fight (4031059 -> 4031057 necklace, `1022000.js:62-69`) + Holy Stone questions (4031058) at Tylus-style NPC 2020008-2020013; all SP spent (`2020008.js:95`) | `scripts/npc/2020008.js:56-110` | no |
| 4th job | level 120 + quest (6904 warrior, 6914 mage, 6924 bowman, 6934 thief, 6944 pirate) at NPC 2081100-2081500; gives 3-4 seeded skills at master level 10 | `scripts/npc/2081100.js:50-75`, `2081300.js:50-75`, `2081500.js:50-53` | no |
| Cygnus / Aran / Evan | Cygnus 1101001-1104xxx NPCs and quests `quest/20101-20408.js`; Aran `quest/21101-21401.js`, `npc/1202000.js`; Evan `quest/22100-22109.js` | grep `changeJobById` | not Explorer: out of scope here, all quest-driven |
| Player command? | none for players. GM2 `!job <id> [name]` (`client/command/commands/gm2/JobCommand.java:36-62`) calls `Character.changeJob` directly: gives SP (+3 at 2nd/4th..., `Character.java:1188-1199`), AP (+5), HP/MP, slots, runs `setMasteries`, **no level check, no quest, no weapon**. `!maxskill`, `!sp`, `!ap`, `!level` also exist (gm2). Every character is GM (CLAUDE.md), so the owner can set any bot character's job in one line |
| `Job.getById` | all ids (Explorers 100-522, Cygnus, Aran, Evan) | `JobCommand.java:52-60` |

### 4th-job skill gating (important)

`AssignSPProcessor.java:91`: for a skill where `Skill.isFourthJob()` (skill's job id % 10 == 2, `Skill.java:61`) the SP cap is the character's master level, not `maxLevel`. Master level is 0 until set:

- `Character.setMasteries(jobId)` (`Character.java:1042-1125`) seeds only three or four skills per 4th job at master level `min(10,max)`: Hero Achilles/Monster Magnet/Brandish; Paladin Achilles/Magnet/Blast; DrK Beholder/Achilles/Magnet; F/P, I/L, Bishop Big Bang/Mana Reflection (Paralyze, Chain Lightning, Holy Shield); Bowmaster Bow Expert/Hamstring/Sharp Eyes; Marksman Boost/Blind/Sharp Eyes; NL Shadow Stars/Shifter/Venomous Star; Shadower Shifter/Venomous Stab/Boomerang; Bucc Barrage/Energy Orb/Speed Infusion/Dragon Strike; Corsair Elemental Boost/Bullseye/Wrath/Rapid Fire. The 4th-job NPCs (`2081100.js:65-75` etc.) teach the same.
- Everything else at the 4th job (Maple Warrior, Power Stance, Guardian, Rush, Enrage, Advanced Combo, Infinity, Big Bang for non-seeded jobs, Elquines/Ifrit/Bahamut summons, Hero's Will, Shadow Partner at 3rd job is fine) needs a skill/mastery book: `SkillBookHandler.java:40-110` (book `info/skill`, `reqSkillLevel`, `masterLevel`, success rate). Books are sold only by Sly in Leafre, shop 2080001 (`MasteryShopCommand.java:34-36`, gm2 `!masteryshop`), or drop. No bot code opens shops by NPC, buys or reads books. Also Hero's Will has no book in Item.wz (comment `Character.java:1105-1110`, Evan) so it may be unlearnable.
- 1st-3rd job skills are not gated: SP up to `maxLevel`.

## 7. Per-class playstyle rules data cannot decide

| rule | classes | note |
|---|---|---|
| Spacing: stay at distance, face the mob, keep platform line of sight; ranged reach from `BotFight.weapon` swing box is wrong for ranged (default `{-60,-40,-10,0}`, `BotFight.java:~255`; `Bot.fight` closes in by `-weapon[1]-20`, `Bot.java:~725`) | Bowman, Gunslinger, Thief claw, mages | new "engage range" per attack; data is skill `range`/`lt rb` for skills, screen-ish for basics |
| Kiting / backing off from touch mobs after a cast; mobs hit the bot on contact (`BotHit`), glass-cannon HP | mages, archers, thieves | behavior constants |
| Mage MP economy: MP line = next cast (`BotPotion.mpLine`), MP potions bought per use split; Magic Guard shifts damage to MP so the HP line must count `BuffStat.MAGIC_GUARD` percentage (`TakeDamageHandler.java:294-296`); Meditation/Infinity timing; basic attack with wand when MP is out (`mpCon` too high), MP Eater passive | mages | extend `BotPotion` per class floors (`OTHER_FLOOR=55`) |
| Cleric: heal party when any member < threshold, Bless/Holy Symbol upkeep on owner, Resurrection on dead owner, Dispel on debuff, hold position near owner, attack only undead with Heal/Holy Arrow when idle | Cleric line | data-light, trigger-heavy |
| Spearman/DK: Dragon Roar only with HP above ~59% + potion; Sacrifice HP cost (`x=20`); Beholder upkeep; Hyper Body for party | DK | needs `hpR` cost in affordability |
| Crusader/Hero: build Combo orbs with normal hits, use finishers at max orbs | Crusader line | orb-aware selection |
| WK/Paladin: pick the Charge element that matches the mob's weakness (`Mob.wz` elemAttr) before Charged Blow / Blast | WK/Paladin | needs mob element read + buff swap |
| Thief: Haste upkeep, Dark Sight not as a combat buff, star/claw stock, Shadow Partner reagent, Meso Guard only with mesos, Pickpocket only for mesos, never Boomerang Step into crowd; Venomous skills | thief lines | exclusion list |
| Pirate: Energy Charge fill before burst skills, Dash/Transformation as choices, Infusion HP cost, gun spacing, Wings/Dash not as nav | pirate lines | |
| Ranged: pick targets in a line, Strafe/Hurricane burst on groups, Power Knock-Back to protect HP, Arrow Rain vs groups, Puppet placement | archers | |
| Aggro management (Puppet, Taunt) and boss-aware skills | any | out of scope |
| Resource trips: ammo / reagent / potion; ammo shop is a different NPC from the potion shop | ranged, summoners | extend `BotShop` |

## 8. Proposed engine grouping and order

Ordered by "branches unlocked per unit of work". Branch counts are the 3 Explorer branches per job line unless stated.

| # | engine feature | content | unlocks | size |
|---|---|---|---|---|
| 1 | **Per-class data hooks** (class profile table, not new code paths): job-gated `BotBuild` tables (AP + SP per branch), `BotFight.masterySkills` for all weapons, `attacker()` main/sec stat by weapon (LUK for claw/dagger), potion floor per class, `weapon` node check in `attackEffect`, passive/`skillType` filter (FA, mastery), `hpR` in affordability, exclusion list in `nextBuff` (Dark Sight, Oak Barrel, Battleship, Infinity, Shadow Stars/reagent checks), stock `BOT_CHAR_ID` -> per-class id | needs classic AP/SP guide per class | prerequisite for all; alone it gives **all melee classes** (Page/WK/Paladin, Spearman/DK/DrK, Bandit/CB/Shadower with dagger, Brawler/Marauder/Buccaneer) 1st-4th, once multiplier/stat for dagger/knuckle is confirmed | S-M |
| 2 | Client RE small batch: weapon mult types 33, 45-49 and thief/pirate main stat, crit presence (run existing emulation harness) | D2 follow-up | makes #1's thief/pirate melee faithful; prerequisite for #3 | S-M |
| 3 | **Ranged + ammo**: wire `BotPackets.ranged` in `Bot.attack` (candidates from skills with `ball`/`bulletCount`, lines = bulletCount, SP doubling), ammo choice by server rules, ammo in affordability, ranged engage range/facing, `BotShop` ammo buy / `Shop.recharge`, equip arrows | RangedAttackHandler rules (section 2) | Hunter / Crossbowman 1st-4th, Assassin line (claw), Gunslinger line, Pirate Brawler Energy Orb; plus Thief 1st job Lucky Seven; = 4 branches x3 jobs (+ Beginner Magic?) | M (+ ranged reach RE: S-M) |
| 4 | **Magic**: wire `BotPackets.magic`, candidate selection by `mad`, MDamage reverse (L), magic accuracy, MP economy, mage spacing, optional Teleport | section 3 / 7 | F/P, I/L, Cleric lines attack (3 branches x 3 jobs) | M + L |
| 5 | **Party/buff engine**: ally-aware casting (owner/party lacks buff), Heal/Dispel/Resurrection triggers, reagent restock (4006000/4006001), position-carrying SPECIAL_MOVE builder | section 5 | Cleric support, Hyper Body, Bless, Holy Symbol, Sharp Eyes, Maple Warrior for the owner; reagent buffs | M |
| 6 | **Summons**: cast with position, SUMMON_ATTACK builder, driver from Skill.wz `attack1/info` range / `attackAfter`, damage RE | section 1 | Puppet, Hawk, Eagle, Phoenix, Frostprey, Elquines, Ifrit, Bahamut, Summon Dragon, Octopus, Gaviota, Beholder | M + L RE |
| 7 | **Keydown / special packets**: Big Bang, Hurricane, Piercing, Rapid Fire, Grenade, Corkscrew (charge values and per-line spread), Meso Explosion builder + meso oids, Final Attack follow-up, Energy Charge aware selection, Combo orb aware selection | section 1 | 4th-job signature skills (Bowmaster, Marksman, Corsair, 3 archmages, Bucc, Night Lord/Shadower mesos), FA for all Warriors/Hunter | L (each skill is small, the RE is the cost) |
| 8 | **Movement skills**: Teleport, Flash Jump, Rush/Assaulter/Assassinate edges + cmd 3/4/6/7/8/9 | section 4 | speed/believability, not capability | L |
| 9 | **Multi-bot + character provisioning**: `Bot` singleton -> instances (ticket 107), per-class character, job set via `!job <id>`, `!maxskill`/mastery books for 4th job (bot cannot read books or open NPC shops today) | section 6 | several classes at once | M-L |

Minimum viable "all 5 branches fight sensibly at 1st-3rd job": items 1, 2, 3, 4 (with 4's MDamage RE). 4th-job signature skills and summons are the long tail (items 6-8). Support (Cleric/Hyper Body/Bless) is item 5.

## 9. Risks / things to verify before coding

- Final Attack passes `Bot.attackEffect` (see table 1): add a passive filter (`skillType=3`, or "no `action`/`prepare`, `prop` field") and a unit test row; verify in `[bot] skill:` log once Basher learns FA.
- `BotFight.melee` classifies Magic Claw/Explosion/Poison Mist/Ice Strike (`hit`, no `ball`) as melee; they are only excluded because their `damage` is 0 (mages use `mad`). Wiring magic must replace this check, not stack on it.
- Per-class SP constants: only 7 mismatches between `constants.skills` and Skill.wz, none in the damage classes besides Warrior (already worked around).
- `AbstractDealDamageHandler` ceilings (autoban `DAMAGE_HACK`, `:920-950`) use server formulas; a bot rolling client-true damage may exceed `calcDmgMax` for classes whose server formula is sloppy (Heal "wonky", summons, magic ceiling): check combat-truth rows per class before long unattended runs.
- Skill.wz here has v84 shape (ids differ from v83 in places, e.g. Rush 1121006, Power Stance 1121002, Aran not listed here): always read ids from `wz/Skill.wz`, not from memory.
