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
