# 102 - Bot companion: fight, loot, potions

## Goal

The bot from ticket 101 (Basher, lvl 33 Fighter) fights mobs near the owner, picks up drops and
drinks potions. Same tick loop, same files. Keep it minimal.

## Scope

- Priority each tick: owner far away (> ~600 px) or on another map -> follow (101 logic). Else
  fight. Else loot. Potions checked every tick before all of that.
- Fight: nearest alive mob within ~400 px of the bot. Out of melee range -> walk toward it (same
  movement broadcast as 101). In range -> attack every ~600 ms: best learned Fighter attack it can
  pay MP for (Power Strike / Slash Blast), else basic attack. Damage from the character's real stat
  range using the server's existing damage-range helpers, applied through `MapleMap.damageMonster`
  so EXP, drops and quests work as for a player. Broadcast the matching close-range attack packet so
  the owner sees the swing. Face the mob.
- Loot: nearest drop within ~300 px the bot is allowed to take, through the same server path a real
  pickup uses (see `ItemPickupHandler`). Meso included.
- Potions: HP < 50% -> first HP-restoring USE item in inventory; MP < 30% -> first MP one. Use the
  existing item-use path (consume 1, apply effect). ~1 s cooldown.
- Death: announce to the owner (party chat or notice) and despawn like `!bot off`.

## Shape for more classes later

Follow, walk, loot, potions (and later selling) are the same for every bot: keep them class-free.
The attack is the only class-specific part: keep it in one place (one method) that picks the skill
and sends the attack. Melee only now; ranged and magic attacks get added there later. No interface
or class hierarchy yet.

## Out of scope

Buffs, skill points, selling, trading, LLM. No anti-stuck or pathfinding.

## Acceptance

- `./mvnw -o package` passes.
- One small test for the pure decisions (target pick, potion thresholds).
- Owner check in game: bot kills mobs near him, gains EXP, loots, drinks a potion when low.
