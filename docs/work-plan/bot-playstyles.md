# Bot playstyles (GMS v84 Explorer branches)

How to read:
- Every table is `| param | careful | aggressive | lazy | unit | kind | source |`; a param is one `BotStyle` field (snake_case = camelCase), one value per cell, same meaning in every branch.
- Each `## <Branch>` section is self-contained (one agent owns one section) and lists only rows that differ from `## Defaults` or exist only there; unlisted params take the Defaults value, unlisted skill lists mean `none`, unlisted counts/px/rates mean 0.
- `kind`: `fact` = game/server fact (Skill.wz field, server code path, client finding, owner rule); `habit` = player habit, owner corrects by watching. Skill choice for damage is the engine's (DPS + 10% roll, BotFight.pick); this file never ranks attack skills.
- Suffix `_jN` = row applies from job tier N on (j0 beginner, j1 1st job lv10, j2 2nd lv30, j3 3rd lv70, j4 4th lv120). Skill lists are `skill:<id>,<id>` (ids from `wz/Skill.wz/<job>.img.xml`, names from `wz/String.wz/Skill.img.xml`). WZ `time`/`cooltime` are seconds; `lt`/`rb` are px offsets (negative x = in front).
- Types: careful = safe, early upkeep, restocks early; aggressive = close, low HP line, long grind; lazy = reacts late, idles/breaks more, skips optional buffs.

## Params

Spacing and position
- engage_max_frac: he starts attacking when the target is within this fraction of the chosen attack's horizontal reach (skill lt/rb or `range`, weapon box, else `ranged_reach_cap_px`); rate 0..1
- engage_min_px: closest he lets a touching mob get before backing off (0 = never kites); px
- backstep_after_attack: chance per attack that he walks back to `engage_min_px` when a mob is closer; rate
- ledge_snipe_rate: share of platform visits where he stands at a platform edge or on a platform above the mobs where walking mobs cannot reach him; rate
- ledge_min_height_px: vertical gap above the mobs' platform that counts as unreachable; px
- ledge_edge_margin_px: distance from the platform edge where he stands while sniping; px
- jump_attack_rate: share of attacks launched while airborne (jump-shot / jump-slash) instead of standing; rate
- jump_attack_if_target_above_px: use a jump attack when the target is at least this far above him (must be below `jump_apex_px`); px
- jump_apex_px: highest rise of a plain jump; px
- rope_jump_attack_rate: after leaving a rope/ladder by a jump he attacks in the air at a mob in reach with this chance; rate
- attack_on_rope: whether he may attack while on a rope/ladder; yes/no
- rope_attack_rate: chance per rope visit that he attacks from the rope when a mob is in reach (only if `attack_on_rope`); rate
- gather_mobs_count: before an area attack he pulls mobs together until this many are in reach (0 = never gathers); count
- gather_wait_ms: longest wait while gathering; ms
- kill_steal: attacks mobs another player is fighting; yes/no
- ranged_reach_cap_px: farthest target the server accepts for a ranged/magic attack; px

Party and buffs
- party_role: dps / support / buffer; text
- party_stay_px: how far from the party leader or healer he stays; px
- party_buff_reach_x_px / party_buff_reach_y_px: half-width / half-height of the box where party buffs and heals reach an ally; px
- party_buff_ally_check: casts a party buff when an ally in the box lacks it, not only when he lacks it; yes/no
- party_buffs_jN: skills cast on the party (self + allies in the box); skill list
- buff_recast_margin_s: recasts a buff this many seconds before it ends (0 = after it ended); s
- optional_buffs_jN: buffs he casts only by choice (morphs, mesos...), never forced; skill list
- summon_upkeep_jN: summons he renews when they expire; skill list
- never_cast: skills the engine must not auto-cast although they match the buff filter; skill list

HP/MP risk and restock
- engine_hp_floor_pct: floor of the engine HP line (BotPotion), the line he drinks at; %
- hp_line_offset_pct: added to the engine HP line (negative = drinks later); %
- mp_reserve_casts: extra casts of his planned attack kept as MP above the engine MP line; count
- potion_react_ms: extra reaction delay on top of the engine's 0.5-1 s between drinks; ms
- hp_cost_margin_pct: extra HP% above the HP line that must remain after paying an HP-cost skill; %
- self_heal_skill_jN: skill he uses on himself instead of a potion when HP is low; skill list
- self_heal_skill_hp_pct: HP% under which he uses `self_heal_skill_jN`; %
- mp_refill_skill_jN: skill that refills MP from HP; skill list
- mp_refill_min_hp_pct: HP% he must have to use `mp_refill_skill_jN`; %
- restock_at_hp_potions / restock_at_mp_potions: potion run starts when this many (or fewer) are left (0 = only when out); count
- restock_at_ammo: arrows/bolts/stars/bullets left that start a restock run; count
- restock_at_reagent: Summoning Rocks (4006000/4006001) left that start a restock; count
- recharge_stars_instead_of_buy: recharges used star stacks at the shop instead of buying new ones; yes/no
- meso_guard_min_mesos: mesos he must hold before casting Meso Guard (it burns mesos on hits); mesos
- basic_attack_when_skill_usable: a basic attack is chosen while an attack skill is usable and payable (MP covers it, or MP potions refill it); yes/no
- basic_attack_when_no_skill: basic attack when no attack skill is learned/usable yet (beginner, fresh 1st job); yes/no
- basic_attack_when_broke: basic attack when MP is out, no MP potions and mesos cannot buy one: he farms mesos with basic attacks until he can restock; yes/no
- restock_when_out_of_mp: out of MP and MP potions (but able to pay) means a restock run, not basic attacks; yes/no

Situation -> non-damage skill
- travel_skill_jN: speed/teleport skill used on a long walk leg; skill list
- travel_skill_min_leg_px: shortest walk leg for which he casts `travel_skill_jN`; px
- cross_pack_skill_jN: skill cast to walk through a mob pack without fighting (travel legs only, never while farming); skill list
- cross_pack_min_mobs: mobs on the route that trigger `cross_pack_skill_jN`; count
- attack_from_dark_sight: attacks while Dark Sight is up; yes/no
- escape_skill_jN: skill that gets him away from or off a touching mob; skill list
- escape_trigger_px: a mob this close (x) triggers `escape_skill_jN`; px
- escape_after_attack_rate: chance per attack that he follows it with `escape_skill_jN` (hit and run); rate
- teleport_dist_px: farthest single Teleport hop; px
- debuff_skill_jN: skill that weakens a mob group before/while fighting it; skill list
- debuff_min_mobs: mobs in the skill's box that trigger it; count
- gather_skill_jN: skill that pulls mobs to him; skill list
- burst_buff_skill_jN: cooldown buff cast when mobs pile up; skill list
- burst_buff_min_mobs: mobs in reach that trigger `burst_buff_skill_jN`; count
- puppet_skill_jN: Puppet (decoy) skill; skill list
- puppet_min_mobs: mobs on the platform that trigger a Puppet; count
- puppet_offset_px: where he drops the Puppet, toward the mobs' side; px
- charge_by_element_sword / charge_by_element_bw: Charge skill by mob weak element, order fire, ice, lightning, holy (holy only from j4); skill list
- charge_swap_min_weak_share: share of mobs on the platform weak to an element that makes him swap Charge; rate
- dragon_roar_min_hp_pct: HP% he must have to use Dragon Roar; %
- heal_skill_jN / dispel_skill_jN / resurrect_skill_jN: Heal, Dispel, Resurrection; skill list
- heal_party_hp_pct: Heal when any ally in the box (or he) is under this HP%; %
- heal_min_members_below: members under `heal_party_hp_pct` that trigger Heal; count
- heal_min_gap_ms: shortest time between two Heals; ms
- dispel_react_ms / resurrect_react_ms: delay between seeing a debuffed/dead ally and casting; ms
- support_first: casts heal/buffs before any attack when needed; yes/no

Grind intensity
- dwell_ms: longest stay on a platform whose mobs keep respawning (engine default 60000); ms
- idle_chance: chance after clearing a platform that he stands about (engine default 0.08); rate
- idle_ms: length of that stand-about (engine default 3000); ms
- break_every_min / break_len_min: a longer rest (stands still on a safe platform) every N minutes of grind, lasting M; min

## Defaults

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.95 | 0.9 | rate | habit | habit |
| engage_min_px | 0 | 0 | 0 | px | habit | habit |
| backstep_after_attack | 0 | 0 | 0 | rate | habit | habit |
| ledge_snipe_rate | 0 | 0 | 0 | rate | habit | habit |
| ledge_min_height_px | 100 | 60 | 80 | px | habit | habit |
| ledge_edge_margin_px | 30 | 50 | 40 | px | habit | habit |
| jump_attack_rate | 0.10 | 0.25 | 0.05 | rate | habit | habit |
| jump_attack_if_target_above_px | 40 | 25 | 50 | px | habit | habit |
| jump_apex_px | 77 | 77 | 77 | px | fact | src/main/java/server/bot/BotNav.java:34 (jumpSpeed^2 / 2 gravity) |
| rope_jump_attack_rate | 0.3 | 0.6 | 0.1 | rate | habit | habit |
| attack_on_rope | no | no | no | yes/no | habit | unconfirmed: v84 image, no gate in the attack entry 0x98b520..0x98bd8d; melee entry 0x988760 has 3 unidentified gates (0x988a4f, 0x988b06, 0x988d13); ranged 0x98d9ea / magic 0x99d35a not read. Keep `no` until a real rope attack is recorded |
| rope_attack_rate | 0 | 0 | 0 | rate | habit | as attack_on_rope |
| gather_mobs_count | 0 | 0 | 0 | count | habit | habit |
| gather_wait_ms | 0 | 0 | 0 | ms | habit | habit |
| kill_steal | no | no | no | yes/no | fact | BOT-WORLD-PLAN.md Owner decisions (never kill-steals) |
| ranged_reach_cap_px | 775 | 775 | 775 | px | fact | AbstractDealDamageHandler.java:229-231 (200000 + 400000 squared) |
| party_role | dps | dps | dps | text | habit | habit |
| party_stay_px | 300 | 600 | 450 | px | habit | habit |
| party_buff_reach_x_px | 300 | 300 | 300 | px | fact | Skill.wz/130.img.xml 1301007 lt=-300 rb=300 (same for Bless, Holy Symbol, Haste, Meditation, Rage) |
| party_buff_reach_y_px | 200 | 200 | 200 | px | fact | Skill.wz/130.img.xml 1301007 lt=-200 rb=200 |
| party_buff_ally_check | yes | yes | no | yes/no | habit | habit |
| buff_recast_margin_s | 20 | 5 | 0 | s | habit | habit |
| engine_hp_floor_pct | 55 | 55 | 55 | % | fact | BotPotion.java:13,23 (warriors 40: BotPotion.java:12) |
| hp_line_offset_pct | 5 | -5 | 0 | % | habit | habit |
| mp_reserve_casts | 1 | 0 | 0 | count | habit | habit |
| potion_react_ms | 0 | 0 | 600 | ms | habit | habit |
| hp_cost_margin_pct | 15 | 0 | 8 | % | habit | Skill.wz hpCon: 1001005 16, 1111005 25, 1311003 30, 2111005 30, 5121009 40 |
| self_heal_skill_hp_pct | 45 | 35 | 50 | % | fact | String.wz/Skill.img.xml 4211001 Chakra "Only works when the HP is less than 50%" (cap 50) |
| mp_refill_min_hp_pct | 80 | 60 | 70 | % | habit | habit |
| restock_at_hp_potions | 30 | 5 | 0 | count | habit | habit |
| restock_at_mp_potions | 20 | 5 | 0 | count | habit | habit |
| restock_at_ammo | 0 | 0 | 0 | count | habit | habit |
| restock_at_reagent | 0 | 0 | 0 | count | habit | habit |
| basic_attack_when_skill_usable | no | no | no | yes/no | fact | owner rule (BotFight.pick enforces) |
| basic_attack_when_no_skill | yes | yes | yes | yes/no | fact | owner rule |
| basic_attack_when_broke | yes | yes | yes | yes/no | fact | owner rule |
| restock_when_out_of_mp | yes | yes | yes | yes/no | fact | owner rule |
| dwell_ms | 60000 | 90000 | 30000 | ms | habit | habit; engine default BotFarm.java:33 |
| idle_chance | 0.08 | 0.03 | 0.25 | rate | habit | habit; engine default BotFarm.java:27 |
| idle_ms | 3000 | 2000 | 8000 | ms | habit | habit; engine default BotFarm.java:28 |
| break_every_min | 120 | 240 | 45 | min | habit | habit |
| break_len_min | 5 | 2 | 10 | min | habit | habit |

## Beginner (job 0, lv 1-9; also lv 10+ before the 1st job)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| travel_skill_j0 | skill:1002 | skill:1002 | none | skill | fact | Skill.wz/000.img.xml 0001002 Nimble Feet mpCon=10 speed=20 cooltime=60 |
| travel_skill_min_leg_px | 500 | 300 | 800 | px | habit | habit |
| self_heal_skill_j0 | skill:1001 | skill:1001 | none | skill | fact | Skill.wz/000.img.xml 0001001 Recovery mpCon=15 time=30 cooltime=120 |
| engage_max_frac | 0.85 | 0.95 | 0.9 | rate | habit | habit (basic attack, weapon box BotFight.weapon) |
| restock_at_hp_potions | 5 | 0 | 0 | count | habit | habit |

### done checklist
- Beginner lv 1-9, hunt on Maple Island: only basic attacks (no attack skill exists); never casts skills with id/10000 == 0 after the 1st job except 1002 (`Bot.beginnerOnly`).
- Walk leg >= `travel_skill_min_leg_px`: Nimble Feet cast once per cooldown (60 s).
- HP < `self_heal_skill_hp_pct`: Recovery (1001) cast before a potion when off cooldown.

## Fighter (110 Fighter j2, 111 Crusader j3, 112 Hero j4; also 1st job Warrior)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engine_hp_floor_pct | 40 | 40 | 40 | % | fact | BotPotion.java:12,23 |
| engage_max_frac | 0.9 | 0.95 | 0.9 | rate | habit | reach anchors Skill.wz 1001005 range=150; 1111005 range=150; 1121008 lt=-150,-110 rb=-10,0; 1111008 lt=-200,-150 rb=200,150 |
| jump_attack_rate | 0.10 | 0.30 | 0.05 | rate | habit | habit |
| gather_mobs_count | 3 | 5 | 2 | count | habit | habit (Slash Blast 1001005 mobCount=6) |
| gather_wait_ms | 1200 | 600 | 300 | ms | habit | habit |
| party_buffs_j2 | skill:1101006 | skill:1101006 | none | skill | fact | Skill.wz/110.img.xml 1101006 Rage lt=-300,-200 rb=300,200 time=160 mpCon=20 |
| party_buffs_j4 | skill:1121000 | skill:1121000 | skill:1121000 | skill | fact | Skill.wz/112.img.xml 1121000 Maple Warrior lt=-400,-300 rb=400,300 time=900 |
| gather_skill_j4 | skill:1121001 | skill:1121001 | none | skill | fact | Skill.wz/112.img.xml 1121001 Monster Magnet range=450 mobCount=7; seeded at master 10 by Character.setMasteries |
| debuff_skill_j3 | skill:1111007 | skill:1111007 | none | skill | fact | Skill.wz/111.img.xml 1111007 Armor Crash lt=-220,-120 rb=220,120 mobCount=6 prop=100 |
| debuff_min_mobs | 4 | 3 | 6 | count | habit | habit |
| restock_at_hp_potions | 40 | 8 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Warrior_Guide (warriors spend more on HP potions) |

### done checklist
- Fighter lv 35, hunt: never starts a swing farther than `engage_max_frac` x the chosen skill's reach; HP line never below 40% (+offset).
- Fighter lv 35: a Slash Blast/area swing is preceded by a wait of at most `gather_wait_ms` until `gather_mobs_count` mobs are in reach.
- Fighter lv 120: casts Monster Magnet only when no mob is in reach and >= 1 is within 450 px; Maple Warrior up on login.
- Jump off a rope next to a mob: swings in the air about `rope_jump_attack_rate` of the time.

## Page (120 Page j2, 121 White Knight j3, 122 Paladin j4; also 1st job Warrior)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engine_hp_floor_pct | 40 | 40 | 40 | % | fact | BotPotion.java:12,23 |
| engage_max_frac | 0.9 | 0.95 | 0.9 | rate | habit | reach anchors Skill.wz 1211002 range=150; 1211009 lt=-220,-120 rb=220,120; 1221011 lt=-400,-350 rb=400,250 |
| jump_attack_rate | 0.10 | 0.30 | 0.05 | rate | habit | habit |
| gather_mobs_count | 3 | 4 | 2 | count | habit | habit (Charged Blow 1211002 mobCount=6) |
| gather_wait_ms | 1200 | 600 | 300 | ms | habit | habit |
| charge_by_element_sword | skill:1211003,1211005,1211007,1221003 | skill:1211003,1211005,1211007,1221003 | skill:1211003,1211005,1211007,1221003 | skill | fact | Skill.wz/121.img.xml 1211003 Fire, 1211005 Ice, 1211007 Thunder; 122.img.xml 1221003 Holy; element ceiling AbstractDealDamageHandler.java:828-848 |
| charge_by_element_bw | skill:1211004,1211006,1211008,1221004 | skill:1211004,1211006,1211008,1221004 | skill:1211004,1211006,1211008,1221004 | skill | fact | Skill.wz/121.img.xml 1211004 Flame, 1211006 Blizzard, 1211008 Lightning; 122.img.xml 1221004 Divine |
| charge_swap_min_weak_share | 0.6 | 0.4 | 0.8 | rate | habit | habit (weak element from Mob.wz elemAttr) |
| debuff_skill_j2 | skill:1201006 | none | none | skill | fact | Skill.wz/120.img.xml 1201006 Threaten lt=-300,-200 rb=300,200 mobCount=6 time=120 |
| debuff_min_mobs | 4 | 3 | 6 | count | habit | habit |
| gather_skill_j4 | skill:1221001 | skill:1221001 | none | skill | fact | Skill.wz/122.img.xml 1221001 Monster Magnet range=450 mobCount=7 |
| party_buffs_j4 | skill:1221000 | skill:1221000 | skill:1221000 | skill | fact | Skill.wz/122.img.xml 1221000 Maple Warrior time=900 |
| restock_at_hp_potions | 40 | 8 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Warrior_Guide |

### done checklist
- Page lv 55 with Fire/Ice/Thunder Charge, mobs on platform weak to fire: Charge swaps to the matching element once `charge_swap_min_weak_share` of mobs are weak; no swap flapping within one platform.
- Page lv 120: Holy Charge only chosen for undead/holy-weak groups; Monster Magnet as in Fighter.
- HP line >= 40% (+offset); no kill-steal on a real player's map.

## Spearman (130 Spearman j2, 131 Dragon Knight j3, 132 Dark Knight j4; also 1st job Warrior)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| party_role | buffer | buffer | dps | text | habit | https://en.wikibooks.org/wiki/MapleStory/Warrior_Guide (Hyper Body) |
| engine_hp_floor_pct | 40 | 40 | 40 | % | fact | BotPotion.java:12,23 |
| engage_max_frac | 0.9 | 0.95 | 0.9 | rate | habit | reach anchors Skill.wz 1311001 lt=-150,-70 rb=-16,0; 1311006 lt=-400,-350 rb=400,250 |
| party_stay_px | 200 | 280 | 280 | px | fact | stays inside Hyper Body box 300x200 (Skill.wz/130.img.xml 1301007 lt=-300,-200 rb=300,200) |
| party_buffs_j2 | skill:1301007,1301006 | skill:1301007,1301006 | skill:1301007 | skill | fact | Skill.wz/130.img.xml 1301007 Hyper Body mpCon=60 time=300; 1301006 Iron Will time=300 |
| buff_recast_margin_s | 40 | 10 | 0 | s | habit | habit (Hyper Body time=300) |
| party_buff_ally_check | yes | yes | yes | yes/no | habit | habit |
| dragon_roar_min_hp_pct | 65 | 55 | 60 | % | habit | research-explorer-classes.md:179 (~59%); Skill.wz/131.img.xml 1311006 x=30 |
| hp_cost_margin_pct | 20 | 5 | 10 | % | habit | Skill.wz/131.img.xml 1311003 hpCon=30 |
| gather_mobs_count | 3 | 5 | 2 | count | habit | habit (Spear Crusher 1311001 mobCount=3; Dragon Fury mobCount=6) |
| gather_wait_ms | 1200 | 600 | 300 | ms | habit | habit |
| jump_attack_rate | 0.05 | 0.15 | 0.03 | rate | habit | habit (slow weapon) |
| gather_skill_j4 | skill:1321001 | skill:1321001 | none | skill | fact | Skill.wz/132.img.xml 1321001 Monster Magnet range=450 |
| summon_upkeep_j4 | skill:1321007 | skill:1321007 | skill:1321007 | skill | fact | Skill.wz/132.img.xml 1321007 Beholder mpCon=60 time=1200 |
| party_buffs_j4 | skill:1321000 | skill:1321000 | skill:1321000 | skill | fact | Skill.wz/132.img.xml 1321000 Maple Warrior |
| restock_at_hp_potions | 40 | 8 | 0 | count | habit | habit |

### done checklist
- Spearman lv 45 in a party: Hyper Body cast within 5 s of an ally entering the 300x200 box without it, and recast `buff_recast_margin_s` before expiry; held >= 90% of the time.
- Spearman lv 70+: Dragon Roar/Dragon Fury never cast when HP after cost < HP line + `hp_cost_margin_pct`.
- Stays within `party_stay_px` of the party leader while a party exists.
- Lv 120: Beholder (1321007) alive >= 90% of the time.

## F/P Mage (200 Magician j1, 210 Wizard j2, 211 Mage j3, 212 Arch Mage j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.7 | 0.8 | rate | habit | reach: no lt/rb on 2101004 Fire Arrow; area boxes Skill.wz 2111002 lt=-200,-150 rb=200,150; else ranged_reach_cap_px |
| engage_min_px | 120 | 50 | 90 | px | habit | habit |
| escape_skill_j2 | skill:2101002 | skill:2101002 | skill:2101002 | skill | fact | Skill.wz/210.img.xml 2101002 Teleport mpCon=13 range=150 |
| escape_trigger_px | 100 | 45 | 80 | px | habit | habit |
| escape_after_attack_rate | 0.5 | 0.15 | 0.1 | rate | habit | https://en.wikibooks.org/wiki/MapleStory/Magician_Guide (teleport from monster to monster) |
| teleport_dist_px | 150 | 150 | 150 | px | fact | Skill.wz/210.img.xml 2101002 range=150 |
| travel_skill_j2 | skill:2101002 | skill:2101002 | skill:2101002 | skill | fact | Skill.wz/210.img.xml 2101002 |
| travel_skill_min_leg_px | 400 | 250 | 200 | px | habit | habit |
| ledge_snipe_rate | 0.3 | 0.2 | 0.2 | rate | habit | habit |
| jump_attack_rate | 0.05 | 0.15 | 0.02 | rate | habit | habit |
| gather_mobs_count | 3 | 5 | 2 | count | habit | habit (Explosion 2111002 mobCount=6) |
| gather_wait_ms | 1500 | 800 | 500 | ms | habit | habit |
| debuff_skill_j2 | skill:2101003 | skill:2101003 | none | skill | fact | Skill.wz/210.img.xml 2101003 Slow lt=-250,-150 rb=250,150 mobCount=6 time=40 mpCon=16; https://en.wikibooks.org/wiki/MapleStory/Magician_Guide |
| debuff_min_mobs | 3 | 4 | 6 | count | habit | habit |
| party_buffs_j2 | skill:2101001 | skill:2101001 | none | skill | fact | Skill.wz/210.img.xml 2101001 Meditation lt=-300,-200 rb=300,200 time=200 mpCon=20 |
| party_buffs_j4 | skill:2121000 | skill:2121000 | skill:2121000 | skill | fact | Skill.wz/212.img.xml 2121000 Maple Warrior |
| burst_buff_skill_j4 | skill:2121004 | skill:2121004 | none | skill | fact | Skill.wz/212.img.xml 2121004 Infinity time=40 cooltime=600 |
| burst_buff_min_mobs | 6 | 4 | 8 | count | habit | habit |
| summon_upkeep_j4 | skill:2121005 | skill:2121005 | none | skill | fact | Skill.wz/212.img.xml 2121005 Elquines mpCon=100 time=160 (needs a skill book) |
| mp_reserve_casts | 3 | 1 | 1 | count | fact | Magic Guard 2001002 moves hits to MP (TakeDamageHandler.java:294-296) |
| restock_at_mp_potions | 100 | 40 | 0 | count | habit | habit |
| restock_at_hp_potions | 20 | 5 | 0 | count | habit | habit |

### done checklist
- F/P lv 40 hunt: never closer than `engage_min_px` to a touching mob for more than 1 s; a mob inside `escape_trigger_px` is answered by Teleport (<= 150 px hop) when MP covers it.
- F/P lv 40: Magic Guard up >= 95% of the time; MP line = next cast + `mp_reserve_casts` casts; MP potion run at `restock_at_mp_potions`.
- F/P lv 70 in a party: Meditation recast `buff_recast_margin_s` before expiry; a walk leg >= `travel_skill_min_leg_px` is covered by Teleport hops.
- Never a basic wand attack while an attack skill is payable.

## I/L Mage (200 Magician j1, 220 Wizard j2, 221 Mage j3, 222 Arch Mage j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.7 | 0.8 | rate | habit | reach: Skill.wz 2201005 lt=-170,-70 rb=170,70; 2211002 lt=-200,-150 rb=200,150; else ranged_reach_cap_px |
| engage_min_px | 120 | 50 | 90 | px | habit | habit |
| ledge_snipe_rate | 0.7 | 0.6 | 0.5 | rate | habit | https://en.wikibooks.org/wiki/MapleStory/Magician_Guide (sniping points, standing on a slide) |
| escape_skill_j2 | skill:2201002 | skill:2201002 | skill:2201002 | skill | fact | Skill.wz/220.img.xml 2201002 Teleport mpCon=13 range=150 |
| escape_trigger_px | 100 | 45 | 80 | px | habit | habit |
| escape_after_attack_rate | 0.5 | 0.15 | 0.1 | rate | habit | habit |
| teleport_dist_px | 150 | 150 | 150 | px | fact | Skill.wz/220.img.xml 2201002 range=150 |
| travel_skill_j2 | skill:2201002 | skill:2201002 | skill:2201002 | skill | fact | Skill.wz/220.img.xml 2201002 |
| travel_skill_min_leg_px | 400 | 250 | 200 | px | habit | habit |
| jump_attack_rate | 0.05 | 0.15 | 0.02 | rate | habit | habit |
| gather_mobs_count | 4 | 6 | 3 | count | habit | habit (Thunder Bolt 2201005, Chain Lightning 2221006 mobCount=6) |
| gather_wait_ms | 1500 | 800 | 500 | ms | habit | habit |
| debuff_skill_j2 | skill:2201003 | skill:2201003 | none | skill | fact | Skill.wz/220.img.xml 2201003 Slow lt=-250,-150 rb=250,150 mobCount=6 |
| debuff_min_mobs | 3 | 4 | 6 | count | habit | habit |
| party_buffs_j2 | skill:2201001 | skill:2201001 | none | skill | fact | Skill.wz/220.img.xml 2201001 Meditation time=200 |
| party_buffs_j4 | skill:2221000 | skill:2221000 | skill:2221000 | skill | fact | Skill.wz/222.img.xml 2221000 Maple Warrior |
| burst_buff_skill_j4 | skill:2221004 | skill:2221004 | none | skill | fact | Skill.wz/222.img.xml 2221004 Infinity time=40 cooltime=600 |
| burst_buff_min_mobs | 6 | 4 | 8 | count | habit | habit |
| summon_upkeep_j4 | skill:2221005 | skill:2221005 | none | skill | fact | Skill.wz/222.img.xml 2221005 Ifrit mpCon=100 time=160 (needs a skill book) |
| mp_reserve_casts | 3 | 1 | 1 | count | fact | TakeDamageHandler.java:294-296 (Magic Guard) |
| restock_at_mp_potions | 100 | 40 | 0 | count | habit | habit |
| restock_at_hp_potions | 20 | 5 | 0 | count | habit | habit |

### done checklist
- I/L lv 40 hunt: >= 50% of attack time spent on an edge/upper platform spot (`ledge_snipe_rate` 0.5-0.7 over many platform visits) and mobs on the lower platform never touch him.
- I/L lv 40: Teleport-away within 1.5 s of a mob entering `escape_trigger_px` (when MP allows).
- I/L lv 120: Infinity only cast with >= `burst_buff_min_mobs` mobs in reach and off cooldown (600 s).

## Cleric (200 Magician j1, 230 Cleric j2, 231 Priest j3, 232 Bishop j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| party_role | support | support | support | text | habit | https://en.wikibooks.org/wiki/MapleStory/Magician_Guide (clerics were made for parties) |
| party_stay_px | 200 | 250 | 280 | px | fact | Heal box Skill.wz/230.img.xml 2301002 lt=-300,-200 rb=300,200 |
| engage_max_frac | 0.9 | 0.7 | 0.8 | rate | habit | reach: 2311004 Shining Ray lt=-170,-50 rb=170,50; Holy Arrow 2301005 none, else ranged_reach_cap_px |
| engage_min_px | 120 | 60 | 90 | px | habit | habit |
| support_first | yes | yes | yes | yes/no | habit | habit |
| heal_skill_j2 | skill:2301002 | skill:2301002 | skill:2301002 | skill | fact | Skill.wz/230.img.xml 2301002 Heal mpCon=24 mobCount=6 (party in 300x200 box; damages undead) |
| heal_party_hp_pct | 65 | 50 | 35 | % | habit | habit |
| heal_min_members_below | 1 | 1 | 2 | count | habit | habit |
| heal_min_gap_ms | 2000 | 2500 | 4000 | ms | habit | habit |
| party_buffs_j2 | skill:2301004 | skill:2301004 | skill:2301004 | skill | fact | Skill.wz/230.img.xml 2301004 Bless lt=-300,-200 rb=300,200 time=200 mpCon=24 |
| party_buffs_j3 | skill:2311003 | skill:2311003 | skill:2311003 | skill | fact | Skill.wz/231.img.xml 2311003 Holy Symbol time=120 mpCon=80 box 300x200 |
| party_buffs_j4 | skill:2321000 | skill:2321000 | skill:2321000 | skill | fact | Skill.wz/232.img.xml 2321000 Maple Warrior |
| dispel_skill_j3 | skill:2311001 | skill:2311001 | skill:2311001 | skill | fact | Skill.wz/231.img.xml 2311001 Dispel lt=-300,-225 rb=300,225 mpCon=20 |
| dispel_react_ms | 800 | 1500 | 3000 | ms | habit | habit |
| resurrect_skill_j4 | skill:2321006 | skill:2321006 | skill:2321006 | skill | fact | Skill.wz/232.img.xml 2321006 Resurrection lt=-400,-350 rb=400,250 cooltime=1800 mpCon=40 |
| resurrect_react_ms | 1500 | 3000 | 6000 | ms | habit | habit |
| escape_skill_j2 | skill:2301001 | skill:2301001 | skill:2301001 | skill | fact | Skill.wz/230.img.xml 2301001 Teleport range=150 |
| escape_trigger_px | 100 | 60 | 80 | px | habit | habit |
| teleport_dist_px | 150 | 150 | 150 | px | fact | Skill.wz/230.img.xml 2301001 range=150 |
| travel_skill_j2 | skill:2301001 | skill:2301001 | skill:2301001 | skill | fact | Skill.wz/230.img.xml 2301001 |
| travel_skill_min_leg_px | 400 | 250 | 200 | px | habit | habit |
| ledge_snipe_rate | 0.2 | 0.1 | 0.1 | rate | habit | habit |
| burst_buff_skill_j4 | skill:2321004 | skill:2321004 | none | skill | fact | Skill.wz/232.img.xml 2321004 Infinity time=40 cooltime=600 |
| burst_buff_min_mobs | 6 | 4 | 8 | count | habit | habit |
| summon_upkeep_j3 | skill:2311006 | skill:2311006 | none | skill | fact | Skill.wz/231.img.xml 2311006 Summon Dragon time=140 itemCon=4006001 |
| summon_upkeep_j4 | skill:2321003 | skill:2321003 | none | skill | fact | Skill.wz/232.img.xml 2321003 Bahamut mpCon=100 time=160 (needs a skill book) |
| restock_at_reagent | 5 | 2 | 0 | count | fact | Skill.wz 2311006 itemCon=4006001; 2311002/2311005 itemCon=4006000 |
| mp_reserve_casts | 2 | 1 | 1 | count | habit | habit |
| restock_at_mp_potions | 60 | 20 | 0 | count | habit | habit |
| restock_at_hp_potions | 10 | 0 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Magician_Guide (Heal replaces potions) |

### done checklist
- Cleric lv 50 in a party of 3: Heal cast within 1.5 s (careful) of any member in the box dropping under `heal_party_hp_pct`; never more often than `heal_min_gap_ms`; no attack while a heal is due.
- Cleric lv 50: Bless on all members within 5 s of arrival in the box and recast `buff_recast_margin_s` before expiry.
- Cleric lv 70+: Holy Symbol held >= 90%; Dispel on a debuffed ally within `dispel_react_ms`.
- Cleric lv 120: Resurrection (1800 s cooldown) on a dead ally in the box within `resurrect_react_ms`; stays within `party_stay_px` of the party.

## Hunter (300 Archer j1, 310 Hunter j2, 311 Ranger j3, 312 Bowmaster j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.75 | 0.85 | rate | habit | reach: ranged_reach_cap_px; Skill.wz/300.img.xml 3000002 Eye of Amazon range=120 (added reach); 3111004 Arrow Rain lt=-210,-100 rb=210,100; 3121003 Dragon's Breath range=440 |
| engage_min_px | 120 | 60 | 90 | px | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide (stay a good distance away) |
| backstep_after_attack | 0.25 | 0.05 | 0.1 | rate | habit | habit |
| ledge_snipe_rate | 0.6 | 0.8 | 0.5 | rate | habit | habit |
| jump_attack_rate | 0.10 | 0.30 | 0.05 | rate | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide (jump shots rarely needed outside bosses) |
| escape_skill_j2 | skill:3101003 | skill:3101003 | skill:3101003 | skill | fact | Skill.wz/310.img.xml 3101003 Power Knock-Back range=150 prop=70 mobCount=6 mpCon=15 |
| escape_trigger_px | 90 | 45 | 70 | px | fact | cap 150 = range of 3101003 |
| puppet_skill_j3 | skill:3111002 | skill:3111002 | none | skill | fact | Skill.wz/311.img.xml 3111002 Puppet mpCon=32 time=60 |
| puppet_min_mobs | 4 | 3 | 6 | count | habit | habit |
| puppet_offset_px | 100 | 70 | 100 | px | habit | habit |
| gather_mobs_count | 3 | 4 | 2 | count | habit | habit (Arrow Rain 3111004 mobCount=6) |
| gather_wait_ms | 1000 | 500 | 300 | ms | habit | habit |
| party_buffs_j4 | skill:3121000,3121002 | skill:3121000,3121002 | skill:3121000 | skill | fact | Skill.wz/312.img.xml 3121000 Maple Warrior; 3121002 Sharp Eyes box 400x300 time=300 mpCon=40 (seeded master 10) |
| summon_upkeep_j3 | skill:3111005 | skill:3111005 | none | skill | fact | Skill.wz/311.img.xml 3111005 Silver Hawk time=180 itemCon=4006001 |
| summon_upkeep_j4 | skill:3121006 | skill:3121006 | none | skill | fact | Skill.wz/312.img.xml 3121006 Phoenix mpCon=100 time=200 |
| restock_at_ammo | 800 | 200 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide (arrows 1 meso each) |
| restock_at_reagent | 3 | 1 | 0 | count | fact | Skill.wz 3111005 itemCon=4006001 |
| restock_at_mp_potions | 60 | 20 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide (keep plenty of mana potions) |

### done checklist
- Hunter lv 50, hunt: >= `ledge_snipe_rate` x visits spent shooting from an edge/upper spot; never within `engage_min_px` of a touching mob for > 1 s.
- Hunter lv 50: a mob inside `escape_trigger_px` (<= 150 px) gets Power Knock-Back, then he steps back; ammo run at `restock_at_ammo`; no shot without arrows.
- Hunter lv 70+: Puppet dropped with >= `puppet_min_mobs` mobs on the platform; Silver Hawk alive >= 90% (careful) while reagents last.
- Never attacks from a rope unless `attack_on_rope` becomes yes yes.

## Crossbowman (300 Archer j1, 320 Crossbowman j2, 321 Sniper j3, 322 Marksman j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.75 | 0.85 | rate | habit | reach: ranged_reach_cap_px; Skill.wz/300.img.xml 3000002 range=120; 3211004 Arrow Eruption lt=-210,-100 rb=210,100; 3221003 Dragon's Breath range=440 |
| engage_min_px | 140 | 70 | 100 | px | habit | habit (slower swing than bow) |
| backstep_after_attack | 0.2 | 0.05 | 0.1 | rate | habit | habit |
| ledge_snipe_rate | 0.7 | 0.85 | 0.6 | rate | habit | habit |
| jump_attack_rate | 0.08 | 0.25 | 0.04 | rate | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide |
| escape_skill_j2 | skill:3201003 | skill:3201003 | skill:3201003 | skill | fact | Skill.wz/320.img.xml 3201003 Power Knock-Back range=150 prop=70 mobCount=6 |
| escape_trigger_px | 90 | 45 | 70 | px | fact | cap 150 = range of 3201003 |
| puppet_skill_j3 | skill:3211002 | skill:3211002 | none | skill | fact | Skill.wz/321.img.xml 3211002 Puppet mpCon=32 time=60 |
| puppet_min_mobs | 4 | 3 | 6 | count | habit | habit |
| puppet_offset_px | 100 | 70 | 100 | px | habit | habit |
| gather_mobs_count | 3 | 4 | 2 | count | habit | habit (Arrow Eruption 3211004 mobCount=6) |
| gather_wait_ms | 1000 | 500 | 300 | ms | habit | habit |
| party_buffs_j4 | skill:3221000,3221002 | skill:3221000,3221002 | skill:3221000 | skill | fact | Skill.wz/322.img.xml 3221000 Maple Warrior; 3221002 Sharp Eyes box 400x300 time=300 (seeded master 10) |
| summon_upkeep_j3 | skill:3211005 | skill:3211005 | none | skill | fact | Skill.wz/321.img.xml 3211005 Golden Eagle time=180 itemCon=4006001 |
| summon_upkeep_j4 | skill:3221005 | skill:3221005 | none | skill | fact | Skill.wz/322.img.xml 3221005 Frostprey mpCon=100 time=200 |
| restock_at_ammo | 800 | 200 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Bowman_Guide |
| restock_at_reagent | 3 | 1 | 0 | count | fact | Skill.wz 3211005 itemCon=4006001 |
| restock_at_mp_potions | 60 | 20 | 0 | count | habit | habit |

### done checklist
- Crossbowman lv 50, hunt: >= 60% of platform visits (careful) spent on a ledge/upper spot; never within `engage_min_px` of a touching mob > 1 s.
- Crossbowman lv 50: Power Knock-Back on a mob inside `escape_trigger_px`; ammo run at `restock_at_ammo`.
- Crossbowman lv 120: Sharp Eyes recast `buff_recast_margin_s` before expiry for each party member in the box.

## Assassin (400 Rogue j1, 410 Assassin j2, 411 Hermit j3, 412 Night Lord j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.8 | 0.85 | rate | habit | reach: ranged_reach_cap_px; Skill.wz/400.img.xml 4000001 Keen Eyes range=200 (added reach); 4121008 Ninja Storm range=200 lt=-200,-70 rb=200,30 |
| engage_min_px | 100 | 40 | 80 | px | habit | habit |
| backstep_after_attack | 0.1 | 0 | 0.05 | rate | habit | habit |
| jump_attack_rate | 0.35 | 0.70 | 0.15 | rate | habit | habit (jump-shooting vs standing shots) |
| jump_attack_if_target_above_px | 40 | 20 | 50 | px | habit | habit (limit jump_apex_px 77) |
| rope_jump_attack_rate | 0.4 | 0.7 | 0.1 | rate | habit | habit |
| ledge_snipe_rate | 0.2 | 0.1 | 0.2 | rate | habit | habit |
| cross_pack_skill_j1 | skill:4001003 | skill:4001003 | skill:4001003 | skill | fact | Skill.wz/400.img.xml 4001003 Dark Sight mpCon=5 time=200 (needs Disorder 3) |
| cross_pack_min_mobs | 3 | 5 | 2 | count | habit | habit |
| attack_from_dark_sight | no | no | no | yes/no | fact | String.wz/Skill.img.xml 4001003 "can't attack either"; CloseRangeDamageHandler.java:188-190 cancels it on a melee hit; RangedAttackHandler.java:247 cancels only for Night Walker Vanish |
| party_buffs_j2 | skill:4101004 | skill:4101004 | skill:4101004 | skill | fact | Skill.wz/410.img.xml 4101004 Haste lt=-300,-200 rb=300,200 time=200 mpCon=30 speed=40 jump=20 |
| party_buffs_j3 | skill:4111001 | skill:4111001 | none | skill | fact | Skill.wz/411.img.xml 4111001 Meso Up time=120 mpCon=60 box 300x200 |
| party_buffs_j4 | skill:4121000 | skill:4121000 | skill:4121000 | skill | fact | Skill.wz/412.img.xml 4121000 Maple Warrior |
| buff_recast_margin_s | 20 | 5 | 0 | s | habit | https://en.wikibooks.org/wiki/MapleStory/Thief_Guide (Haste carries an Assassin across a map) |
| travel_skill_j3 | skill:4111006 | skill:4111006 | skill:4111006 | skill | fact | Skill.wz/411.img.xml 4111006 Flash Jump mpCon=13 (second jump in the air) |
| travel_skill_min_leg_px | 250 | 150 | 300 | px | habit | habit |
| restock_at_ammo | 600 | 200 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Thief_Guide |
| recharge_stars_instead_of_buy | yes | yes | yes | yes/no | habit | https://en.wikibooks.org/wiki/MapleStory/Thief_Guide ("Rech." button) |
| restock_at_reagent | 3 | 1 | 0 | count | fact | Skill.wz/411.img.xml 4111002 Shadow Partner itemCon=4006001 |
| restock_at_mp_potions | 80 | 30 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Thief_Guide (MP potions burn fast) |

### done checklist
- Assassin lv 35, hunt: >= 30% of attacks start while airborne (aggressive >= 55%); every mob above the apex-limited height gets a jump shot, none are shot from the rope unless `attack_on_rope` becomes yes.
- Assassin lv 35: never closer than `engage_min_px` to a touch mob for > 1 s; Haste up >= 90% of the time.
- Travel leg with >= `cross_pack_min_mobs` mobs on the route: Dark Sight cast, no attack until it ends; no Dark Sight cast while farming.
- Star run at `restock_at_ammo`; recharge, not rebuy, when stacks are used.

## Bandit (400 Rogue j1, 420 Bandit j2, 421 Chief Bandit j3, 422 Shadower j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.95 | 0.9 | rate | habit | reach: Skill.wz 4211002 lt=-200,-120 rb=0,0; 4211004 lt=-150,-50 rb=150,50; 4211006 lt=-300,-120 rb=0,50; 4221007 lt=-300,-110 rb=0,0 |
| jump_attack_rate | 0.15 | 0.40 | 0.08 | rate | habit | habit |
| rope_jump_attack_rate | 0.4 | 0.7 | 0.1 | rate | habit | habit |
| gather_mobs_count | 3 | 4 | 2 | count | habit | habit (Band of Thieves 4211004, Meso Explosion mobCount=6) |
| gather_wait_ms | 800 | 500 | 300 | ms | habit | habit |
| cross_pack_skill_j1 | skill:4001003 | skill:4001003 | skill:4001003 | skill | fact | Skill.wz/400.img.xml 4001003 Dark Sight mpCon=5 time=200 |
| cross_pack_min_mobs | 3 | 5 | 2 | count | habit | habit |
| attack_from_dark_sight | no | no | no | yes/no | fact | CloseRangeDamageHandler.java:188-190 (a melee hit cancels Dark Sight) |
| party_buffs_j2 | skill:4201003 | skill:4201003 | skill:4201003 | skill | fact | Skill.wz/420.img.xml 4201003 Haste box 300x200 time=200 |
| party_buffs_j4 | skill:4221000 | skill:4221000 | skill:4221000 | skill | fact | Skill.wz/422.img.xml 4221000 Maple Warrior |
| meso_guard_min_mesos | 100000 | 30000 | 99999999 | mesos | habit | Skill.wz/421.img.xml 4211005 mpCon=35 time=120; burns mesos (TakeDamageHandler.java:293) |
| self_heal_skill_j3 | skill:4211001 | skill:4211001 | none | skill | fact | Skill.wz/421.img.xml 4211001 Chakra mpCon=27; String.wz: HP<50% only, breaks on move/hit |
| restock_at_hp_potions | 50 | 10 | 0 | count | habit | https://en.wikibooks.org/wiki/MapleStory/Thief_Guide (bandits spend more on HP potions) |
| restock_at_mp_potions | 40 | 10 | 0 | count | habit | habit |

### done checklist
- Bandit lv 45, hunt: melee swings only inside `engage_max_frac` x skill reach; Haste up >= 90%.
- Bandit lv 70: Meso Guard cast only while mesos >= `meso_guard_min_mesos`; Chakra only when HP < `self_heal_skill_hp_pct` and he stands still.
- Pack on a travel leg: Dark Sight, no swings until it ends; none while farming.

## Brawler (500 Pirate j1, 510 Brawler j2, 511 Marauder j3, 512 Buccaneer j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.85 | 0.95 | 0.9 | rate | habit | reach: Skill.wz 5001001 Flash Fist lt=-74,-30 rb=-20,10; 5101004 lt=-200,-50 rb=0,0; 5101002 lt=0,-50 rb=140,0 (hits behind); 5111006 lt=-330,-140; 5121001 lt=-400,-100 rb=25,20 |
| hp_line_offset_pct | 0 | -10 | -5 | % | habit | habit (melee, Improve MaxHP 5100000) |
| restock_at_hp_potions | 40 | 8 | 0 | count | habit | habit |
| jump_attack_rate | 0.20 | 0.45 | 0.10 | rate | habit | habit (Sommersault Kick 5001002 lt=-81,-71 rb=-5,0 hits up and forward) |
| gather_mobs_count | 3 | 4 | 2 | count | habit | habit (Sommersault Kick, Shockwave 5111006, Dragon Strike mobCount=6) |
| gather_wait_ms | 800 | 500 | 300 | ms | habit | habit |
| travel_skill_j1 | skill:5001005 | skill:5001005 | none | skill | fact | Skill.wz/500.img.xml 5001005 Dash mpCon=5 time=20 speed x=30 jump y=10 |
| travel_skill_min_leg_px | 600 | 400 | 800 | px | habit | habit |
| mp_refill_skill_j2 | skill:5101005 | skill:5101005 | skill:5101005 | skill | fact | Skill.wz/510.img.xml 5101005 MP Recovery cooltime=25; String.wz "Recovers MP by using up a bit of HP" |
| mp_refill_min_hp_pct | 80 | 60 | 70 | % | habit | habit |
| optional_buffs_j3 | none | skill:5111005 | none | skill | fact | Skill.wz/511.img.xml 5111005 Transformation mpCon=60 time=120 cooltime=360 |
| optional_buffs_j4 | none | skill:5121003 | none | skill | fact | Skill.wz/512.img.xml 5121003 Super Transformation mpCon=60 time=120 cooltime=240 |
| party_buffs_j4 | skill:5121000,5121009 | skill:5121000,5121009 | skill:5121000 | skill | fact | Skill.wz/512.img.xml 5121000 Maple Warrior; 5121009 Speed Infusion lt=-250,-150 rb=250,150 hpCon=40 mpCon=40 time=300 |
| never_cast | skill:5101007 | skill:5101007 | skill:5101007 | skill | fact | Skill.wz/510.img.xml 5101007 Oak Barrel (morph, no attack); research-explorer-classes.md:135 |

### done checklist
- Brawler lv 35, hunt: melee only inside `engage_max_frac` x skill reach; HP line = engine formula + offset (>= 45% careful); no Oak Barrel cast.
- Brawler lv 35: Dash cast on legs >= `travel_skill_min_leg_px`; MP Recovery used when MP is under the MP line and HP >= `mp_refill_min_hp_pct`.
- Brawler lv 120 in a party: Speed Infusion cast on allies in the 250x150 box, with HP after cost above the HP line + `hp_cost_margin_pct`.
- Out of MP with MP potions or mesos: restock run, never basic-attack spam.

## Gunslinger (500 Pirate j1, 520 Gunslinger j2, 521 Outlaw j3, 522 Corsair j4)

| param | careful | aggressive | lazy | unit | kind | source |
|---|---|---|---|---|---|---|
| engage_max_frac | 0.9 | 0.8 | 0.85 | rate | habit | reach: Skill.wz 5001003 Double Shot range=350; 5201001 lt=-250,-80 rb=-10,40; 5210000 range=350; 5221004 range=350; 5201006 range=250; 5211004 lt=-350,-100 rb=0,0 |
| engage_min_px | 110 | 50 | 80 | px | habit | habit |
| backstep_after_attack | 0.2 | 0.05 | 0.1 | rate | habit | habit |
| ledge_snipe_rate | 0.5 | 0.7 | 0.4 | rate | habit | habit |
| jump_attack_rate | 0.30 | 0.60 | 0.15 | rate | habit | habit |
| escape_skill_j2 | skill:5201006 | skill:5201006 | skill:5201006 | skill | fact | Skill.wz/520.img.xml 5201006 Recoil Shot range=250 mpCon=26; String.wz "run back after a gunshot" |
| escape_trigger_px | 80 | 40 | 60 | px | habit | habit |
| escape_after_attack_rate | 0.3 | 0.1 | 0.05 | rate | habit | habit |
| travel_skill_j1 | skill:5001005 | skill:5001005 | none | skill | fact | Skill.wz/500.img.xml 5001005 Dash mpCon=5 time=20 |
| travel_skill_min_leg_px | 600 | 400 | 800 | px | habit | habit |
| gather_mobs_count | 3 | 5 | 2 | count | habit | habit (Grenade 5201002 lt=-50,-50 rb=50,20; Flamethrower 5211004 mobCount=6) |
| gather_wait_ms | 1000 | 500 | 300 | ms | habit | habit |
| summon_upkeep_j3 | skill:5211001,5211002 | skill:5211001,5211002 | none | skill | fact | Skill.wz/521.img.xml 5211001 Octopus mpCon=25 time=30 cooltime=10; 5211002 Gaviota mpCon=20 time=30 cooltime=5 |
| summon_upkeep_j4 | skill:5220002 | skill:5220002 | none | skill | fact | Skill.wz/522.img.xml 5220002 Wrath of the Octopi mpCon=35 time=40 cooltime=10 |
| party_buffs_j4 | skill:5221000 | skill:5221000 | skill:5221000 | skill | fact | Skill.wz/522.img.xml 5221000 Maple Warrior |
| restock_at_ammo | 600 | 150 | 0 | count | fact | BOT-WORLD-PLAN.md known facts (ranged attacks dropped without ammo); thresholds habit |
| restock_at_mp_potions | 60 | 20 | 0 | count | habit | habit |
| never_cast | skill:5221006 | skill:5221006 | skill:5221006 | skill | fact | Skill.wz/522.img.xml 5221006 Battleship (mount, time=2100000); research-explorer-classes.md:135 |

### done checklist
- Gunslinger lv 40, hunt: never closer than `engage_min_px` to a touching mob for > 1 s; >= 20% of attacks airborne (aggressive >= 45%).
- Gunslinger lv 40: a mob inside `escape_trigger_px` is answered by Recoil Shot (jump-back) when payable; bullet run at `restock_at_ammo`, no shot without bullets.
- Gunslinger lv 70+: Octopus/Gaviota renewed on expiry (careful/aggressive); Battleship never cast.
- Never attacks from a rope unless `attack_on_rope` becomes yes yes.
