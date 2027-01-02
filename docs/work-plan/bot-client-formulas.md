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

Source: decrypted v84 memory image `scratchpad/re/v84-dump.bin` (base 0x400000, code 0x401000-0xc52000). All VAs below are that image. Method: capstone disasm plus Unicorn emulation of the real functions (hooks only for ZtlSecure decode 0x417012/0x4775a6, RNG 0x41709b, getters 0x7a0bfc pdd / 0x7a0a47 avoid buff / 0x7a0cd6 mdef, meso guard 0x7b78ff). EMU = closed form compared with the emulated real function on random inputs, 0 mismatches. DIS = read from disasm, not emulated. The earlier DreamMS (v92) numbers are superseded; v92 differences are noted per item.

Conventions. `ZS(x)` = ZtlSecure field. Player basic struct (arg2/arg3 of the calc funcs, = CUserLocal+0x20c4): level +0xc, job +0x18, STR +0x24, DEX +0x30, INT +0x3c, LUK +0x48 (each followed by its checksum word). `g = (job % 1000) / 100`. SecondaryStat (= CUserLocal+0x213c): ACC +0xc0 (+0xcc buff), EVA +0xf0 (+0xf8 cs). Mob stat block = CMob+0x1a0: level +0, PAD +0x24 (+0x28 buff), PDD +0x34, MAD +0x44 (+0x48 buff), MDD +0x54, ACC +0x64 (+0x68 buff), EVA +0x74 (+0x78 buff), PAD% mult +0xd4, MAD% mult +0xe0, cannot-be-evaded flag +0x1e8. Cap for stat sums 999 (acc/eva) and 1999 (pad/mad/pdd).

### A. Mob -> player damage (EMU, high confidence)
- Caller `CUserLocal::SetDamaged` 0x99634d (vtable slot at 0xb90ee8; sends op 0x30 at 0x99766c; 1500 ms invincibility `push 0x5dc` at 0x997651). Physical calc `CalcDamage::mob_phys` 0x7b79f6; magic 0x7b7db5. RNG: the base roll is one draw from the CalcDamage stream (0x41709b); the miss check takes its own draw as argument. `get_rand(lo,hi) = lo + (rnd % 10000000) * 1e-7 * (hi-lo)`.
- Physical (0x7b79f6):
  1. miss check (B) -> 0.
  2. `P = clamp(mobPAD + mobPADbuff, 0, 1999)` (attack-entry variant uses entry PAD at +0x18 instead of mob PAD).
  3. `base = get_rand(0.80P, 0.85P) * P * 0.01`. PAD squared, confirmed by emulation: PAD 12 -> 1.15..1.22, PAD 90 -> 69..74, PAD 300 -> 720..765, PAD 1080 -> 9300..9900.
  4. Stat term (ftol): warrior (g==1) `S = (LUK+DEX)*0.25 + INT/9 + STR*2/7`; every other g `S = LUK*0.25 + INT/9 + DEX*2/7 + STR*0.4`.
  5. `pdd` = player total weapon def (0x7a0bfc: equip + buffs, cap 1999). `T = StandardPDD[g][level]` = table 0xc47570 (6 x 201 ints, loaded from `Base.wz/StandardPDD.img`; value = last defined key <= level, 0 before the first key). `d = pdd - T`.
     - `pdd >= T`: `sub = (L/1300 + S/900 + 0.28)*d*0.7 + (S*0.00125 + 0.28)*pdd`
     - `pdd <  T` and `L < mobLevel`: `sub = (L/550 + S*0.00125 + 0.28)*d*1.3 + (S*0.00125 + 0.28)*pdd`
     - `pdd <  T` and `L >= mobLevel`: `sub = (L/550 + S*0.00125 + 0.28)*d*13/(13 + (L-mobLevel)) + (S*0.00125+0.28)*pdd`
     (d is negative below T, so being under the standard defense RAISES damage; this is the only place the level gap enters damage.)
  6. `x = base - sub`; then `x -= x * ZS(a4+0x294)/100` (percent reduction); if `ZS(a4+0x474)` set, meso guard 0x7b78ff splits off a share (output ptr); if mob `+0xd4` != 0, `x = x * (+0xd4)/100`; `x = clamp(x, 1, 199999)`; ftol (truncate).
  7. Caller then applies a further percent cut from 0x787d84 (stance-type reduction, `dmg = dmg*(100-X)/100`) and a post-clamp to >=1 (not decoded further).
- Magic (0x7b7db5): miss check 0x7b7321, `M = clamp(mobMAD + buff, 0, 1999)`, `base = get_rand(0.75M, 0.80M) * M * 0.01`, `sub = (LUK*0.2 + STR/7 + DEX/6 + mdef) * k` with `k = 0.30` if g==2 (mage) else `0.25`; then same percent cut, meso guard, `+0xe0` multiplier, clamp [1,199999]. INT is not used.
- Worked results (emulated, hits at roll 0): lvl-1 beginner (g=0, STR/DEX/INT/LUK=4), pdd 0, snail PAD 12: 3; same with pdd >= 5: 1. Lvl-50 warrior STR 100, mob lvl 22 PAD 90: pdd 0 -> 98, 100 -> 53, 200 -> 8, 400 -> 1. (T[1][50] = 261.)
- v92 vs v84: same formulas, same constants (0.8/0.85, 0.75/0.8, 0.28/0.7/1.3/13, stat weights, 199999 cap, PAD squared). Different addresses and a different RNG helper (v92 0x70a410). Doc claim "PAD 12 snail hits ~1": true for a character at/above the standard defense; below T the table term adds damage (3 for the lvl-1 beginner).

### B. Mob -> player hit/miss (EMU, high)
- Physical dodge 0x7b71c5(mob, _, player, secondary, rnd). `A = clamp(ZS(a4+0xf0) + 0x7a0a47(buff), 0, 999)`; if `playerLevel < mobLevel`: `A -= (mobLevel - playerLevel) / 2` (floor, min 0). `ACC = clamp(mob+0x64 + mob+0x68, 0, 999)`. `Y = 100*A / (4.5*ACC)`; clamp Y to [2, 80] (g==4, thief: [5, 95]). Player dodges (mob misses) iff `(rnd % 10^7)*1e-5 < Y`. Constants: 4.5 @0xb50338, 80 @0xb50328, 2 @0xb50330, 95 @0xb50320, 5 @0xb499c0.
- Magic dodge 0x7b7321: same A (level-gap reduced); `R = get_rand(0.1*A, A)`; dodges iff `R >= ACC` (mob MAD acc uses the same ACC fields).
- The cannotEvade flag (+0x1e8) is not tested inside these; caller-side not located.
- Same as v92 byte for byte (only addresses differ). Differs from v95 (sqrt-based) and from BotFight's old curve.

### C. Player avoid / accuracy totals (DIS, high for the base terms)
- Writer: the SecondaryStat basic-stat function 0x7a18ff (stores through setter 0x417060 into +0xc0 ACC, +0xf0 EVA; truncating int division).
- Avoid (EVA): `LUK/2 + DEX/4` for everyone, except job 51x (Brawler line) `LUK/2 + DEX*1.5`, and job 52x (Gunslinger line) `LUK/2 + DEX/8`. (0x7a22cc / 0x7a2365 / 0x7a23e2 / 0x7a247f)
- Accuracy (ACC): g in {3,4}: `DEX*0.6 + LUK*0.3`; g==5: Brawler 51x `DEX*0.9 + LUK*0.3`, others `DEX*0.6 + LUK*0.3`; everyone else (warrior, mage, beginner): `DEX*0.8 + LUK*0.5` (ftol). (0x7a24ac.., 0x7a252d.., 0x7a2711)
- Totals used in combat: ACC = base + buff (+0xcc) clamp [0,999]; EVA = base + buff getter 0x7a0a47 clamp [0,999]. Equipment/skill bonuses are added by other update paths (not decoded here).
- Magic accuracy used by the player attack hit check (D) is separate: `5 * (INT/10 + LUK/10)`.
- v92: same (bowman/thief 0.6/0.3, Brawler 0.9/0.3 and the 1.5 DEX avoid were visible there too).

### D. Player -> mob (partly verified)
- Physical hit chance (DIS), big function `CalcDamage::PDamage` 0x7b2a06 at 0x7b326e (generic path; a variant at 0x7b315f for one attached-state case uses `255 + 150*gap` with the same 0.7/1.3 roll): `ACC = clamp(ZS(a3+0xc0)+ZS(a3+0xcc), 0, 999)`, `gap = max(0, mobLevel - playerLevel)`, `p = 100*ACC / (255 + 10*gap)`, `x = get_rand(0.7p, 1.3p)`, `EVA = clamp(mob+0x74 + mob+0x78, 0, 999)`; MISS iff `x < EVA`. Per-hit (7 rolls used across the hits). Constants 0.7 @0xb50228, 1.3 @0xb502c0, 255 @0xb502e8, 10 @0xb499c8.
  - Hit probability (uniform x): `P = clamp((1.3p - EVA) / (0.6p), 0, 1)`. 0% at `ACC = EVA*(255+10gap)/130 = EVA*(1.96 + 0.0769*gap)`; 100% at `ACC = EVA*(255+10gap)/70 = EVA*(3.64 + 0.1429*gap)`. The community "1.84 + 0.07*gap" form is an approximation of this; use the exact form above.
- Magic hit (0x7b6ee5, 0x7b5da8): `acc = 5*(INT/10 + LUK/10)`, `p = 100*acc/(255+10*gap)`, `x = get_rand(0.5p, 1.2p)`, miss iff `x < EVA`. (DIS)
- Mob defense (DIS, 0x7b4a37..0x7b4acc): `D = clamp(mobPDD + buff, 0, 1999)`; `damage -= get_rand(0.5D, 0.6D)` (physical). Confirms the 0.5/0.6 split. Skipped for several skills (the compare chain at 0x7b4a03 lists them) and element modifiers (0x7b5444) are applied before.
- Damage range, mastery, skill %: see D2 below (EMU, 0 mismatches).

### D2. Player -> mob damage per line (`CalcDamage::PDamage` 0x7b2a06, EMU: 400 random 2H-sword cases, 0 mismatches vs the emulated function)
- Per hit line RNG: 7 pre-generated values (0x41709b), drawn in sequence; frac = (rnd % 10^7) x 1e-7 (1e-7 @0xb502d0). Draws per line: d0 unused, d1 hit roll, d2 stat roll, d3 PDD roll (one extra draw only if damage < 0 before the clamp).
- Hit: see D (`x = 0.7p + (1.3p - 0.7p) x frac`).
- Stat roll: `f = (masteryStep x 5 + 10) x 0.009` (0.009 @0xb502e0; mastery step = level-data field +0x124 of skill 1100000 / 1200000 / 11100000 via 0x786aa2, 2H sword uses the 1H sword skill); `lo = main x f`, `hi = main`, `U = lo + (hi - lo) x frac`. main = STR (DEX for bow/crossbow/gun), sec = the other stat.
- `d = (U x mult + sec) x WATK x 0.01`. If player level < mob level: `d = (100 - gap) x d x 0.01`.
- Defense: `p = min(1999, pdd1 + pdd2)`, `d -= 0.5p + (0.6p - 0.5p) x frac`.
- Skill damage % AFTER the defense subtraction: `if pct > 0: d = pct x 0.01 x d` (the community "skill % before defense" is wrong for v84).
- Clamp `d` to [1, 199999] (0xb502c8), truncate (ftol). Fighter has no crit (crit needs the stat crit > 0). Elemental amplification (0x7b52f6, 0x7b54b4) is identity for physical skills.
- Weapon multiplier (type = itemId / 10000 % 100, 0x462cca; action codes 5..15 swing, 16+ stab): 30, 33 = 4.0; 31/32/37/38 = 4.4 swing, 3.2 stab; 40 (2H sword) = 4.6 both; 41/42 = 4.8 swing, 3.4 stab; 43 spear 3.0 swing, 5.0 stab; 44 polearm 5.0 swing, 3.0 stab.
- Code: `BotFight.damage`, `mult`, `mastery`, `minDamage`; pinned by 12 golden rows from the emulated function in `BotFightTest.lineDamageEqualsTheClientFunction`.
- Not modelled (not needed for the Fighter bot): crit, buff multiplier arrays, M+0x194 / M+0xec, 0x787732.
- Roll constant corrected, and the PDD roll is always drawn: see D3 (the 1e-7 above is 1.00000010000001e-7).

### D3. Physical damage for every weapon (`CalcDamage::PDamage` 0x7b2a06, EMU: thousands of random cases, 0 mismatches vs the emulated function)
- Roll: `U(a, b) = lo + ((hi - lo) x r) x 1.00000010000001e-7`, r = rnd % 10^7 (0xb502d0; `lo == hi` returns lo); percent rolls `r x 1.00000010000001e-5` (0xb50268); mastery factor `0.009000000000000001` (0xb502e0). `BotFight.roll`; `BotFight.damage` uses it.
- Draws per line, in order: d0 immunity (always drawn, value unused), [Snipe roll | prop roll for 4121008 / 21110006], hit, [swing roll for 1121006 / 1221007 / 1321003 / 1221009: `U(0, 5) < 3` = swing], stat, defense (always drawn unless 1311005 / 4111004 / 4211002 / 5121004), [crit if the crit gate holds], [one more if the line is below 0 before the clamp].
- Weapon type = `item / 10000 % 100` (0x462cca), valid 30..33, 37..49. Formula `d = (U(main x f, main) x mult + sum(secondary stats)) x WATK x scale`, `f = (mastery step x 5 + 10) x 0.009`, scale 0.01 unless noted (jump table 0x7b52a6). Action codes 5..15 swing, else stab.
  - 30 1H sword STR 4.0 + DEX; 31 / 32 / 37 / 38 axe, BW, wand, staff STR 4.4 swing / 3.2 stab + DEX; 39 STR 4.2 (job 500: 3.0); 40 STR 4.6; 41 / 42 STR 4.8 swing / 3.4 stab; 43 spear 3.0 swing / 5.0 stab, 44 polearm 5.0 / 3.0 (STR + DEX; Dragon Roar 1311006: 4.0).
  - 33 dagger: job `(job % 1000) / 100 == 4` LUK 3.6 + STR + DEX, otherwise STR 4.0 + DEX. 47 claw LUK 3.6 + STR + DEX; 45 bow DEX 3.4 + STR; 46 crossbow DEX 3.6 + STR; 48 knuckle STR 4.8 + DEX; 49 gun DEX 3.6 + STR.
  - Lucky Seven 4001344 / Triple Throw 4121007 (claw): `U(LUK / 2, LUK) x 5.0`, nothing added.
  - Not a shoot action (shoot set: 0x16..0x1b, 0x38, 0x5d, 0x58, 0x4d, 0x56, 0x57, 0x63, 0x5c, 0x64, 0x77, 0xa8, 0xa9): bow / crossbow DEX 3.4 + STR scale 1/150; claw LUK 1.0 + STR + DEX scale 1/150 (not for 4221001 / 4121008); gun DEX 1.0 + STR scale 0.005 (actions 0x4e / 0x4f: 1.8, scale 0.01; 0x5f / 0x60 and 5201002 / 5221003 / 5221007 / 5221008 use the normal gun line). Action 0x20: STR 1.0 + DEX scale 0.005.
  - The mastery step is the caller's: it counts only on the matching attack kind (ranged weapons on a ranged attack, melee on melee), 0 otherwise (0x786aa2).
- Level penalty `(100 - (mobLevel - level)) x d x 0.01` when the mob is higher; Flamethrower 5211004 / Ice Splitter 5211005 x0.5 unless the bullet item / 1000 is 2331 / 2332.
- Ranged WATK getter 0x7a0add: `W = clamp(T + trunc(T x pct / 100), 0, 1999)`, T = attack + bullet attack (0 without a bullet); `BotFight.rangedWatk`. The Item.wz property of the bullet attack is unconfirmed (caller's job).
- Elements (0x7b5444 state function, 0x7b52f6 skill element, 0x7b54b4 weapon charge): states 0 normal / 1 immune `(1 - a) d` / 2 strong `(1 - (a/2 + b)) d` / 3 weak `max(d, (a/2 + b + 1) d)` capped 199999, `a = 1.0` (3111003 / 3211003: `x x 0.01f`), `b` = item boost 0. Client element index: 1 ice, 2 fire, 3 lightning, 4 poison, 5 holy. Charge buff (1211003..1211008, 1221003 / 1221004): `d = state fn(damage% x 0.01f x d, a = z x 0.01f)` on the charge element (Fire / Flame 2, Ice / Blizzard 1, Thunder / Lightning 3, Holy / Divine 5).
- Defense: `D = clamp(pdd1 + pdd2, 0, 1999)`, `d -= U(0.5D, 0.6D)`; `base = trunc(d)`; skill percent `d = pct x 0.01 x d` when above 0.
- Crit (0x7873cd weapon crit skill, gate 0x7b4bd2..0x7b4c7d): weapon skill 3000001 (bow / crossbow, ranged attack), 4100001 (claw, ranged attack), 15110000 (knuckle) level data `prop` +0xf4 = rate, +0xd0 = damage %; `rate = prop + clamp(SE >> 8, 0, 100)` (+ Stun Mastery 5110000 on a stunned mob), `dmg = cdm + (SE & 0xff) + (cdm == 0 ? 100 : 0)` when SE > 0, 100 when 0; crit needs rate > 0, dmg > 0 and (weapon skill learned or SE != 0 or stun); never for 3211003 / 4111004 / 4221001. Roll `r x 1.00000010000001e-5 < rate`; crit adds `(dmg - 100) x 0.01 x base` AFTER the skill percent (to the defense-subtracted, truncated value).
- Skill specials: Snipe 3221007 (ranged) `trunc(199999 - 10000 x U(0, 1))`, no hit roll; Assassinate-style 4121008 / 21110006 roll `prop`; Brandish 1121008 line 2 forced swing; Barrage 5121007 / 15111004 line 5 `x2`, line 6 `x4`; no PDD: 1311005 / 4111004 / 4211002 / 5121004.
- Code: `BotFight.physLine` (`Striker`, `Move`, `PhysMob`, `Charge`, `Crit`, `Hit`), `formula`, `weaponType`, `rangedWatk`, `weaponCritSkill`, `chargeElement`; `attacker()` takes main / secondary / multiplier from `formula`. Pinned by `BotFightTest` `meleeLine...`, `rangedLine...`, `rangedAttackIsTheClientsWatkGetter`, `critLine...`, `elementLine...`.
- Not modelled (DIS only / unconfirmed, taken as 0 or neutral): item terms A+0x48..0x54, 0x633, 0x657 (element boost), 0x677..0x683, mob flags 0x120 / 0x144 / 0x1e8 / 0xec, double damage C+0x7f8, T+0x7c floor and boss, fixed-HP skills 1009 / 1020, action 0x3c crit, Cygnus branches (Aran's Combo Ability and Combo Critical: section K). DIS only, not proven: Assassinate 4221001, Shadow Meso 4111004 (the model does not reproduce the real function), Rolling Spin, Combo Tempest, the Shadow Partner mirror (2nd half = first-half line x skill +0x144 / +0x148 %, not a halving), Wind Walk / Vanish, Bullseye; Energy Charge, Berserk and Concentrate not located.

### D4. Magic damage per line (`CalcDamage::MDamage` 0x7b5da8, EMU: 800 + 150 random cases, 0 mismatches vs the emulated function)
- Caller 0x993756. Roll scale: `U(a, b) = lo + ((hi - lo) x r) x 1.00000010000001e-7` with r = rnd % 10^7 (const @0xb502d0; NOT 1e-7, so r = 10^7 - 1 gives exactly hi). Percent rolls (crit) use `r x 1.00000010000001e-5` (0xb50268). `lo == hi` returns lo.
- Draws per line, in order: d0 (immunity roll, unused when the mob flag is 0), d1 hit, d2 stat (Heal: its own roll), d3 magic defense, d4 crit (only if crit rate > 0 and crit damage > 0). Fixed-damage skills use d0 and d1 only.
- Hit: `acc = 5 x (INT/10 + LUK/10)` (integer divisions), `gap = max(0, mobLevel - level)`, `p = 100 acc / (255 + 10 gap)`, `x = U(0.5p, 1.2p)`, miss iff `x < EVA`, `EVA = clamp(mob+0x74 + mob+0x78, 0, 999)`. Fixed damage skill (level data +0xdc `fixdamage`): `p = 100 level / (255 + 150 gap)`, `x = U(0.7p, 1.3p)`, hit returns exactly the fixed value, no other term.
- Stat: `Mx = clamp(mad1 + mad2 + extra, 0, 1999)`; if buff percent > 0: `Mx += trunc(Mx x pct / 100)`, cap 1999. `f = (mastery x 5 + 10) x 0.009000000000000001` (0xb502e0; mastery = level-data +0x124 of the attack skill itself; Evan reads 22170001). `X = ((0.058 Mx)^2 + 0.5 INT + 3.3 x U(Mx f, Mx)) x skillMad x 0.01`. Then `d = (amp x X) x 0.01`, amp = Element Amplification % (2110001 / 2210001 / 12110001 / 22150000 level data +0x148 when the job fits, else 100).
- Heal 2301002: `xx = U(0.2 INT, 0.8 INT)`, `A = (1.5 xx + LUK) x hp% x 0.01` (level-data +4 `hp`), `X = (A x (1 + 0.3 N)) x Mx x 0.005 / N` (N = party members healed), then the same pipeline (amp, element vs an undead mob, defense, ...).
- Element (skill element index: 1 ice, 2 fire, 3 lightning, 4 poison, 5 holy; mob states `mob+4+4i`, 0 normal / 1 immune / 2 strong / 3 weak; element ignore b = 1, extra a = 0 for a bot): immune `(1 - b) d`, strong `(1 - (b/2 + a)) d`, weak `max(d, (b/2 + a + 1) d)` capped 199999. Composite 2111006 = half on fire (index 2) + half on poison (4); 2211006 = half on ice (1) + half on lightning (3). 3111003 / 3211003 use `b = x x 0.01f` (float 0xb4f494).
- Defense: `D = clamp(mobMdd1 + mobMdd2, 0, 1999)`, `d -= U(0.5D, 0.6D)` (no extra draw, no clamp here).
- Crit (Sharp Eyes buff word = rate << 8 | 100 + damage %): `rate = clamp(SE >> 8, 0, 100)`, `bonus = max(0, (SE & 0xff) - 100)`; when both > 0, `x = r x 1.00000010000001e-5 < rate` gives `d = (bonus x 0.01 + 1) d`.
- Charge (`charge` units): `d = ((charge x 90 / dv + 10) d) x 0.01` (integer divide), dv = 1000 for 3221001, 1121001, 1221001, 1321001, 2121001, 2221001, 2321001, 5101004, 5201002, 14111006, 15101003; 500 for 22121000, 22151001; else 2000.
- Weapon element boost `w = [100, rma1, rma2, rma3, rma0, rma4][elementIndex]` for index 1..5 (else 100), `d = (w x d) x 0.01`; no weapon gives 0. Finally clamp `d` to [1, 199999], truncate.
- DIS only / unconfirmed, taken as 0 or neutral in `BotFight.magicLine`: item-derived terms A+0x62f / 0x633 / 0x657 / 0x677..0x683 (mob-type %, boss roll, per-element, crit rate and damage, boss 0x67f / 0x683), T+0x7c damage floor, mob flags 12c / 144 / 1d0 / f8 / 1e8, double damage, the mob-code skills 9000..9002. Heal target gather 0x68f2da is DIS only; the ally heal amount is not in the client code read, likely server-side, unproven.
- Evan Critical Magic 22140000 (MDamage 0x7b5f8a..0x7b5fe2, job / 100 == 22 or 2001): level data `prop` (+0xf4) is added to the rate and `damage` (+0xd0) - 100 to the bonus, on top of the Sharp Eyes word and the item terms; `BotMagic.critical` feeds it as `rate << 8 | damage`, pinned by `BotMagicEvanTest`. Element index space (CONFIRMED part): skill element `[skill+0x10]` indexes the mob states `mob+4+4i` (0x7b52f6) and the item boosts `A+0x657+4i` (8 ints, cleared at 0x4f2486, filled at 0xa5e780); dark = 6 continues the verified order (ice 1, fire 2, lightning 3, poison 4, holy 5) but the char -> index loader (a StringPool switch) is not isolated, so `d` = 6 stays inferred. Dark skills: Evan 2215 / 2216 / 2218 only.
- Code: `BotFight.magicLine`, `magicHitChance`, `roll`, records `Caster` / `MagicSkill` / `MagicMob`; pinned by 13 golden rows in `BotFightTest.magicLineEqualsTheClientFunction`.

### D5. Summon damage (EMU, `BotSummon`)
- `CSummoned::TryDoingAttackManual` 0x7c99cf: physical calc 0x7b6ae3 (call 0x7cace4), magic calc 0x7b6ee5 (call 0x7cac56); magic for skill ids 2121005, 2221005, 2311006, 2321003, 12001004, 12111004 (loader 0x7d2709). 400 + 400 random cases, 0 mismatches; 12 golden rows in `BotSummonTest`.
- Physical: hit p = 100 min(999, acc) / (255 + 10 gap), miss iff U(0.7p, 1.3p) < avoid; damage ((scaled x f) x 2.5 + flat) x pct x 0.01, f = (r % 1e7) x 3.0000003e-8 + 0.7; flat STR / scaled DEX (Cygnus variants differ).
- Magic: hit as D (U(0.5p, 1.2p)); damage ((0.058 mad)^2 + INT/2 + 3.3 U(mad f, mad)) x pct x 0.01, f = (mastery x 5 + 10) x 0.009, mad clamped 0..1999.
- Element: immune 0, strong x0.5, weak x1.5 (cap 199999). Not modelled: mob flags +0x120 / +0x1e8, Bullseye 5220011, fixed-damage mob term. Packet bytes (cast 5th byte, summon id, dr words, crc) unconfirmed: no summons recorded.

### E. HP/MP natural regen (DIS, high)
- Sender `SendStatChangeRequest` 0xa69c4d(hp:short, mp:short, flag:byte): op 0x59 (HEAL_OVER_TIME), tick, int mask 0x1400, short HP, short MP, byte. Caller `TryRecovery` 0xa4d05a (CWvsContext), called each frame; each call adds 30 ms to timers at CWvsContext+0x3540 (HP) / +0x354c (MP).
- Gates (HP and MP): player must be hurt (maxHP > curHP / maxMP > curMP); SecondaryStat flags at +0x1d4 and +0xa54 (stun-type, via 0x4f9477/0x4f9496) must be 0; current action (CUserLocal+0x88 action id) must be a stand action {2, 3, 0x27, 0x66}, so standing still is REQUIRED; while on a chair, actions 9/0xa (or 0x24/0x25/0x6a/0x6b) are accepted and the chair's own recovery value (0x5e771e) replaces the skill formula.
- HP: interval 10000 ms; warrior (g==1) with skill 1000000 learned: 5000 ms (0xa4d172). Amount `ftol((hpBonus + 10) * rate)`, `rate` = field recovery rate (CField+0x160, default 1.0) times 1.5 if state flag at CWvsContext+0x2cb8. `hpBonus` (0x786f7f): warrior g==1 -> property `hp` of skill 1000000 (Improved HP Recovery, level data); job 410 -> skill 4100002 `hp`; job 420 -> skill 4200001 `hp`; else 0.
- MP: interval 10000 ms. Amount `ftol((mpBonus + 3) * rate)`. `mpBonus` (0x78706f): mage g==2 -> `ftol(skillLevel(2000000, Improved MP Recovery) * characterLevel * 0.1)` (characterLevel byte at +0x33); jobs 410/420 -> their Endure skills' `mp`; job 111 -> skill 1110000 `mp`; 1111 -> 11100000; 121 -> 1210000 (each `mp` property).
- Endure (warrior skill 1000002, thief lines): `0x787251` returns property*1000 ms and is used as the interval only for chair/sit actions (0x24/0x25/0x6a/0x6b path); not the standing interval.
- OWNER TRUTH (client-truth.log / combat-truth.log, crossbowman, 126 HEAL_OVER_TIME): packet is 13 bytes `tick, 0x1400, hp:short, mp:short, 0x00`; HP and MP are separate packets (`hp=0 mp=3` every 10.0 s, `hp=10 mp=0`), a zero/zero packet is never sent. MP ticks keep coming every 10 s while walking and while idling on a ladder/rope (stance 14-17), so the MP timer is NOT gated by standing (the gate above is HP only in practice). HP ticks (only 2 seen, owner at full HP otherwise) came 9.6 / 9.7 s after his last move packet, standing (stance 4). No sign of a pause after a hit (data too sparse).
- Rope/ladder fragments (shroom95 `CMovePath::AddNewElem`, MovePath.cpp:175): `fh = pfh ? pfh->GetSN() : pLR ? -pLR->dwSN : 0`, so on a rope/ladder the fragment's foothold is minus the ladderRope serial (Map.wz child name, 1-based); remote clients draw him on the ladder's layer from that. The owner's fragment bytes are not in the log (only the first 32 payload bytes, header alone is 33); BotTruth now logs a whole MOVE_PLAYER. Confirmed on the v84 image itself: `CMovePath::AddNewElem` 0x6a1859 builds the same `fh` (and 0 when airborne); the owner's recorded jump / down-jump fragments are pinned in `BotBodyTest.fragmentBytesEqualTheOwnersRecordedOnes`.
- v92 vs v84: same structure; v92 stand actions were {2,3,0x39,0x7d} (action table shifted), v92 had an extra 43x job path. Opcode 0x63 (v92) vs 0x59.

### F. Obstacle damage (EMU/DIS, item 3 of the parity loop)
- Per-frame check `CUserLocal::Update` 0x981bea, `GetCollideObstacleRect` 0x657f85: strict IntersectRect of the player rect (x-22, y-65, x+22, y) unioned with the previous-position rect against each obstacle rect (closed form 300 random cases, 0 mismatches). Invincibility after a hit 1500 ms (0x5dc, this+0x1ff0).
- Damage `d` = obstacle damage (Map.wz default 10); if `d > 10`: `d = d - d/10 + rand % (2 x (d/10) + 1)`.
- forceHP (non-mob hit, block checked for dir -20..39, 0 mismatches): if `forceHP >= 0` then `damage = HP > forceHP ? HP - forceHP : HP`. Confirms the v95 reading in section 2 for v84.
- Disease data short = `((disease & 0xff) << 8) | (level & 0xff)`. SetDamaged 0x99634d: no mob -> `byte -2/-3, byte 0, int damage, short data, byte 0`.
- Knockback: `a = 90 - 30 x dir` used as radians, `vx = ftol(cos(a) x 400)`, `vy = ftol(sin(a) x -400)`, flipped Obj negates vx. Zero force: `vx = 270 x sign(posX - prevX)`, `vy = -270` if `posY - prevY <= 0` else 0.
- Map.wz property ids (names inferred, not decoded): 0x5e0 obstacle flag, 0x5e1 damage [10], 0x5e2 mobdamage [0], 0x5e3 dir [0], 0xb30 disease, 0x64d level, 0x131f forceHP [-1], 0x13ff targetField.
- Code: `BotHazard.trap`, `BotHazardTest`. Unresolved: extra rect offset in UpdateObstacleInfo (0x657ee0..0x657f1e), layer alpha fade (Gr2D.dll), the 30 ms previous-position union vs the bot's 8 ms tick, prone rect, stance 0x12 gate, repeat / autoActive / s1 obstacles.

### F2. Bot attack packet bytes (item 1)
- Ranged head, 429 real RANGED_ATTACK rows (client-truth.log, first 32 bytes): byte 0 = field key (1 after the login SET_FIELD, 0 after a map change: 150 / 279 rows); bytes 1-8 and 10-17 = 0xFF (dr0..dr3); byte 9 = count << 4 | lines; skill int; randomDr and crc = random 32 bits each; bytes 30-31 = `1C 18` in every row. Bot now writes exactly this (`BotPackets.attack`, `Bot.fieldKey`), pinned by `BotPacketsTest.headMatchesTheRealClient`.
- Per mob (sender 0x98c6a8..): oid, hitAction (0x67ac02 call at 0x98ad84 / `0x67eb9d`), foreAction = `(facing << 7) | id` (0x98c724..0x98c738): facing = `0x679efc` (1 if the mob template noFlip flag [+0x1a0] is set, else the move action's low bit, 0x67ac66), id = raw action >> 1 mapped by 0x67ac66: 1 -> 0, 2 -> 1, 3 -> 2, 6 -> 3, 16 -> 38, other -> 1. Then frame (0x7cb547), then `(flag << 7) | (stat index & 0x7f)` with stat index = `[mob+0x4c4]` (0x98c843). Code: `BotPackets.foreAction`.
- NOT resolved: frame and stat index are written 0 (the animation frame clock of the controlling client and the status counter are not tracked by the server; the server parser ignores both); the 6 bytes after `1C 18` (heads truncated at 32 in the log); the per-mob crc (int, needs a per-session value); the close-range tail bytes (whole close-range packets were never logged); the header encoder (0x98c377 / 0xda8f97) is VM-virtualized and unreadable.

### F2. Shot target search (DIS, `tools/v84/v84_mem.bin`, base 0x400000; OWN 31,000 shots of client-truth.log)
- A shot's line is 28 px over his feet. A skill in 0x788b62 (and 15111006) searches the flat line or its own box. Every other shot calls 0x68f578(x, near, far, y, 4, linked): 20 px strips from him to his range, each `distance / 4` high above and below the line; the first strip that meets a mob's body wins. A linked mob (homing) is tried first.
- Recorded hits inside it: 99.9% of 28,309 Lucky Seven and 2,183 Arrow Blow mobs (the flat line: 93% and 84%). `BotRanged.Cone`, `BotRangedTest`.
- Teleport: a type 4 fragment where he stands, one step (30 ms), a type 3 one at the landing, 1 px over the floor (`BotBody.hop`); the distance is Skill.wz `range`.

### G. Mob knockback (DIS, v84 image; all VAs base 0x400000)
- Who runs it: only the attacking player's own client. `OnDamaged` 0x67ec73 (called from the queued damage record, 0x67e1ee) reaches the knockback call 0x67ee9f only after `cmp [ebp+8], [CWvsContext+0x1298]` at 0x67edb3, i.e. record attacker id == local character id. A record queued by 0x68121d for a remote attack (attacker id = the other player) falls through to 0x67eea4 (hit effect, damage number) and never calls 0x6818c3. So a hit by another player, or by a bot, moves nothing on the owner's client whatever hitAction the server broadcasts. Knockback only shows if the attacker's client is also the mob's controller (it runs the mob physics and reports it in MOVE_LIFE); that is why Cosmic hands control to the damage leader (`aggroMonsterDamage`). A bot has no client, so nothing can run this for him.
- Gates before 0x6818c3 (0x67ec73): mob is mobile (`0x67f2b1` false: template +0x40 is the move class built at 0x694100 from the Mob.wz `fly` / `move` / `jump` nodes: 0 none, 1 move, 2 move+jump, 3 fly; stand-only mobs never move or get hit-state); `[ebp+0x28]` hit flag non-zero; the mob is grounded (vec controller +0x110) or `[mob+0x334]` / `[mob+0x524]` set; the hit-state timer `[mob+0x3cc]` is 0 (0x67ee41), or the skill is one of 0x4e23ef / 0xe6935c / 0xd72a0e / skill/100 == 0x15 / id 0x7d0.
- hitAction chosen by the attacker, `0x67eb9d(mob)`: `n = template[+0x220]` = number of Mob.wz children starting with `hit` (counter filled in the child loop at 0x695875..0x695a86); `n > 0` -> `6 + rand() % n`, else -1 (byte 0xFF). Almost every mob that has the node has exactly `hit1` (WZ: all 80 fly, 710 move, 188 move+jump mobs and 191 stand-only mobs have `hit1`; 430 stand-only mobs and 1 move mob have none), so the byte is 6. It is written per mob in the attack packet (sender 0x98c70d, `[rec+4]`), then `foreAction = (facing << 7) | (current action & 0x7f)` (0x679efc, 0x67ac02), `frame` = animation frame (0x7cb547), then `(flag << 7) | (stat index & 0x7f)`. The server parser skips all four bytes.
- `0x6818c3(hitAction, ...)` reaction: hitAction 6..8 is a hit action. Hit duration = animation length of that action (0x67acc9), state timer `[mob+0x3cc] = now + max(1000, duration)` (0x681a50..0x681a78), so a mob is knocked back at most once per hit-state window (>= 1 s). An attack/skill already running (action 12..37) is not interrupted by hitAction 6..8 unless `a9 != 0` (0x68198f..0x6819a0). Knockback is applied only if `duration - elapsed >= 90 ms` (0x681bcb) and hitAction in 6..8.
- Impulse `0xa0340c(duration, vx, 0, param, kind, ...)` on the mob's vec controller (this+0x118): default `vx = 130`, `param = 40000` (0x681d41); kind 2 (case 0x681c61) `vx = 300`, `param = 20000`; kinds 3..9 use other fixed values or a random pick (0x681c72..0x681d11); `a9 != 0` uses vertical `-450.0` (0xb499d8), kind 10 `-650.0` (0xb499e0) through 0xa06308. vx is negated when the hit came from the other side (0x681d4d, 0x681d53).
- `pushed` (Mob.wz info/pushed, StringPool id 0x65a; template loader 0x694bfc stores it at template +0x10c/+0x114, secure int): the record constructor 0x68121d turns kind 1 into kind 0 when `damage < GetPushed()` (0x687769), and OnDamaged 0x67ec73 skips 0x6818c3 for kind 0, so a hit under `pushed` gives no hit state and no knockback. There is no separate boss branch on the moving path: bosses simply carry big `pushed` values (340 of 486 boss templates have >= 1000, 140 have 1..999, 6 none; non-bosses: 930 > 0, 175 = 0, 9 none). Absent = 0 = always. Per-hit damage compared is the largest line the bot rolled (the per-line split of a multi-line hit was not traced).
- Kind per attacker (attack function ~0x98b520..0x98bd8d): default 1; 2 for Power Knock-Back (3101003, 3201003) or when the held weapon's Character.wz `info/knockback` percent beats `rand % 100` (only bows/crossbows 145xxxx/146xxxx carry it: 26..45). The Fighter's swords/axes and all his skills give kind 1. Kinds 3..10 (other fixed values / random pick, 0x681c72..0x681d11) belong to attackers the bot does not have.
- Not found: the vx sign rule beyond "away from the attacker".
- Kinds of the Aran and Evan pushes (`BotMobs.push`, `BotMobDrive.land`): 4 Dragon Thrust 22141001 (its `prop`, no boss): onto the line user.x +-300 + rnd(20) - 10 on the side he faces, 1000 px/s, 300 within 100 px; 5 Final Charge 21100002: line user.x +-(250 + mob frame width), 700 / 60 px/s, bosses and `pushed` not checked; 6 Rolling Spin 21110006 (no boss): user.x +-(130 + width + rnd(20) - 10) on the mob's side, 300 px/s (0x681c9f..0x681d11). Within 100 px a mob goes onto the line, within 10 px or past it it stops (0xa03808, 0xa037c5). 10 Final Toss: up at 650 px/s; a mob in the air hit by an Aran with Final Toss: 450. An Aran's hit staggers a mob still in its hit state (0x67ee71).
- When: the blow lands on the mob after the hit's delay (the record is queued, 0x67e1ee), not when the packet leaves.

### H. Server-driven mobs (`BotMobs`, all VAs base 0x400000)
- Why: the bot has no client, so G's knockback and the mob reports (MOVE_LIFE) never happen. When the bot leads the damage the mob has no player controller; the server broadcasts MOVE_MONSTER itself (`PacketCreator.moveMonster`, same bytes as `MoveLifeHandler`).
- Stance byte of a path fragment = raw action << 1 | facing left; 0x67ac66 maps raw 1 -> `move`, 2 -> `stand`, 3 -> `jump`, 6 -> `fly` (names decoded from the table 0xc45980, StringPool 0x16ac / 0x40e / 0x16a7 / 0x169f). Walking mobs were sent as raw 3: they showed the one-frame `jump` picture and slid. Hit (6..8), attack (12..20) and skill (21..37) are one-time actions of the report's activity byte only (0x6822a2..0x682326), never of a fragment.
- The controller reports ahead: 0x6818c3 restarts the path at the drawn point, runs the whole knockback (or stands out the attack) and steps the engine until the path is >= 1000 ms (0x9f8c19, 0x6a1502), then sends. A viewer plays an activity -1 report after the one before it and any other at once. `BotMobDrive` does the same and then walks the path it sent, so server and viewers have the mob at one place (`BotMobsTest.aViewerSeesTheMobWhereTheServerHasItAndNeverSlidingFrozen`).
- STUN +0x234, FREEZE +0x240, SHADOW_WEB +0x2b0: no walk (0xa03ef4, 0xa05a9e), attack (0x6806be) or skill (0x684b98); SEAL +0x25c: no attack or skill (0x6806e2, 0x684b8c); DOOM +0x2a4: no skill (0x684b7f). A mob held in the middle of a path stops at once (a hit report). The SPEED status adds to the speed sum.
- Report cadence: client-truth.log, 32803 MOVE_LIFE: lengths 61, 75, 89, 103... step 14 = one type-0 fragment (cmd, x, y, vx, vy, fh, stance, duration); median report 1110 ms; `CMovePath` flushes at >= 1000 ms (0x6a1502). A fragment per 3 x 30 ms steps while moving (~90 ms), one for a still stretch. Fragment y = server y + 2 (`MoveLifeHandler`).
- Knockback chunks: impulse function 0xa0340c in 30 ms chunks, `v' = max(0, v - (param/F) dt)`, `x += (v + v') dt / 2` (constants 0xb41e20 = 0.001, 0xb925f8 = 0.0005), F = 100.0 from the mob physics object `[CMob+0x50c]` (0x67a1dd, ctor 0x507295). Default vx 130, param 40000: 400 px/s^2, 21 px if the hit animation is long enough; kind 2: 300 / 20000: 225 px. Edge: follow linked footholds, else clamp x and v x 1/3 (0xb92600). Flying mobs: same horizontal decel (airborne branch 0xa03b9c). Knockback lasts at most the hit animation; hit-state timer now + max(1000, hit anim) (0x681a50); nothing under 90 ms of animation (0x681bcb).
- Gates used: mobile (Mob.wz move/fly), hitAction 6..8 as sent, `damage >= pushed`, hit-state timer 0, not mid-attack. The hit that gives the bot the lead moves nothing (his client was not the controller yet). Bosses are taken over like any mob (the old `isBoss()` early return in `Monster.aggroSwitchController` is gone); their knockback follows `pushed`.
- Walk speed: `CMob::SetSpeed` 0x67a1dd writes physics slot `+0x24` = clamp(10..140, `[mob+0x228]` + `[mob+0x224]`) x 0.01 (0x67a2a2..0x67a2bf; constant 0xb42530 = 0.01), 0.0 when the template move type (+0x40) is 0; `[mob+0x224]` is replaced by `chaseSpeed` (template +0xac) only when the template `chase` flag (+0x204) is set and the mob has a target (no Mob.wz mob has `chase`, so unused). The WZ-to-field writer of `+0x228` was not located; the data fits `100 + speed` (speed range -80..400, so the clamp matters: 8120105 speed 400 -> 140) and flyers carry `flySpeed` instead of `speed` (74 of 80 flyers have flySpeed, 5 have speed), so the base is `flySpeed` for them. `BotMobs.walkPxS` = clamp(100 + speed or flySpeed, 10, 140) x 0.001 force per 8 ms tick x 3 / (0.5 + 0.1) (HeavenClient Physics.cpp, the model BotSim used before).
- Attack choice (`0x680655(mode, &action, ...)`, mode 3 for a controlled mob, called from CMob::Update 0x67dbd0 when `[mob+0x130] == 4`, grounded, not stunned/frozen, and no server-ordered skill is pending): walks every Mob.wz attackN and keeps those with `info/inactive` unset (none in v84 WZ), `conMP <= mob MP` (0x680915), the target inside the attack's range rect (type 0..2) or, for type 3 and 4, `now - [mob+0x170] >= 2500` ms (0x680c75..0x680c80) and a target in the area (bullet attacks), then picks one candidate uniformly, `rand % count` (0x681040); action = 12 + index (0x68105x `+0xc`). There is no other cooldown in this function: `[mob+0x174]` is cleared on every start (0x67dbe8) and only blocks attacks without `doFirst` when set by code outside the 0x640000..0x6a0000 range. So an attack goes off whenever one candidate exists and the previous action (attack/hit animation) is over; `BotMobs.attack` does exactly that (`Monster.canUseAttack` only pays the mp; its own cooldown check is commented out upstream).
- Mob skills: Mob.wz `info/skill/N` {skill, level, action, effectAfter}. The server answers a report (MOVE_LIFE with no skill, pNibbles 0) with the next skill id/level (`MoveLifeHandler`: random skill of the mob, kept if `canUseSkill`, skill `hp` >= mob HP % and mp covers it, so the Mob.wz `hp` is the HP% under which the skill may fire). The client stores it in `[mob+0x144/0x148]`; 0x684b6f runs it (not stunned/sealed, template skill list `[tpl+0x27c]`, entries 0x1c bytes {+0xc skill, +0x10 level, +0x14 action, +0x18 effectAfter}): action = WZ `action` + 0x15 (0x684c14; WZ action N plays node `skillN`, checked on all 424 mobs with skills), `[mob+0xa4]` = now + effectAfter (delayed effect), command cleared. The driver does the same: `BotMobs.plan` after each report, `BotMobs.cast` on the next free step (before the attack chooser, like 0x67db9b), report with raw activity (action + 0x15) << 1 | facing, skill id and level, effect applied exactly as `MoveLifeHandler` (`canUseSkill(.., true)`, delayed by the Mob.wz skill animation time, banish list). BotGate takes the effect on the bot.
- Flyers: Mob.wz `fly` node = moving stance (80 templates; `move` absent), speed from `flySpeed`. The planner (0xa04dcc) flies to a random point up to 120 px beside and 40 px above or below the target, and picks a new one within 11 px of it or when the target is more than 150 px from it.
- Walk (ground), 0xa042c6 / 0xa0456b: with a target the direction is picked anew every 800 + rnd 400 ms toward it, but a mob walking within 100 px of it keeps its direction, so it walks through him and turns behind him. Without one: left, right or stand for 1 - 3 s.
- Not found: when a controller client stops, turns or idles (the stand/move chooser around 0x67dbf6..0x67e696 was only partly read: it runs in states `[mob+0x130]` 3/4 and calls `0x6818c3(-1, ...)` for idle), the `firstAttack` aggro trigger beyond "mob attacks the local user in range" (0x684691..0x6849e9, 0x6871ad), the path-elapsed term at 0x6820b6 (taken as 0), the 8-byte relative fragment in hit reports. client-truth.log holds no real mob attack or skill MOVE_LIFE (only 267 move/idle reports in 32803), so the attack/skill report bytes are from the client code and MoveLifeHandler, not from a recorded packet.

### I. Being hit: knockback (DIS + client-truth.log, v84 image; all VAs base 0x400000)

- `CUserLocal::SetDamaged` 0x99634d -> `CVecCtrl::SetImpact` 0x7cbe09 (only when vx or vy is non-zero) -> `ApplyImpact` 0x9f9527 adds the impulse to the current velocity, leaves the foothold or ladder, sends a type 2 fragment (0x53b018 with 2). Only when damage > 0.
- Impulse: vx = +-270, vy = -270 px/s (200 with Power Guard, 0x996b49). Recorded: walking +76 -> (2, -194, -270); falling vy 670 -> (2, -163, 400); standing -> (2, -270, -270). Fragment `02 vx vy stance dur`, stance 6/7 (fall, facing kept), preceded by a type 0 fragment of the state he was in.
- Side byte of TAKE_DAMAGE: `nDir < 0 ? 1 : 0`, 1 = knocked left. Mob attack (callers 0x67d005..0x67d3e6): nDir = -1 when mob flag [mob+0x18] is set (faces left), else +1. Mob touch (0x98311f): nDir = relative displacement of mob and player this frame; the bot uses the mob's side (mob on his right -> left).
- Power Stance (0x996d2f): `rand % 100 < STANCE%` (cap 100) -> impulse 0, damage still taken (the flag [[0x4386b9]+0x158] bit 1 bypasses it).
- Ladder / rope: `ApplyImpact` would detach him, and the touch caller sets nDir = 0x7fffffff (impulse 0) when he is on a ladder and moved up this frame (0x9830ba..0x9830eb). Not decoded: his not moving or moving down. The bot takes no knockback at all on a rope, the owner's rule (no recorded rope hit exists).
- Invincibility after a hit with damage: 1500 ms (push 0x5dc at 0x9973a4).

### What differs from v95 (summary)
- Mob damage: v95 `rand[0.85,1]*PAD`, sqrt defense with level gap; v84 `rand[0.8,0.85]*PAD*PAD/100` minus table-driven linear defense, level gap only below the StandardPDD value.
- Mob hit: v95 sqrt(EVA)/sqrt(ACC), 5 per level; v84 `100*A/(4.5*ACC)` clamped 2..80, A reduced by gap/2.
- Player hit: v95 `ACC/((1.84+0.07*gap)*EVA)`-style; v84 `p = 100*ACC/(255+10*gap)`, `x ~ U(0.7p,1.3p)`, miss iff `x < EVA`.
- Regen: v95 has no Improved HP/MP skills in the client; v84 does (above).

### Not found
- Crit and buff multipliers of PDamage (D2); the percent cut at 0x787d84 and the SetDamaged post-clamp details; whether `cannotEvade` is checked by the caller. The v83 exe itself was not decrypted: all numbers are v84 (the v83 and v84 builds share these functions in v92 as well, so v83 is very likely identical, unverified).

### J. Physics engine (CVecCtrl)  -  EMU/DIS, v84 image; all VAs base 0x400000

Java: `server.bot.VecSpace` (space), `VecCtrl` (base engine), `VecCtrlUser` (player), `VecCtrlMob` (mob). Pure JDK, no Cosmic imports.
Labels: EMU = real client function run in Unicorn, Java matches; DIS = disassembly only; OWN = checked against `client-truth.log`.
- x87 precision: the client runs 53-bit (MSVC CRT control word 0x27f; CRT sqrt 0xaae454 forces it). With it Java doubles match the real code bit for bit. At Unicorn's default word some rows differed (CanGoThrough hit points; ~0.3% of air-landing rows off by 1 ms in the collision time, extended-precision product before `_ftol`). Mob knockback is identical at 0x27f and 0x37f.
- Ints are C 32-bit (wrap, `idiv` truncates toward 0); `_ftol` 0xaae198 truncates.
- Constants: `Map.wz/Physics.img` (xml writes `0,01` with a comma), read by ctor 0xa8f0e0 into `[[0xc452f0]+8]`, doubles at 8*index:

| off | name | value | off | name | value |
|---|---|---|---|---|---|
| 0 | walkForce | 140000 | 0x48 | swimSpeed | 140 |
| 0x8 | walkSpeed | 125 | 0x50 | flyForce | 120000 |
| 0x10 | walkDrag | 80000 | 0x58 | flySpeed | 200 |
| 0x18 | slipForce | 60000 | 0x60 | gravityAcc | 2000 |
| 0x20 | slipSpeed | 120 | 0x68 | fallSpeed | 670 |
| 0x28 | floatDrag1 | 100000 | 0x70 | jumpSpeed | 555 |
| 0x30 | floatDrag2 | 10000 | 0x78 | maxFriction | 2 |
| 0x38 | floatCoefficient | 0.01 | 0x80 | minFriction | 0.05 |
| 0x40 | swimForce | 120000 | 0x88 / 0x90 | swimSpeedDec / flyJumpDec | 0.9 / 35 |

- Tick: user step 30 ms (`BeginUpdateActive` base 0x9f8c50 returns 30, wrapped by user 0xa13b2b); mob step 90 ms (0xa03298). User tick gate 0x7cf09a; user update 0x7c8b89 calls `UpdateActive` 0x9f8c19 (Begin, Inspect, Work, End).
- Secure values (anti-tamper): double = 0x18 bytes (data + checksum at +0x10), get 0x545741, put 0x5457bf; int get 0x417012, put 0x417060; ptr get 0x4b7815. Java uses plain fields.

#### J1. CWvsPhysicalSpace2D (`VecSpace`), `[0xc452f0]` = ms_pInstance
EMU: 0 mismatches, ~21000 rows over 8 real Map.wz maps (random points/segments; footholds built in emulated memory with the real insert code).

| VA | name | semantics |
|---|---|---|
| 0xa8fb28 | Load (DIS) | per `foothold/<page>/<zMass>/<sn>`: x1,y1,x2,y2,prev,next, optional drag/force/forbidFallDown/cantThrough; CAttrFoothold walk 1.0, drag 1.0, force 0.0 (WZ drag/force stored x0.01 when non zero); ladders `ladderRope/<n>` (l, uf, x, y1, y2, page) at index n |
| 0xa9114c | ValidateVectorInfo (EMU) | len = sqrt(dx^2+dy^2), uvx = dx/len, uvy = dy/len (NaN for a point) |
| 0xa9120b | GetFootholdAbove(x,y,&cy,yMax) | rect (x-1,yMax,x+1,y+1); cy = y1+(y2-y1)*(x-x1)/(x2-x1) (int mul, idiv); cy <= y and > running max (init yMax); first candidate wins ties |
| 0xa912f3 | GetFootholdUnderneath(x,y,&cy,yMax,rangeX) | rect (x-rangeX,y-1,x+rangeX,yMax); cy >= y and < running min (init yMax) |
| 0xa913e5 | GetFootholdClosest(x,y) | load order, x1+8 <= x2, squared distance to the midpoint, strict < |
| 0xa91467 | GetFootholdRange(x,y1,y2,list) | rect (x-1,y1-1,x+1,y2+1); cy in [y1,y2] appended in candidate order |
| 0xa91871 | GetLadderOrRope(x1,y1,x2,y2) | x in [min-10,max+10], y in [min,max]; first ladder (index from 1) with xlo <= l.x <= xhi, ymin <= l.y2, l.y1 <= ymax |
| 0xa9153e | CanGoThrough(xm1,ym1,&xm2,&ym2,nZMass) | swept segment vs footholds; 1 free, 0 blocked with hit point (int)(d*t+m1), t = bestNum/bestDen |
| 0x9fb2ae | is_blocked_area(a,b,x,y) | d1 = ax*(b.y2-a.y1)-ay*(b.x2-a.x1), e/f cross products; d1>0 ? (e>0 && f>0) : (e>0 || f>0) |

- Candidate search = TFHTree R*-tree, max 4 entries per node: Insert 0xa91dbb, ChooseSubtree 0xa92159 (level 1: least overlap enlargement, tie takes the LARGER area enlargement, original quirk), AdjustTree 0xa920e2, OverflowTreatment 0xa922fc, ReInsert 0xa928e5, Split 0xa9251b. Order matters only for ties and is reproduced exactly. Insert order = Map.wz document order (assumption for the real Load, flagged).
- CanGoThrough: skip uvx <= 0 floors in other zMass; cross tests s1/s2/t1/t2; t1 == 0 -> prev via is_blocked_area, t2 == 0 -> next; den = |fdy*dx-fdx*dy|, num = |y2*x1-x2*y1-fdy*xm1+fdx*ym1|, new best when den*bestNum - (int)(num*bestDen) > 0 (64-bit); blocked only when both best A and B found.
- MBR (DIS): left = min(xmin+30), top = min(ymin-360), right = max(xmax-30), bottom = max(ymax+10); with VRLimit: left >= VRLeft+20, right <= VRRight-20, top >= VRTop+65, bottom <= VRBottom. CAttrField (0xa918fa/0xa919f1): walk = drag = info/fs (1.0 absent); swim map info/swim != 0, user-fly info/fly != 0.
- No v84 counterpart: FootHoldStateChange/Move, CanWalkThrough, FindLeft/RightEndX, GetForwardLink; get_cross_product is inlined (`VecSpace.getCrossProduct` uses the v95 formula).

#### J2. CVecCtrl base engine (`VecCtrl`), vtable 0xb921e4
EMU: Work loop and functions below, 0 mismatches over 4900 random Work rows + 120 pure rows.

| slot | VA | name |
|---|---|---|
| 1 | 0x9f8599 | SetActive |
| 2 | 0x9f8378 | IsUserFlying (returns 0) |
| 3 | 0x9fb364 | CollisionDetectWalk |
| 4 | 0x9fa85b | CollisionDetectFloat |
| 5 | 0x9fbcbc | OnAttachedObjectChanged |
| 6 | 0x9f837b | MakeContinuousMovePath (empty) |
| 9 / 10 / 11 | 0x9f8c50 / 0x9f8cc1 / 0x9f8445 | BeginUpdateActive (30) / WorkUpdateActive / EndUpdateActive (empty) |
| - | 0x9f96ef, 0x9f9f39 | CalcWalk, CalcFloat |
| - | 0x9f902e, 0x9f94ff, 0x9f94d7, 0x9f9527, 0x9f8f42, 0x9fb856 | JustJump, Jump, Wings, Impact, FallDown, DetachFromFoothold |
| - | 0x9fbb3d, 0x9fb954 | BoundPosMapRange rel / abs |

- WorkUpdateActive 0x9f8cc1: wingsPrev = wingsNow; then queued Jump, Impact, FallDown, Wings (each clears its flag). Ground (pfh set): copy rp, CalcWalk(t), CollisionDetectWalk; if it returns true and t > 0: ts = t*0.001, still on pfh -> rp.pos += rp.v*ts and collide again, else (fell off) ap += v*ts and CollisionDetectFloat(0). Air: copy ap, CalcFloat(t), CollisionDetectFloat(1); on land rp.pos += v*ts and CollisionDetectWalk, else CollisionDetectFloat(0). MakeContinuousMovePath(remaining t) at the end.
- CalcWalk 0x9f96ef (EMU), ground velocity. s1 = |uvy|, dir = uvy < 0 ? +1 : -1 (uphill). Default attr (attrDrag == 1 and attrForce == 0) uses shoe.walkAcc / walkDrag, else 1.
  - F1 = attrWalk * walkForce * accSrc * field.walk; F = inputX*F1 (x swimSpeedDec swimming). attrForce != 0: input -> F *= (inputX*force > 0 ? 2*|(int)force| : 0.2/|(int)force|), no input -> F = force*F1. attrForce == 0: F = inputX*F > 0 ? F : 0. Then F *= dir > 0 ? 1-s1^2 : s1^2+1.
  - V = max walk speed = attrWalk * walkSpeed * shoe.walkSpeed [* (uvy^2*dir+1)] (x swimSpeedDec swimming).
  - D = clamp(attrDrag * dragSrc * field.drag, minFriction, maxFriction) (x0.5 if < 1); Fd = D*walkDrag; Fd2 = D == 0 ? walkDrag*0.2 : Fd.
  - Flat: damp to V with Fd2, then friction(Fd) if no input and no force, else AccSpeed(F). Slope: damp, then walkSlant >= s1: friction/AccSpeed (D == 0: F -= s1*slipForce*dir); else slide with slipForce/slipSpeed (halved when pushing downhill). pos += (vOld+vNew)*t*0.5.
- CalcFloat 0x9f9f39 free fall (EMU): IsFreeFalling 0x9abd75 = pfh == 0, not swimming (0x720dcf: nMapType == 1 or inside swim area), not user-flying, shoe.flyAcc <= 0. T = field.g*fallSpeed; terminal damping (wingsNow == 0, vy > 0, T >= 0): vy > T -> vy -= fd2/mass*t (floored at T). Wings: vy > 0 -> vy = wingsParam*jumpSpeed*0.001, no gravity. Else vy = AccSpeed(vy, g*gravityAcc*mass, mass, T). vx: no input -> friction(fd2, x floatCoefficient while vy < T); input -> AccSpeed(inputX*fd2*2, vxMax = walkSpeed/walkForce*fd2). pos += (vOld+vNew)*t*0.5.
- JustJump 0x9f902e (EMU). Foothold: detach, vy = -(walkJump*jumpSpeed/g) (x0.7 on fly/swim map); with input lim = maxWalkSpeed(fh, dir), if inputX*vx < 0.8*lim then vx += inputX*0.8*lim, clamp to lim. Ladder: needs inputX != 0, detach, vy = -(walkJump*jumpSpeed/g*0.5), vx = walkSpeed*walkSpeed_c*inputX*1.3. Jump clears jumpNext, sets tryJumpedInFly. Owner type 0 enters a debug-log path (never in real play).
- Impact 0x9f9527 (EMU): detach / leave ladder; ivx < 0: vx > ivx -> max(vx+ivx, ivx), mirrored for > 0, same for vy, ftol-truncated. FallDown 0x9f8f42 (EMU): detach, vy = jumpSpeed*-0.35355339/g, vx = 0, pfhFallStart = target.
- DetachFromFoothold 0x9fb856: clamp rp.pos to [0,len], ap from rp, x clamped to [x1,x2], y = floor(y-1), OnAttached(null,null,0). OnAttachedObjectChanged 0x9fbcbc: MakeContinuousMovePath(t); new fh -> pfhLast, fallStart = 0, page/zmass from fh; ladder -> page from ladder, zmass 0; wingsNow = 0; moveAction = owner.OnResolveMoveAction.
- BoundPosMapRange (EMU): rel 0x9fbb3d clamps rp.pos to MBR left/right (v = 0, t = ftol(((pos-cPos)/d)*tElapse)); abs 0x9fb954 clamps x to [left,right] and y >= top (v = 0), no bottom clamp (MBR bottom never used).
- CollisionDetectWalk 0x9fb364 (EMU): leaving [0,len] follows prev/next link: link.uvx > 0 -> attach on it (pos = link.len or 0, v = vI); wall/ceiling link: falls off if (left exit and link.uvy < 0) or (right exit and link.uvy > 0), else v = 0 and stays; no link -> falls (Attach(null)). collideT = ftol(tMax*frac), vI = (v-cV)*frac+cV.
- CollisionDetectFloat 0x9fa85b (EMU): Round(v) = v >= 0 ? ftol(v+0.5) : ftol(v-0.499999999); candidates from tree search 0x511578 between round(apl) and round(ap); integer cross tests S0/S1/T1/T2 (32-bit wrap), is_blocked_area on prev/next, score d1 = |ey*dx-ex*dy| vs d2 = |S0|, hit point by 64-bit `_alldiv`. Landing: uvx > 0 -> rp.v = (inputX*v < 0 ? 0 : v*0.5), Attach(fh, tc). Wall: slide with v projected on the wall. Walls/ceilings only for the base zMass or own zMass (owner type 7: same page as pfhLast). Hit on pfhFallStart skipped (down-jump).
- Code constants: 0.5 @0xb41d58, 0.001 @0xb41e20, 0.499999999 @0xb44960, -0.35355339 @0xb922d8, 0.8 @0xb41d50, 1.3 @0xb502c0, 0.2 @0xb42680.

#### J3. CVecCtrlUser (`VecCtrlUser`), vtable 0xb929e0, size 0x258
EMU: 675 golden rows (user_cases.csv), 0 mismatches. Adds +0x248 fly-skill flag, +0x24c free-fall tick counter.

| VA | name | notes |
|---|---|---|
| 0xa13b2b | BeginUpdateActive (EMU) | freeFallTicks = apl.vy < fallSpeed ? 0 : +1; returns base 30 |
| 0xa13b6e | WorkUpdateActive (EMU, 300 rows) | key sampling, ladder grab, base work |
| 0xa1429a | ladder/rope tick (EMU, 150 rows) | climb step, edge handling |
| 0xa137f8 | OnAttachedObjectChanged (EMU, 150 rows) | fall damage, then base 0x9fbcbc |
| 0xa13262 | IsUserFlying (DIS) | fly map (0x96a037) and (field+0x3c ? flySkill : true) |
| 0xa14459 | IsAbleToClimb | one-time action <= -1 and not user-flying |
| 0x984fe3 | SetShoeAttr (DIS) | stats to shoe |
| 0x7cbe09 | SetImpactNext (DIS) | impact accumulation |

- Input (0x5aa4ad IsKeyPressed; VK 0x25 L, 0x27 R, 0x26 U, 0x28 D): inX = R - L, inY = D - U (up = -1, down = +1). Reverse-keys status (charData +0x7d4) negates both; `[0xc40c68]+0x3100` zeroes both. IsImmovable (0x99e6d0): input (0,0). Running attack / one-time action (0x4535d9 > -1): inX = 0, inY = 1 only for prone-hold-down, else 0 (reverse/block not applied).
- Ladder grab (after base work; needs inputY and IsAbleToClimb; riding 0x8f8d86 without 0x8f8d5d: no grab): air, ap.vy > 0, inputY < 0: GetLadderOrRope(round apl, ap) -> v = 0, ap.x = ladder.x, attach. Foothold, up: query (x,y-20,x,y), ap.y = min(ladder.y2, (int)ap.y) (truncate). Foothold, down: query (x,y,x,y+10), needs y <= ladder.y1 <= y+10, ap.y = ladder.y1.
- Ladder tick 0xa1429a: queued Jump/Impact/FallDown/Wings run first, then `ap.y += inputY * C`. Past top: with `uf` (Map.wz, leads up onto a floor) ap.y = y1-5 and detach, without it ap.y = y1 and stays (first read as `l`, ladder or rope; the owner's MOVE_PLAYER log settles it: off uf = 1 tops he steps up in place on 1,271 ropes and 1,503 ladders, off uf = 0 tops of both kinds only a hop). Past bottom: ap.y = y2+1, detach. Ends with MakeContinuousMovePath(30). C = 3.0 px per tick at every speed (see Not ported).
- Fall damage (0xa137f8, EMU): needs new pfh != 0, 0x9abd75 true, counter > S, field flag `[0x4386b9()+0x158]` bit 20 clear, owner a CUserLocal. S = (int)(600000.0 / fallSpeed * 0.0333333) = 29 (consts 0xb92a28, 0xb922e8). dmg = max(1, 36 - 336/(n-18)) integer div, x200 on fly maps (n=30 -> 8, n=60 -> 28). SetDamaged(dmg, vx, -270, ..., 1, 1), vx = -270 if moveAction & 1 else +270. Same rule as section 1.
- Jump keys (DIS): function key 0x35 in 0x987066; down held -> TryDoingDownJump 0x984083, else TryDoingJump 0x983f0e(0); held key re-arms after 200 ms. TryDoingJump blocked by immovable, 0x984064 flag, one-time action, attract move, field-limit bit 0 (unless 0x4fc11d); 300 ms rate limit in water/flying; sets JumpNext. Jump itself = base 0x9f94ff (vy = -555*walkJump).
- Down-jump rule (DIS): blocked by field-limit bit 17 (unless 0x4fc11d), immovable, 0x984064, attract, one-time action, pending flag, foothold type 0xc/0xd, no pfh, pfh forbidFallDown (0x97b338). Q1 = getFootholdAbove(x, y+300, out, INT_MIN); if Q1 null or == pfh: Q2 = getFootholdUnderneath(x, y+300, out, y+600, 1). Allowed iff found and not (y-5 < out < y+5), i.e. a foothold within 600 px below, not at the same level. 0x986406 then queues FallDownNext {1, pfh}.
- Impact accumulation 0x7cbe09: per component 0 ignored, same sign keeps the larger magnitude, opposite sign sums. Invincibility after a hit 1500 ms (0x5dc).
- Stats to shoe (SetShoeAttr 0x984fe3, DIS): speed = GetSpeed 0x8f8c78 (base + buff, buff capped by `[+0xcf4]`; secure +0x504 overrides; percent +0xcc4: speed += ftol(speed*pct*-0.01), half away from zero); jump = GetJump 0x8f8ce4 alike. Not mounted: speed = min(speed, cap), cap = secure +0x2eec or 140, no lower clamp; jump clamp 80..123. Shoe walkSpeed (+0x24) = swimSpeedH (+0x60) = swimSpeedV (+0x6c) = flySpeed (+0x84) = speed*0.01 (0xb42530); walkJump (+0x48) = jump*0.01. Ctor 0x507295 defaults: mass 100, acc/speed/drag 1, slant 0.9, jump 1, fly 0.
- OWN checks vs `client-truth.log`: climb 129-130 px/s (= 3.9 px/tick: 3.0 x his config.ini LadderSpeed 1.3); top walk speeds 137 / 160 / 162 px/s over base 125 = 1.10 / 1.28 / 1.30; 40 of 41 jump starts have vy = -555 (vx at takeoff = walk speed); max downward vy = 670 = fallSpeed. MOVE_PLAYER carries no damage, so fall damage values are not owner-checked.

#### J4. CVecCtrlMob (`VecCtrlMob`), vtable 0xb925b0, ctor 0xa030fe, size 0x4f8
The table at 0xb928e0 is CVecCtrlSummoned (Cygnus summons), not the mob. Walking mobs run the base engine with the mob CAttrShoe at `[CMob+0x50c]` (ctor 0x507295, TSecType<double> stride 0xc: mass +0xc = 100, walkAcc +0x18, walkSpeed +0x24, walkDrag +0x30, walkSlant +0x3c = 0.9, walkJump +0x48 = 1, swimAcc +0x54, swimSpeedH +0x60, swimSpeedV +0x6c, flyAcc +0x78, flySpeed +0x84). Owner interface at CMob+4: +4 SetInput, +0xc GetAttrShoe, +0x10 GetPos.

| VA | name | label |
|---|---|---|
| 0xa03298 | BeginUpdateActive, returns 90 ms | DIS |
| 0xa04039 / 0xa03ec1 | WorkUpdateActive / Inspect | DIS, AI region not ported |
| 0xa0340c | knockback(duration, vx, vy, param, kind) | EMU, 60 rows, 0 mismatches |
| 0x67a1dd (clamp 0x67a2a2) | CMob::SetSpeed | DIS, not emulated |
| 0x9ff005, 0xa04a6d | SetInput, jump request | DIS |
| 0xa052f4 | CollisionDetectWalk override | DIS, ported, not emulated |
| 0xa05796 | CollisionDetectFloat override | DIS, ported, not emulated |

- Knockback 0xa0340c, grounded (pfh != null): rp.v = vx; abs pos/vel from the foothold (ax = cos*pos + x1, ay = sin*pos + y1, avx = v*cos, avy = v*sin); owner action callback 0x53b018 with action 2 (hit). Loop in 30 ms chunks (last = remainder): dec = param/mass*dt*0.001; v1 = v0 - dec toward 0, never crossing 0; pos += (v0+v1)*dt*0.0005. pos < 0: prev foothold exists and cos > 0 -> pos += prev.len (>= 0), attach via 0x9fbcbc with dt, no path point this chunk; else v *= 1/3 (@0xb92600), pos = 0. pos > len symmetric with next. Then abs recomputed, MakeContinuousMovePath(dt). Airborne: abs vx, vy set, path points only. Kinds 0/1/2 and unknown kinds take the same branch.
- SetSpeed 0x67a1dd, clamp at 0x67a2a2: walkSpeed = clamp(10..140, 100 + Mob.wz speed) * 0.01 (0xb42530), 0 for a mob that cannot move; walkAcc = walkDrag = that factor, mass 100, walkJump 1. Flyers use flySpeed. The CMob writer of the speed sum (+0x224/+0x228) was not located; "100 + speed" is from section G.
- SetInput 0x9ff005: AI decision becomes inputX (-1/0/1) and inputY; a jump request sets jumpNext (+0x168), wantToJumpUp, yBeforeJump = round-half-away(apY). `step(dirX, jump)` runs base work for 90 ms.
- CollisionDetectWalk override 0xa052f4, d = rp.pos - oldPos (0 -> base). Ability 1 (stay 20 px off foothold ends): next/prev in direction of d missing or a wall (cos <= 0) and pos within 20.0 (@0xb502b8) of the end -> pos = end -/+ 20 clamped, v = 0, input reversed (if moving), chase duration clamped to rand%3000+3000 when chasing; then base. Ability 2 (stay in the platform x window): window = union of the zmass window of the foothold and of the home zmass, shrunk 20 px per side when wider than 40; leaving it snaps pos to the edge, same stop/reverse; a chaser below (target y > ay) steps through on `rand & 1` (CRand32 0x41709b); else the step is reverted (pos/v old, jumpNext with wantToJumpUp 0), returns 0. `VecCtrlMob.Rand` = the three-word generator 0x41709b.
- CollisionDetectFloat override 0xa05796: ability 2 clamps apX to the platform window and reverses input; ability 3 (flyer) clamps to map bounds (left/top, right-1/bottom-1) and writes turn-around targets +/-30.0 (@0xb45b08) into planner fields +0x4e4/+0x4e8. Otherwise base.
- Other constants: hit vertical speeds -450.0 @0xb499d8, -650.0 @0xb499e0; 0.0005 @0xb925f8.
- Wired in `BotMobs`: ground mobs own a `VecCtrlMob` (ability 1); the decision loop keeps its 30 ms cadence, the engine walks one 90 ms `step` per three ticks, knockback is `knockbackStart` + `knockbackChunk(30)`. Flyers keep a straight-line chase (no engine).

#### Not ported (old code kept)
- CalcFloat swim, flyAcc > 0 and user-fly branches (user-fly 0x9fa1eb..0x9fa4c0, swim/flyAcc 0x9fa4c0..0x9fa7a8; `calcFloatFlySwim` keeps velocity); fly maps; user CollisionDetectFloat 0xa14485 (fly maps only).
- Move-path recording: MakeContinuousMovePath, SetMovePathAttribute, MakeNewMovePathElem, CMovePath are empty hooks.
- EndUpdateActive 0xa1334e: virtualized (jmp 0xdd1e03 into a VM stub). The Java truncates ap/vx/vy on flush like v95: UNVERIFIED.
- Mob rush kinds 3..9, fly knockback, AI (0xa04039 region), anti-cheat 0xa05a4a, ladder RiseByToss, escort, SaveFloatState/SetActive extras, CMob speed-field writer; mob CollisionDetectWalk/Float overrides ported from disassembly, not emulated.
- FootHoldMove/StateChange: do not exist in v84.
- Climb constant at 0x7a923120: outside the unpacked image; the client's own fmul at 0xa1436c reads 3.0 at 0xb44968 with no speed stat (`tools/hd/loader/dllmain.cpp`), so the speed stat changes nothing. Times the owner's LadderSpeed 1.3 = 130 px/s, OWN 129-130 px/s.
- CUser::OnResolveMoveAction (stance/facing); attract-move input 0x99b044; mounted (taming mob) and morph shoe values.
- Down-jump and impact accumulation are DIS only (the log has no foothold geometry per packet to owner-check them).
- pfhLandingNext writer not found (always cleared by Attach).

#### Bot integration
- `BotPhysics` keeps its API and wraps `VecCtrlUser` over a `VecSpace` per map (`BotPhysics.forMap`, built from Map.wz foothold + ladderRope + info). One `step(dtMs, keys)` runs whole 30 ms client ticks (`TICK_MS = VecCtrlUser.STEP_MS`), the rest carries over. Key edges feed `onJumpKey` (jump / down-jump rule), `flushDownJump` runs before each `updateActive`. Stats: `setStats` -> `VecCtrlUser.applyStats` (speed cap 140, jump 80..123). Physics.img constants load once (`CONSTANTS`); `WALK_PX_S` 125, `JUMP_PX_S` 555, `GRAVITY_PX_S2` 2000, `FALL_PX_S` 670, `BRAKE_PX_S2` = walkDrag / shoe mass = 800 are what `BotNav` / `BotBody` plan with.
- Hit rules: `knockback(vx, vy)` = `setImpactNext` + `impact()` (additive, clamped as in J2; none on a rope or ladder); invincibility 1500 ms and the type-2 fragment stay in `BotHazard` / `BotBody`; Power Guard 200 unchanged. Fall damage: `VecCtrlUser.freeFallTicks` at landing -> `takeFallMs()` = ticks x 30 ms -> `BotHazard.fall` (`FREE_FALL_TICKS` 29, the same S as 0xa137f8).
- Map limits come from the `VecSpace` MBR (x: foothold ends -/+ 30, bottom: lowest foothold + 10, VRLimit applied); `Field.reaches(x)` and `fellOut()` use it. `BotNav` plans with the engine constants; the full route sweep is 870/870 (the sampled pair count moved from 858 because the sweep draws its start spots from the graph). `BotNav` keeps an edge only if a short run of the real `BotBody` on the real engine crosses it (`carries`: 9 start offsets x 16 / 50 ms ticks, 800 ms settle on the landing), and skips down-jump columns the engine refuses or that sit beside a rope.
- Ropes and ladders: one with `uf` = 1 sets him on the floor at its top by itself; one with `uf` = 0 keeps him attached there, so `BotBody.keys` hops off with JUMP + a side key when `heldAtTop()`. Air grab needs UP held while falling (`apVy > 0`), so the jump to a rope starts within a few px of it. Walk-to-spot (`approach`) lets go of the key early: friction stops 125 px/s in ~10 px.
- Mid-rope links (`BotNav.addRope`): every floor the rope crosses (10 px above y1 to 80 px under y2) is an entry (grab by jump + UP, DOWN at the top), and a sideways hop off the rope (JustJump on a ladder, 0x9f902e: vy = half the jump's, vx = 1.3 x walk speed, so about 45 px out when it lands level) is an exit onto any floor at that distance whose height is within the rope; `Edge.hop` = -1 / 1.
- Swim: minimal own model kept (`calcFloatFlySwim` override: velocity eases toward the key target, sinks 40 px/s; no swim-skill jump gate beyond the 300 ms rule). Fly maps: `forMap` returns null, the bot replays the owner's moves.
- `BotMobs`: see J4. Flyers and mobs on maps without a Field keep the old straight-line code.
- Numbers (OWN = `client-truth.log`, owner's packets) vs the bot, before (HeavenClient model, 8 ms tick) / after (engine):

| quantity | real | before | after |
|---|---|---|---|
| walk speed at 100 / 130 / 140 % | 137 / 160 / 162 px/s seen at 110 / 128 / 130 % (= 125 x speed) | 125 x speed, reached with the force model's ramp | 125 / 162.5 / 175 px/s, engine ramp |
| jump start vy | -555 (40 of 41) | -555, apex 77 px | -555, apex 77 px (`BotBodyTest.fragmentBytesEqualTheOwnersRecordedOnes` pins a real jump byte for byte) |
| fall max vy | 670 | 670 | 670 |
| climb | 129-130 px/s at 130 % | 125 px/s at any speed | 3.0 px x LadderSpeed 1.3 per 30 ms: 130 px/s at any speed |
| tick | 30 ms | 8 ms | 30 ms |
| mob walk (Pig, speed sum 100) | not measured | ~62 px/s (force model) | 125 px/s (engine, `clamp(10..140, 100 + speed) x 0.01 x 125`); Snail 44 px/s |

### K. Aran combo (`BotAran`; DIS, v84 image, all VAs base 0x400000; the Skill.wz values are read by `BotAranTest`, nothing here is Unicorn-emulated)

**Counter send (A1).** ARAN_COMBO_COUNTER is v84 opcode 0xA9 with an empty body (sender 0x99f346, send 0x49b28c; gate `[CUserLocal+0x3384]==0`, direction mode). Its only caller is 0x67ed01 in `CMob::OnDamaged` (0x67ec73), run when a queued damage record lands (queued by 0x68121d from the attack sender loops 0x98c1d7 / 0x98c29b). Conditions 0x67ecb4..0x67ed01: the attacker is the local char; Combo Ability level > 0 (skill 21000000, 20000017 for job 2000); the local weapon type is 44 (polearm, 0x462cca); this line's damage `[ebp+0x18]` > 0. So **one packet per landed damage line (per mob x per line), polearm only, at that mob's hit delay**. The client never raises the combo itself: `[CUserLocal+0x337c]` is set only by the SHOW_COMBO handler 0x99f31e (the server's `getCombo()`), the last-hit time is `[+0x3380]`. Decay 0x983930..0x98395f: Combo Ability level > 0, combo > 0 and `last + 0xbb8 (3000 ms) < now` (strict) resets (0x99ff6f); the server's `AranComboHandler` uses the same 3000 ms. `BotAran.swung` queues one packet per landed line (a counted `due` list, drained by `BotAran.tick` at the top of `BotMobs.tick`: one job compare per bot per tick, one map get for an Aran).

**Combo skills (A2).** Table 0x788dc6: 21100004 and 21100005 need 30, 21110004 100, 21120006 and 21120007 200, others 0; after any of them DoActiveSkill (0x9a6142) resets the combo (0x99ff6f). 21100004 / 21110004 / 21120006 dispatch to 0x9a8694 (the ranged-type attack path: RANGED_ATTACK, no projectile, `BotAmmo.NO_PROJECTILE`), 21100005 / 21120007 are buffs (0x9a81e2), the melee ids go to 0x9a8457 (weapon type 44). The "Down + Right + attack" helper 0x76f504 offers the highest available (Tempest >= 200, Fenrir >= 100, Smash >= 30). The server (`RangedAttackHandler` 99-111) checks the same counts and zeroes the combo. The bot weighs the highest available combo skill against its melee pick by damage per second and takes it only when it wins (no `human` detour, or Smash would spend the combo at 30); Smash usually loses to Over Swing, Fenrir wins, so a natural run spends at 100. Drain / Barrier (buffs that reset the combo) are cast only at 30 / 200 (`BotBuff.burstReady`).

**Chain and hidden swings (A3).** Double Swing 21000002 -> 21120009 when Over Swing (21120002) has a level, else 21110007 when Full Swing (21110002) has one; Triple Swing 21100001 -> 21120010 / 21110008 likewise (0x9a6727..0x9a67d9, getter 0x786563..0x78667b; the hidden skills are real character skills the server grants with the passive, `AssignSPProcessor` 97-101, else `getAttackEffect` is null and the packet is dropped). The plain attack (skill 0) plays action `0x7a + rnd % 3` (0x98927a..0x9892f2). Aran action codes: 0x7a swingT2PoleArm .. 0x7c, 0x7d doubleSwing, 0x7e tripleSwing, 0x7f/0x80 fullSwing, 0x81/0x82 overSwing, 0x83 rollingSpin, 0x84 comboSmash, 0x85 comboFenrir, 0x86 comboTempest, 0x87 finalCharge, 0x88 combatStep, 0x89 finalBlow, 0x8a finalToss. The client attack function recognises the skill ids {0, 20000014, 20000015, 20000016, 21000002, 21100001, 21100002, 21110003, 21110006, 21110007, 21110008, 21120005, 21120009, 21120010} (0x98b151..0x98b1ee). The bot sends Final Charge / Cross (21110003) / Blow only when its previous swing was a Triple Swing variant; the flag is dropped when a pick finds no target. **Not found in the client:** the key-chain window ("right after Triple Swing", Right / Up / Down + attack): neither DoActiveSkill, the attack function, OnKeyDown 0x987066 nor 0x985f2f hold a timer for it, and the server does not gate it. No ms window is invented; direction keys are not simulated.

**Damage (A4, PDamage 0x7b2a06, DIS).**
- Combo Ability (getter 0x7a0add): when the ARAN_COMBO buff value (`ZS+0xa9c`, set by the server at multiples of 10) is non-zero, WATK += min(buff / 10, level) x 1 (skill 21000000, 20000017 for job 2000; `0x788dfe(level)` gives x = level, y = 1, z = 5; z is the WDEF / MDEF per tier, 0x7a0bfc / 0x7a0cd6). The server's own `localwatk += combo.getX()` is subtracted first (`BotAran.roll`).
- Combo Critical block 0x7b2d04..0x7b2e14 (skill 21110000, 20000018 for job 2000; level data +0x13c = x, +0x148 = y, +0xd0 = damage): entered only with the buff (>= 10 combo); n = min(buff / 10, x); crit rate += clamp(y n + 10, 0, 100); crit total damage = 200 + damage n percent; it sets flag `[ebp-0x48]` which lets the crit gate (0x7b4bd2..0x7b4c7d) pass. Skill.wz 21110000: x and damage 1,1,2,2,...,10, y 1,1,1,1,2,2,...,6. `BotFightPhys.Crit` carries it (`combo`, `comboRate`, `comboDmg`).
- Weapon multiplier: swing is action 5..15 only (0x7b3a3a); all Aran codes are >= 0x7a, so a polearm uses the stab multiplier 3.0, not 5.0 (`BotFight.mult` already does when given the real action code).
- Polearm / High Mastery: `BotFight.masterySkill` (High Mastery step first, accuracy x of both).
- Final Charge / Cross / Blow and the hidden swings are plain Skill.wz `damage` x lines; Rolling Spin's `prop` roll is in `physLine`.

**Unverified:** the chain window and direction keys; Tempest per-line damage for non-boss mobs (branches 0x7b2f0a / 0x7b2f58 / 0x7b33e0 and a `mobinfo+0x7c` path 0x7b5283 are not decoded, the model uses the skill percent per line; the server kills non-boss, `AbstractDealDamageHandler` 518-531); Final Cross's airborne bonus; everything in A4 is DIS only (no Unicorn PDamage harness for the Aran terms); job 2000 (needs 20000017 / 20000018 with levels, BotBuildAran); the bot's pick (dps vs melee) is a policy, not a client rule.

**Steps (A6, DIS 0x98d2ee..0x98d75f, 0x98d846, 0x986447).** A swing that hit moves him along the ground, px per 30 ms step: Double Swing 15 px after 240 ms, Triple Swing and the hidden triples after 150 ms, the hidden doubles at once; Final Charge after 60 ms 3 x 31 px, then x 0.8 a step for 180 ms (179 px). No step at an immobile or tossed first mob or where no floor is within 30 px (`BotAran.steps`, `BotBody.dash`). He cannot swing in the air (0x988c9c). The hidden swings' box is their own afterimage lt / rb (180 px), not the weapon's.

**Facing seen by others (0x9c08c5, 0x9bffcc, 0x453c43).** A viewer's client takes the side from the attack packet, then every frame sets it back to the side of the movement it is playing. So a bot on the ground turns first and swings once the viewers' copy has turned (`BotEngage.turned`, `BotBody.turnShown`); with nothing left to play they see the turn in the same tick.

### L. Attack timing for Cygnus, Aran and Evan (`BotTiming`; DIS + Unicorn StringPool, v84 image, all VAs base 0x400000)

All attack, buff and keydown skills of the three classes go through the same client path as the Explorers, so one formula covers them (`BotTimingTest.cygnusAranEvanSkillsTimeLikeTheClient` pins 46 skills at speeds 2, 5, 10).

| what | client | VA |
|---|---|---|
| action table | 173 entries, stride 0x18, index = wire action code; names decoded with the StringPool (key 0xb51c0c, rotate by seed, `xor==0` keeps the key byte). `CODES` equals it entry for entry, including swingT2PoleArm 123 ... finalCharge 135, finalBlow 137, finalToss 138, magicmissile 139 ... Evan dragon codes 141-161 | init 0x4a8b24..0x4ab5d5, table 0xc45ae8 |
| frame delays | body loader reads Character.wz 00002000.img: a missing `delay` is 150, a present 0 stays 0, a negative delay counts as its size; a composite (frames with an `action` child) | 0x406b93 |
| speed scaling | every action but walk: `s = clamp(speed, 2, 10)`, each frame plays `(s + 10) * delay / 16` ms (integer divide per frame). The old `1.6 - s/10` was 0.75 vs 0.714 at speed 2, 1.1875 vs 1.4286 at 9, 1.25 vs 1.667 at 10 | 0x4556df, 0x45637f |
| frame stepping | 30 ms tick: `remaining -= 30`; at <= 0 the next frame starts and its scaled delay is added to what is left over. A 0 ms frame still costs one tick. Total = tick count until the last frame ends | CAvatar::Update 0x453dde |
| attack speed | `s = weapon attackSpeed; Double Stab (4001334) -2; + booster + Speed Infusion (both negative buff values); cap 10, floor 2` | 0x787373 (booster = CTS bit 11, Speed Infusion = two-state stat 4) |
| action choice | a skill's Skill.wz `action` list, picked `list[rnd % count]` (Brandish 11111004 = brandish1 / brandish2); a skill without one uses the weapon family row | 0x78839e, 0x788423, rows 0xc34088 |
| hit time | the client schedules the effect at `entry[+0x10] * scaledSum / rawSum` (negative-delay share of a composite, all but the last frame of a plain action) | 0x98a567 (melee), 0x98ee54 (shoot) |

What the bots use for the hit: the scaled time before the first positive-delay frame of a composite, and before the afterimage's first frame for a plain action. The recorded bow and crossbow ball delays (`client-truth-ranged.log`, 302 rows) match that: bow shoot1 at speed 5 = 281 + 140 = 421 ms against a recorded 423, crossbow shoot2 = 627 against 623, so `BotRanged.BALL_LEAD_MS` is 0 (it was 14, fitted to the old 409 ms hit). The 0x98a567 effect time is a different number for a plain action (all but its last frame), so it is not used.

Checked against `combat-truth.log` (grep only; it has no Cygnus, Aran or Evan rows): the lower quartile of consecutive same-skill attack gaps equals the tick total within one tick: Double Stab speed 2 600 ms (recorded p25 585-660), claw 4001344 speed 4 720 (719), speed 6 810 (792-835), bow 3001004 speed 5 750 (737), gun 5001003 speed 5 480 (490), sword 1001004 speed 4 720 (715-719), spear speed 5 750 (744-746). The old rate model was 5-8 % short on all of them.

Changes for existing Explorer timing (the client proves the old numbers wrong): totals move +5 % at speed 2, +8 % at 4, +3 % at 5, +1 % at 6, -17 % at 9, -25 % at 10; Double Stab now swings two speed steps faster (a dagger 4 becomes 2); Speed Infusion (`Bot.attackSpeed`) counts; plain-action hits move by up to 12 ms.

Closed from the client: the family a basic attack plays is the weapon's `info/attack` (spear 1432000 and polearm 1442000 are both 2), validated against two row tables, melee rows at 0xc34088 (stride 0x18, row 2f-2, the F row 2f-1 is the final attack) and ranged rows at 0xc34238 (stride 0x10) through 0x7887b9 / 0x7888dc. Family 2 = {swingT2, swingP1, swingP2, stabT1, stabT2} (codes 10, 13, 14, 19, 20), so `FAMILY[2]` holds all five in that order (it had two).

Keydown press (0x9a9761): the body action of a key down and the action field of its SKILL_EFFECT packet are the skill's `prepare/action` name looked up in the 173 entry table (loader 0x77f8d7, lookup 0x4ae28a, stored at this+0x574 by 0x9a9f2c, written `(left << 15 | code & 0x7fff)` at 0x9aa00e), -1 when the name is not in the table. Evan Fire Breath breathe_prepare 142, Ice Breath icebreathe_prepare 144, both Hurricanes shoot1 22, and "dash" (Corkscrew 5101004 / 15101003, Poison Bomb 14111006, Big Bang, Piercing, Grenade, Monster Magnet) is not in the table: -1, sent as 0x7fff. The speed byte comes from 0x787373 with skill id 0 (no Double Stab step). `BotTiming.prepareCode` returns it and `BotKeydown.send` writes it into the press.

Key up (0x99a1c8, called when the key is no longer held, 0x9837ee / 0x98378e): charge = clamp(held ms, 30, 0x509699 max); a body action in progress (0x4535d9 > -1) is re-timed with the avatar slot +0x14 (0x4556df) at speed 6, i.e. rate (6+10)/16 = 1, unscaled; the key-up effect (`keydownend`, 0x96d6e6, duration `(6+10)*1000/16` = 1000 ms) is an effect layer only, it never holds the body. Hurricane, WA Hurricane and Rapid Fire (3121004, 13111002, 5221004) attack nothing on release (they shot while held) and only send the 0x5c end packet (0x9ad694): the body finishes the last shot at speed 6, so `BotKeydown.endMs` = ticked total of the shoot action at speed 6. Every other charged skill (Evan breaths, Corkscrew Blow, Poison Bomb, Piercing, Grenade, ...) attacks on release through the family attack (melee 0x98875d, shoot 0x98da5f, magic 0x99137f), so the next action starts after that attack's ordinary scaled total (`mv.totalMs()`, speed from 0x787373). The held repeat is only the Hurricane / Rapid Fire shot: one shot per update frame once more than 100 ms passed since the last one (0x983609..0x983640, last-shot stamps +0x32a0 / +0x32a4); no other keydown skill repeats while held. The prepare action's body frames are the press (0x9a9f2c) and keep playing at the press speed until the key goes up. Unverified: how long after a key up the last Hurricane shot action still has left (the model takes the full action at speed 6, an upper bound); no recorded SKILL_EFFECT rows exist to check the press bytes; the unknown percent stat that 0x787373 interpolates toward 10 (bots have none).

### M. Evan dragon, Mir (`BotFollower.MIR`; DIS, v84 image, all VAs base 0x400000; nothing emulated; client-truth.log holds MOVE_DRAGON packets by now, not compared yet)

- Objects: CDragon (IGObj, vtable 0xb447a8, Update slot 0 = 0x507ae7) owns CVecCtrlDragon (vtable 0xb923a8; ctor 0x9feb05 stores the owner user id at +0x24c and the follow offset 5 at +0x258; Begin 0x9f8c50 returns 30, UpdateActive slot 10 = 0x9feb29, MakeContinuousMovePath slot 6 = 0x9f837b, EndUpdateActive slot 11 = 0x9ff057). Each CDragon::Update calls `UpdateActive` 0x9f8c19 once, so one 30 ms step per game tick; the 30 ms game tick itself is the user's (J), the loop that drives IGObj::Update was not re-decoded.
- Owner position (0x9feb40 user lookup, vtable +0x10 of its layer vector): the user's own position, x and y, no offset added. The target.
- Follow (0x9feb86..0x9fef7e): snap rect = (-360, -200, 360, 200) offset to the dragon (OffsetRect 0xc49b54, PtInRect 0xc49b84, right / bottom exclusive); outside it the dragon is put on the owner (vtable +0x40 of the position interface), `0x53b018(4)` adds a type 4 path element (duration 0) there, and the y mode / counter (+0x250 / +0x254) reset. x: owner more than 5 px (+0x258) away -> `x = min(owner.x - 5, x + 7)` (mirrored; the 7 is the constant at 0x9fecf9 / 0x9fed43). y: mode 0 counts steps with `|dy| > 30` (5 in a row switch to chase); chase moves `min(|dy| x 0.1f, 17) + 1` px a step toward the owner until it is on him; in mode 0 only a gap over 100 px moves it. Stance (0x9ff005 -> 0x50753a) 2 / 3 moving right / left, 4 / 5 standing, changed after 5 steps of one direction.
- Path (CMovePath at +0x1ac; Add 0x6a1859 per step with duration 30, equal type 0 fragments merge): `NeedsFlush` 0x6a1502 reads the flag at +0x40 and the queued time at +0x58: flag set -> a packet as soon as 500 ms are queued, else 1000 ms (mobs). The flag is set by SetActive 0x9f86ed..0x9f8730 for owner types 0, 3, 4 and 8; the dragon's owner type is 8 (0x506de0 returns 8) -> 500 ms, i.e. 17 steps of 30 (510 ms), a standing dragon too (one standing fragment of the queued time).
- Packet: `EndUpdateActive` 0x9ff057: `NeedsFlush(0)`, `COutPacket(0xBA)` (ctor 0x703cfa), `CMovePath::Flush` 0x6a1567 -> `Encode` 0x6a121a: origin x, y shorts (the start of the path), count byte, fragments. No other field (no tail, nothing like the pet's). Server side `MoveDragonHandler` reads exactly that (MovementHeaderTest).
- Code: `BotFollower.run / step / follow`, `BotActs.moveDragon`, called from `BotMove.drive` every tick, whether the bot moves or not (one compare a tick while he stands; the standing packets are left out, viewers draw the same). The first packet after a rest waits 190 ms, so on a viewer's screen he does not set off before his owner, whose path plays 460 ms late. Pinned by `BotFollowerTest` (trail within 5 px at most 7 a step, the snap element, 17 x 30 ms reaches 500 ms, stance turn).
- Unverified: the loop that drives CDragon::Update (30 ms taken from the user's tick), and how the position interface +0x40 call moves the layer (cosmetic).

### N. Cygnus class cases (`BotFight.baseAccuracy / baseAvoid`, `BotFightPhys.weaponCritSkill`, `BotMelee.critPunch`; DIS, v84 image, all VAs base 0x400000)

Decoded from the SecondaryStat basic-stat function (0x7a2162, the body after 0x7a18ff) and from `CalcDamage::PDamage` 0x7b2a06. `BotCygnusClientTest` pins each rule.

| rule | client | VA |
|---|---|---|
| class group `g` | `(job % 1000) / 100` (idiv 1000, remainder, idiv 100) | 0x7a2199..0x7a21a8 |
| Brawler / Gunslinger test, only inside `g == 5` | the RAW job `/ 10` compared with 0x33 (51) and 0x34 (52), no `% 1000` | 0x7a226a..0x7a226f, 0x7a2302..0x7a230e (avoid), 0x7a2557..0x7a2560 and 0x7a2607..0x7a260d (accuracy) |
| avoid, 51x | `LUK/2 + (int)(DEX x 1.5)` (1.5 @0xb50238) | writer 0x7a22cc |
| avoid, 52x | `LUK/2 + DEX/8` | 0x7a2365 |
| avoid, every other job, including `g == 5` | `LUK/2 + DEX/4` | 0x7a23e2, 0x7a247f |
| accuracy, `g` 3 or 4 | `DEX x 0.6 + LUK x 0.3` (0.6 @0xb49a10, 0.3 @0xb50230) | 0x7a24ac |
| accuracy, `g == 5` | 51x `DEX x 0.9 + LUK x 0.3` (0.9 @0xb44490); 52x and all other `g == 5` `0.6 / 0.3` | 0x7a2566, 0x7a2612, 0x7a2690 |
| accuracy, else (warrior, mage, beginner, Aran, Evan) | `DEX x 0.8 + LUK x 0.5` (0xb41d50 / 0xb41d58) | 0x7a2711 |
| weapon crit skill id | job / 1000 == 1: bow and crossbow 13000000, claw 14100001; any other job 3000001 / 4100001; knuckle 15110000 for every job (no job test); bow and claw only when the attack is ranged (arg == 1) | 0x7873cd (weapon type 0x2d/0x2e bow, 0x2f claw, 0x30 knuckle; job test at 0x787441..0x787453 and 0x7874af..0x7874c1) |
| Shadow Partner skill id | job / 1000 == 1 reads 14111000, else 4111002 (the buff data, not a crit term) | 0x7b2a31..0x7b2a61 |

Consequences:
- Thunder Breaker (1500, 1510, 1511, 1512) is `g == 5` but raw job / 10 is 150 / 151, so it is NOT a Brawler: accuracy `0.6 / 0.3`, avoid `LUK/2 + DEX/4`. The old `job % 1000 / 10 == 51` test wrongly gave 1510-1512 the Brawler numbers (0.9 accuracy, DEX x 1.5 avoid); fixed to `job / 10`.
- Night Walker (1400..1412) is `g == 4` like a thief, Wind Archer (1300..1312) `g == 3` like a bowman, Dawn Warrior `g == 1`, Blaze Wizard `g == 2`, Noblesse 1000 `g == 0`, Aran 2xxx `g == 1`, Evan 22xx `g == 2`: no special case for any of them beyond what the `g` table already gives (the Java `g >= 3 && g <= 5` and `job % 1000 / 100` already matched).
- Cygnus crit passives are read as the weapon crit skill: Wind Archer Critical Shot 13000000 (Skill.wz 1300, level 1 prop 12 damage 105), Night Walker Critical Throw 14100001 (1410, level 1 prop 21 damage 113), Thunder Breaker Critical Punch 15110000 (1511, level 1 prop 12 damage 105). They enter the same gate as the Explorer ones (D3: `rate = prop + SE`, needs the skill learned or Sharp Eyes, never 3211003 / 4111004 / 4221001). Before this change the ranged roll read 3000001 / 4100001 for a Cygnus bot (level 0: no crit ever) and melee never crit-rolled, so Wind Archer, Night Walker and Thunder Breaker had no crit at all.
- Aran and Evan are job / 1000 == 2: the Explorer ids (a bow or claw crit skill they never learn). Aran's own crit is Combo Critical (K); Evan's Critical Magic (D4) stays unconfirmed.
- Other Cygnus-only branches seen in PDamage, not crit terms and not modelled: Wind Walk 13101006 (0x7b4e27), Vanish 14100005 (0x7b4e88) damage terms, skill-specific factors for 14001004, 14101006, 14111005, 14111006, 15101006, 15111004.

Bot change: `weaponCritSkill(job, weaponType, ranged)`; `BotRanged.roll` passes the job; `BotMelee.critPunch` rolls a knuckle swing through `BotFightPhys.physLine` with the crit skill only when 15110000 is learned (else the closed-form line as before; one weapon-type test and one skill-level lookup per swing). `BotKeydown.meleeLine` (Corkscrew Blow) takes the same crit line. Not done: Brawler's Stun Mastery crit on a melee line.

### O. Summons and pets that follow a bot (`BotFollower`, `physics/VecCtrlFlyer`, `physics/VecCtrlPet`, `physics/MovePath`; DIS, v84 image, pets also against the owner's recording)

Summon, CVecCtrlSummoned (vtable 0xb928e0, init 0xa0f753, UpdateActive 0xa0f82a; owner type 4, so a packet at 500 ms queued, opcode 0xB4 at 0xa0fd89: object id, path):
- Move ability 0 never moves. 1 trails: x within 42 px (Soul 11001004, Flame 12001004, Storm 13001004, Darkness 14001005, Lightning 15001004) or 70 px (all others) of the owner, 7 px a step; y only once he is 20 px off for 30 steps or 100 px at once, then 7 px a step to his height. 3 (Silver Hawk, Golden Eagle, Summon Dragon, Frostprey, Phoenix, Gaviota) flies.
- Abilities 1 and 3 snap to him outside (-300, -200, 300, 200), type 4 element. While its attack animation runs ([CSummoned+0x148]) it stays put.
- Flying 0xa0fe1e: a target within 60 / 30 px of the owner (rand % 120 - 60, rand % 60 - 30, 0x7ccc40 sets the owner as its anchor), a new one when within 10 px or when the owner is 120 px from it; side key toward it, a jump each step it is below it, the up key within 10 px. Air physics of the shoe-fly branch (0x9fa4c0) with fly force and speed 1 (0x7c80e6): 200 px/s. Map edges 0xa1020c turn it 30 px inward, no footholds.
- Stance 0x7cbf10: 2 / 3 trailing, 12 / 13 flying, 4 / 5 still.
- MOVE_PET to viewers: owner id, slot byte, then CMovePath (origin x, y, count, fragments); there is no pet id in it. A path opening with a relative fragment (a jump) starts at the origin, so the id sent there threw the pet far off (`PacketCreator.movePet`, MovementHeaderTest).
- No summon packet is in any recording. Not decoded: the height added to a flyer's snap (0x42660a), taken as 0; it flies to its next target at once.

Pet, CVecCtrlPet (vtable 0xb927e0, UpdateActive 0xa0b8bd, owner type 3), one pet out:
- It runs the base ground and air physics, and 0x71fe52 copies every field of the owner's shoe: same speed, jump, acceleration and braking. Recorded: nearly every busy map has the same top speed for both (125, 162, 170, 212, 237 px/s).
- Keys each step: none under 80 px from his x, toward him over it; the drop's side instead while it goes for one.
- It jumps when a wall is within 40 px ahead (turns round when it stands right at it), at a drop or wall at the end of its platform (0xa0c68f; half the time it walks off instead when he is below), all the time under a platform he stands on, and in water when he is 50 px higher.
- Leash (-450, -200, 450, 200): to 10 px over his spot, if the floor there is within 50 px of him (type 3 and 4 elements), and it falls the rest in the stance it had.
- Rope: onto his spot at once (type 5 element), then his up / down keys at 3 px a step. 200 ms after he is off it jumps off to the side of his last rope jump ([user+0x2bbc]); 0 falls along the rope. The real client starts that field uninitialised (recorded: vx -9857, the pet thrown to the map's edge); ours starts at 0.
- Stance 0x720caf: 2 walk, 4 or 22 standing (one of the two at random each time the stand animation ends, lengths from Item.wz stand0 / stand1), 24 at fullness 50 or less, 6 air, 12 water, 30 on his back.
- Packets: 510 ms each; one in which it only stood where it was is not sent (recorded the same). Ours open with 190 ms of standing when the viewer has nothing queued, as Mir's.
- Checked by replay: the owner's recorded MOVE_PLAYER drive him, and 6,886 windows of the recorded MOVE_PET (without drop hunts and rope exits, whose cause is not in the packets) are met two seconds later within 5 px (median), 16 px (three quarters). `VecCtrlPetTest` keeps 700 of those packets.
- Not decoded: the delay of an animation frame without one (120 ms used). The multi-pet spacing (0xa0bf63) is decoded, not ported: bots have one pet.
- Cost: 50 ns a step (33 a second), a pet beside a standing owner less.
