# Bot: what the client computes (formula sources)

Scope: values a server-side bot must reproduce so it looks like the real v83/v84 (pre-Big-Bang) client.

Source reality: the only real client reverse engineering found is the GMS **v95** decompile
`github.com/jon-zu/shroom95-decomp` (HEAD Jul 2025; v95 = post-Big-Bang, has PDB names, asm in `src/game/**/*_regen.ipp`,
hand-written C++ beside it). Cited as `shroom95:<path>:<line>`. No v83 client source was found. Anything v95-only is flagged.
Labels: CLIENT-RE (decompiled client), EMU (emulator code), WIKI (player wiki), LOCAL (this repo / WZ data).
Not reachable (HTTP 403): RaGEZONE threads, web.archive.org, strategywiki. Not used.

## 1. Fall damage  -  CLIENT-RE (v95), structure likely identical in v83, constants unverified for v83

- Function: `CVecCtrlUser::OnAttachedObjectChanged` (0x5A0FF0), `shroom95:src/game/VecCtrlUser/VecCtrlUser_regen.ipp:1359-1535`.
- Tick counter: `m_nMaxFreeFallTickCount` (+0x2FC). `BeginUpdateActive` (`VecCtrlUser.cpp` ~130-142): vy < fallSpeed resets it to 0, else it increments per physics tick (30 ms? see Open).
- Threshold: `S_NFREEFALLTICK = ftol(600000.0 / dFallSpeed / 30.0)`. With Physics.img `fallSpeed` 670 (LOCAL `Cosmic/wz/Map.wz/Physics.img.xml`) = 29. Applies when ticks > 29.
- Damage: `dmg = 36 - 336 / (ticks - 18)` (integer division), minimum 1. `ticks` = max free-fall ticks reached before landing.
  Example: 30 ticks -> 36-28 = 8 ... 60 ticks -> 36-8 = 28 ... ceiling 35. Plain integer HP, **not** a percent of MaxHP.
- Only applies when landing on a foothold, not on ladder/rope, not swimming, not flying, shoe `flyAcc` not > 0, and field flag `+0x178 & 0x100000` is clear
  (that is `NO_DAMAGE_ON_FALLING`, commented out in LOCAL `src/main/java/server/maps/FieldLimit.java:50`).
  USERFLY maps (`nMapType == 2`): damage x100 (irrelevant on normal maps).
- Knockback: `SetDamaged(dmg, vx = +-270, vy = -270, ...)`; vx = -270 if `m_nMoveAction & 1` (facing left) else +270.
- **damagefrom byte sent = -3** (obstacle). Decoded in `CUserLocal::SetDamaged` (0x5343C0), the no-mob packet branch: byte1 = `(bCheckHitRemain == 0) ? -2 : -3`, fall passes bCheckHitRemain = 1.
  Packet: int tick, byte -3, byte element 0, int damage, short obstacleData (0 for fall), byte 0. So the server `TakeDamageHandler` -3 path is the correct one; obstacleData = 0 distinguishes fall from a trap with a mob-skill.
- Map.wz `info/damageCheckFree = 1` also suppresses fall damage in the HaRepacker simulator docs (e.g. `Map2/211042300`; `porting-resources/reference-sources/HaRepacker-src/docs/mapsimulator/MapSimulator-Client-Parity-Backlog-5-Interaction-Environment.md:209`, WIKI/simulator-grade, not client-RE). Bot should skip fall damage on such maps; its docs also state fall-damage formula fidelity is "simulator-side approximation".
- Conflict: LOCAL `HaRepacker-src/.../FieldFallingDamageEvaluator.cs` (600 px safe, 80 px steps, 1-35% MaxHP) is an approximation by its own docs. Reject. HeavenClient has no fall damage code found.
- Open: tick period in v83 (assumed one physics step of 30 ms from the `/30.0`); v83 constants 36/336/18 not independently confirmed.

## 2. Trap/obstacle damage (Map.wz obstacle/damage)  -  CLIENT-RE (v95)

- Load: `CMapLoadable::MakeObstacles` / `UpdateObstacleInfo` (0x21A530; `shroom95:src/game/MapLoadable/MapLoadable_regen.ipp:20745+`). Per obstacle: `nDamage` (player), `nMobDamage`, `nDirection`, `nMobSkillID`, `nSLV`, `nForceHP`, `dwTargetField`, `bSafeZoneByMob` (struct at `MapLoadable.hpp:20-60`).
  Obstacle rect = canvas bounds offset by layer position. Only active when the layer alpha (frame) is >= 0x7E (126), i.e. visible/armed frame of the animation; and rect width/height >= 5 px.
- Trigger: `CUserLocal::Update` calls `GetCollideObstacleRect(playerRect, &dmg, &obstacleData, &force, &targetField, bIsMob=0)` every update (`shroom95:src/game/UserLocal/UserLocal_regen.ipp:83230`), `GetCollideObstacleRect` = `MapLoadable_regen.ipp:22176` (0x212660). Uses `IntersectRect`; iterates obstacles last to first, first hit wins.
- Damage: base = `nDamage`. If base > 10: `dmg = (base - base/10) + rand % (2*(base/10) + 1)`, i.e. uniform in [base-base/10, base+base/10] (integer /10). Else base as is.
  Mob-skill: if dmg > 0 and `nMobSkillID != 0` and `nSLV != 0`: `obstacleData = (nMobSkillID << 8) | nSLV` (low word/byte), otherwise 0. Local WZ examples: `disease=123 level=3` frames carry skill 123 (Stun?) lvl 3.
  `nForceHP >= 0` (non-mob only): damage = `curHP - forceHP` if HP > forceHP else damage = curHP (as decoded; WZ has `forceHP=100` with `damage 50000` frames, i.e. "drop to 100 HP").
  Safe zone: `IsInSafeZone` / `bSafeZoneByMob`, not decoded.
- Knockback: `vecForce` set in `UpdateObstacleInfo` from `nDirection`: angle = 90 - 30*dir, vx = cos*400, vy = -sin*400 (constants 400/30/90 decoded from the double literals; degree-vs-radian use not verified in the dump). If `vecForce` is (0,0) the caller overrides: vx = -270 if player x < obstacle center x else +270 (when equal 0), vy = -270 unless player is above... decoded only roughly (`UserLocal_regen.ipp:83250-83330`).
- Call: `SetDamaged(dmg, vx, vy, obstacleData, pMob 0, nAttackIdx 0, nDir 0, nPowerGuard 0, 1, 1)` -> damagefrom byte **-3**, same as fall (see item 1). Fires only when dmg > 0.
- Post-hit invincibility: `SetDamaged` sets invincible-until = now + 1500 ms (0x5DC) plus equipment "invincible option" extras (`setdamaged.asm` ~2200-2300); `[this+0x63C] = 5000` set too (purpose unread). Another hit before it expires is skipped.
- Conflict: LOCAL `TakeDamageHandler` treats -3/-4 as non-mob; consistent. -4 (Stat) not triggered by traps.
- Open: exact interaction of safe-zone, `dwTargetField` (portal-style field transfer on trap, `SendTransferFieldRequest` after the damage call), and degree/radian of vecForce.

## 3. HP/MP natural regen  -  CLIENT-RE (v95), medium confidence for v83

- Function `CWvsContext::TryRecovery` (0x5D4020), `shroom95:src/game/WvsContext/WvsContext_regen.ipp:2065-2933`.
- Called every update with elapsed ms; accumulators advance 30 ms per call (`add edi,0x1E`); fires when accumulator reaches 10000 ms, i.e. **every 10 s**, then resets.
- HP amount = `10.0 * field recoveryRate` (Map.wz info `recovery`, default 1.0); x1.5 on a character-state flag (likely resting/sit state; not pinned). Sitting on a portable chair replaces the base with `CItemInfo::GetPortableChairRecoveryRate` (x10 multiplier applied to HP in the chair path).
- MP amount = `3.0` (x1.5 on the same kind of flag; chair path x3 multiplier).
- Packet (`SendStatChangeRequest` -> `UserChangeStatRequest`): int tick, int mask **0x1400** (HP|MP), short HP, short MP, then bytes (EMU `iw2d/kinoko UserHandler.handleUserChangeStatRequest`). Cosmic `HealOvertimeHandler` skips these 8 bytes. LOCAL `BotRegen.packet` writes the mask as 0; the real client writes 0x1400 (cosmetic unless a handler checks it).
- Skills: this client function adds **no** skill bonus; Improved HP Recovery (WZ `Skill.wz/100.img.xml` 1000000, `hp` 3/level up to 30, "while standing still"), Improving MP Recovery (2000000, no amounts in WZ), Endure (4200001/ Dagger skill: +3 HP +1 MP per level every 29 s... WZ `time` 29..), Spearman/other recovery skills are applied by the **server** (v95 GMS server; unobserved). Cosmic has no server-side passive code, so a v83 client probably adds none either. Treat bonus amounts as WZ-derived, interval from WZ `time`/"every 10 s". UNSOURCED for v83 client behavior.
- Cap on LOCAL server: `HealOvertimeHandler` HP <= `77 * map.recovery * 1.5`, MP < 1000, 1500 ms gate (mirrors HeavenMS-v83-upstream).
- Conflict: ayumilove 2009 formula compilation (WIKI, pre-BB): base HP 10 / MP 3 per 10 s; agrees with decomp. It also lists mage MP formula (INT-based) for Improved MP Recovery: not verified in client.
- LOCAL `BotRegen.java` already uses base 10/3 per 10 s: consistent.

## 4. Mob -> player damage and hit chance  -  CLIENT-RE for v95 only; pre-BB UNSOURCED

Client is authoritative in v83 (server trusts the damage in `TakeDamageHandler`). The client computes it in `CUserLocal::SetDamaged` (0x5343C0) via `CalcDamage::PDamage_2/MDamage_3`.

v95 physical (`shroom95:src/game/Stat/Stat.cpp` ~1727-1800, 2393-2430):
- mobPAD = mob attack PAD (`PADamage`), capped at 29999 (plus PAD buffs `nPAD_`).
- base = random in [0.85*PAD, PAD] (`get_rand(rnd, PAD, 0.85*PAD)`).
- def = `GetPDD`; `add = def*0.25`; fixed = round(add), pct = `floor(sqrt(add))` + `PsdDR*floor/100` (passive PDDR).
  If player level < mob level: `fixed -= min(4*lvlDiff, fixed)`, `pct -= min(2*lvlDiff, pct)`.
  `result = min(base - fixed, base*(100-pct)/100)`, min 1.
- then Invincible% and SwallowDefence% reductions, MesoGuard, mob PowerUp%, clamp [1, 999999].
- Magic: `MDamage_3` (same shape with MAD/MDD, not decoded in detail; MDD base `CalcBaseMDD`, Stat.cpp ~1358-1380).
Hit chance (`shroom95:src/game/Util/BaseUtils.cpp:121` `_anon_calc_evar`, `CheckPDamageMiss`/`CheckMDamageMiss`):
- `x = int(sqrt(playerEVA) - sqrt(mobACC))` (+ passive Er%), floored at 0; if mob level > player level: `x -= min(5*(mobLvl-playerLvl), x)`; mob misses if `x >= rand(0..100)`. `bCannotEvade` mobs skip it.
- Post-BB form; pre-BB unknown. The BB rework changed defense, so **do not assume** v83 equals this.
Pre-BB sources: only WIKI. ayumilove 2009 (`ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation/`) gives player->mob terms (WDEF x0.5/0.6); these are NOT mob->player. HeavenClient `CharStats.cpp` has a TODO, not a formula. So `BotHit.java` (0.85-1.0 range, WDEF 0.6/0.5, player hit curve) is unsourced for v83; the v95 form above is the best sourced candidate and shares the 0.85 low bound.
Open: pre-BB mob->player needs v83 client RE or a RaGEZONE/archive page (unreachable here).

## 5. Darkness accuracy penalty  -  CLIENT-RE (v95), one function

- Mob skill 121 (Darkness) sets `nDarkness_` on the player. Used in `CalcDamage::PDamage` (player attacking a mob), `shroom95:src/game/Stat/Stat_regen.ipp:37232` (`PDamage`), block at ~38604-38680, only on non-fixed-damage lines.
- Logic: if `nDarkness != 0`: roll `rand(0..100)`; if roll <= 20 the attack proceeds normally, otherwise the line does **0 damage (a miss)**, and the random-seed index is advanced by `int(rand(0..5)) + 1`. So 20% hit / 80% miss per attack line, independent of ACC/avoid.
  (`fcomp 20.0`; `test ah,0x41; jne` = roll <= 20 continues; decoded from asm, the 100/0/5/20 literals are `__real_4059.../4034.../4014...`.)
- Conflict/caveat: ayumilove-era wikis say only "reduces accuracy" with no number; `IsCalcDamageStat` (`Stat.cpp` ~2434) lists CTS_DARKNESS as a damage-affecting stat. The 80% miss figure is v95; v83 may differ (unverified). It does not apply to magic or fixed-damage lines in this block (not checked for magic path).

## Summary of confidence
| Item | Confidence | Gap |
| 1 Fall | CLIENT-RE v95 | v83 constants |
| 2 Trap | CLIENT-RE v95 | knockback units, safe zone |
| 3 Regen | CLIENT-RE v95 base; skills unsourced | skill bonus owner |
| 4 Mob dmg | v95 only; pre-BB none | no v83 source |
| 5 Darkness | CLIENT-RE v95 | v83 value |

## v83/v84 client (reversed)

Honest scope: NO readable v83/v84 binary exists on this machine, so nothing below is v83/v84-verified. Method: capstone disasm plus a Unicorn x86 emulator (runs the real client functions with hooked helpers) on the one readable pre-Big-Bang-era client available. Labels: EMU-RE = real client code executed in the emulator.

### Binary reality
- `D:/games/MapleStory/MapleStory.exe` (4,824,872 B, same size as the v84 installer exe): Themida-packed (random section names, .text raw size 0x2fb000 entropy 7.97, EP in last section). Useless.
- Originals extracted read-only from `porting-resources/clients/GMSSetupv83.exe` (4,286,088 B) and `GMSSetupv84.exe` (4,824,872 B): both Themida-packed the same way (entropy 7.97/7.98). Unpacking needs running the client (forbidden) or a Themida-unpacker setup.
- `D:/games/MSv84/` does not exist on this machine (no `client/`, `bypass/`, `opcodes/`). Ezorsia sources only hold patch addresses.
- `reference-sources/MapleResearch-v95-RE/` is a README only (no decompile).
- Only readable client: `D:/games/dreamms/DreamMS.exe` (8.8 MB, unpacked .text, PE stamp 2010-11-20, GMS v92 per docs/35; the custom mod lives in the Themida DreamMS.dll). Image base 0x400000, all VAs below are DreamMS.exe. v92 is pre-Big-Bang by date and by formula shape, but it is NOT v83/v84; the table-driven defense in A is probably v85+ (see A caveat).
- Scratch: `.../scratchpad/re/` (emu.py, t1-t7.py). Ids: TAKE_DAMAGE v92=0x35, HEAL_OVER_TIME v92=0x63.

### A. Mob -> player damage (EMU-RE, v92; transfer to v83/v84 unproven)
- Entry: `CUserLocal::SetDamaged` 0x913bb0 (sends op 0x35 at 0x91578f; 1500 ms invincibility `push 0x5dc` at 0x91576f). CalcDamage object = CUserLocal+0x3a38, RNG +0x3a58 (6 rolls drawn per hit, 0x409ec0 = rand32).
- Physical: `CalcDamage::<mob phys>` 0x70c3e0. Magic: 0x70c8a0 (same shape, uses mob MAD at +0x44/+0x48, roll 0.75..0.8 instead of 0.8..0.85, 0.3 factor).
- Steps (physical):
  1. Miss check (B). Miss -> 0.
  2. P = mobPAD + mobPAD_buff (mob+0x24 + +0x28), or attack-entry PAD if given; Threaten (skill 1201006) PAD buff is applied as percent; clamp 0..1999.
  3. base = rand[0.80P, 0.85P] * P / 100 (get_rand 0x70a410: lo + (rnd%10^7)*(hi-lo)/9999999). Measured: P=100 -> 80..85, P=200 -> 320..340. This is quadratic in PAD: an odd result I could not reconcile with gameplay; treat the PAD scale/field meaning as UNCERTAIN (low confidence).
  4. defense term (v92): `Standard PDD` table (StandardPDD.img from Etc.wz, 6 job groups x 201 levels, loaded at 0x724050 into 0xc36630, indexed [job/100%10][level] by 0x7063a0) plus stat terms. Measured with table T=0: term = 0.5*PDD + ~1 (top roll AND bottom roll both lose this; no separate 0.5/0.6 split here). With T>0: pdd>=T term ~ 0.5*pdd - 0.22*T; pdd<T term goes negative (damage goes UP when defense is below the class/level standard). Stats (STR/DEX/INT/LUK) add ~0.05-0.1 per point to the effective PDD, class-dependent weights (warrior vs others via 0x70c3e0 branch at 0x70c557); exact coefficients nonlinear, not fitted.
  5. then x(1 - v1/100) (a4+0x2c4), x(1 - v2/100) (a4+0x1114), meso guard split (a4+0x4c8 via 0x709500), x(mob+0xd4 / 100) if set, clamp [1, 199999] (v83 cap is 99999).
- Level gap: NO level-gap term in the damage step (mob level vs player level gave identical damage; only the dodge step uses it).
- Caveat: StandardPDD.img is absent from the v84 Etc.wz in `Cosmic/wz/Etc.wz` listing, so v83/v84 very likely use a simpler formula. Candidates from this binary for the simple form: damage = rand*PAD-ish minus 0.5*PDD, floor 1. BotHit's 0.85*PAD top is consistent with the 0.85 upper roll; the 0.6 bottom multiplier on def is NOT seen for mob->player here (0.5*PDD flat).
- Differences from v95 (Rebirth/shroom95): v95 = rand[0.85,1.0]*PAD, def*0.25 + sqrt terms with level gap. v92 = PAD^2 shape, table-based standard defense, no level gap in damage.

### B. Mob -> player hit/miss (EMU-RE, strong for v92 physical)
- Physical dodge: 0x70bff0. Miss iff roll(0..100) < Y, Y = clamp(100*A' / (4.5 * mobACC), 2, 80); thief jobs (job%1000/100 == 4) clamp to 5..95.
  A = player total avoid (0x70a2d0: stat EVA + buffs + skill %, cap 999). A' = A - floor((mobLevel - playerLevel)/2) when player level < mob level, floor 0. mobACC = acc+acc_buff capped 999. cannotEvade mobs skip (flag mob+0x208).
  Verified numerically: A=100, acc=100 -> 22.2%; A=200 -> 44.4%; level gap 10 -> 21.1%; thief floor 5%.
- Magic dodge: 0x70c190. roll R = U(0.1*A', A'); miss iff R > mobACC (so no dodge when A' <= mobACC; at A=200,acc=100: 55.6%).
- Differs from v95 (sqrt(EVA)-sqrt(ACC) and 5*levelGap) and from the ayumilove curve used in BotFight.hitChance.

### C. Player avoid / accuracy totals
- NOT found. The total is read from a precomputed SecondaryStat field (a4+0xf0 ZtlSecure, then + buff 0x709b40 + item/skill percent in 0x70a2d0); the updater writing it was not located (stat window weights DEX/LUK per class unconfirmed). Server-known baseline stays BotFight's DEX*0.8+LUK*0.5 style, unverified.

### D. Player -> mob (partial)
- Defense roll: 0x70c280 / 0x70c330 compute `mobDef * rand[0.5, 0.6]` (confirms the 0.5/0.6 split used in BotHit/BotFight for DEF against the top/bottom hit).
- Hit chance: 0x70a730 (PDamage-family, 7 rolls like v95) has an integer form `100*E / (255 + 10*max(0, levelGap))`; 10/255 = 0.0392 vs the wiki 0.07/1.84 = 0.038, so it is the same curve rescaled, but E and the avoid term were not decoded. BotFight.hitChance (1.84, 0.07) is consistent in shape; exact verification NOT done.
- Damage cap in this client 199999 (0xb360f8).

### E. HP/MP natural regen sender (EMU/disasm, v92)
- `TryRecovery` 0x9a9010 -> `SendStatChangeRequest` 0x9c70b0: op 0x63, int tick, int mask 0x1400, short HP, short MP, byte flags. Timer: +30 ms per call; HP fires at 10000 ms; MP at 10000 ms.
- Skills ARE client-side: HP amount = ftol((bonus + 10) * mapRecovery * [1.5 if chair/special flag]); MP amount = ftol((bonus + 3) * mapRecovery).
  - HP bonus = skill data of Improved HP Recovery 1000000 (warrior group, property "hp") via 0x6f0320; Endure 4100002 (410), 4200001 (420), another 43x skill 4310000; mages 0 here.
  - Warrior with 1000000 learned: HP interval drops from 10000 to 5000 ms (0x9a91c8..0x9a91df).
  - MP bonus (0x6f0470) = ftol(skillLevel(2000000 Improving MP Recovery) * 0.1 * characterLevel) for mages; Endure skills (410/420) via property at 0xc364f8/4.
- Standing still required: base recovery only when move action in {2,3,0x39,0x7d} (0x45dd10: stand1/stand2/alert-type); chair path (portable chair via 0x5a5310) and a few actions (9,0xa,0x36,0x37,0x81,0x82) take the other branch. Also blocked when HP/MP stat flags at +0x1d4/+0xb8c/+0x11a4 (stun-type) are set.
- Implication for bot: add skill bonus client-side (Cosmic does not add it server-side, so the client sent value includes it); Warrior w/ Improved HP Recovery heals twice per 10 s.

### F. Obstacle forceHP damage
- NOT located in v92: property names are not in clear in the exe (no ASCII/UTF-16 "forceHP"/"obstacle" strings), and SetDamaged 0x913bb0 has no direct E8 callers (called through a thunk/vtable). Keep the v95 decode in section 2 (forceHP >= 0, non-mob: damage = curHP - forceHP when HP > forceHP else curHP; sent with damagefrom -3, obstacleData in the trailing short). v83/v84 UNCONFIRMED.

### Not found / why
- v83/v84 formulas proper: binaries packed; running the client to dump is forbidden. A Themida unpacking setup (x32dbg+scylla on a sacrificial VM) or an IDB (RaGEZONE "v83 IDB", login-walled) is the real fix.
- C, F, and the player->mob hit decode: ran out of budget, not impossible in DreamMS.exe.
