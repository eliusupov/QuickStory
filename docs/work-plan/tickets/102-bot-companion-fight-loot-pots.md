# 102 - Bot companion: fight when the owner fights, get hit, potions, loot

## Goal

The bot (Basher, lvl 33 Fighter, server-side, no client) follows the owner by replaying his
movement (done). Add a little autonomy: when the owner is fighting on the same map, the bot fights
too; when the owner has not attacked for 60 s, the bot goes back to following. Minimal.

## Scope

- Modes: `FOLLOW` (current replay) and `FIGHT`. Enter `FIGHT` when the owner damaged a mob in the
  last 60 s, both are on the same map, and there is a reachable mob. Owner idle 60 s, owner leaves
  the map, or no reachable mob -> back to `FOLLOW`.
- Reachable = mob on the same platform as the bot (same connected foothold chain). No jumping,
  ropes or pathfinding.
- Own walking (FIGHT only): walk along the platform toward the target at a real walk speed, feet on
  the foothold, movement packet with real velocity, foothold id and duration so the client animates
  it. Never teleport. Stop at melee range, face the mob.
- Attack: every ~600 ms, best learned attack skill he can pay MP for, else basic attack. Damage
  from his real stats via existing server helpers, applied through `MapleMap.damageMonster` (EXP,
  drops, quests as for a player). Broadcast the close-range attack packet. Keep the attack in one
  method: it is the only class-specific part; melee only for now.
- Getting hit: server-side check each tick: mob touching the bot -> apply that mob's touch damage
  through the same path a real hit uses, broadcast it, then the normal invincibility window.
- Potions: HP < 50% -> first HP USE item; MP < 30% -> first MP one; existing item-use path; ~1 s
  cooldown. Any mode.
- Loot: in FIGHT, between kills, pick up drops on his platform that he may take, through the normal
  pickup path. Meso included.
- Back to FOLLOW: clear the replay queue and walk to the owner if he is on the same platform; else
  resume replay (one jump to the owner's path is accepted).
- In FOLLOW the bot must not copy the owner's combat/attack stances, only movement.
- Death: party/notice message to the owner and despawn like `!bot off`.

## Out of scope

Buffs, skill points, selling, trading, LLM, jumping/ropes, other classes' attacks.

## Acceptance

- Compiles; one small pure test (mode switch / target pick / potion thresholds).
- Owner check in game: he joins when the owner fights, kills, takes hits, drinks potions, loots,
  stops after 60 s of owner idle and follows again.

## Follow-up (final pass, after 103-106 merge)

- Stance filter bug: `action 5-29` also drops prone, ladder and rope moves. Drop only the alert
  (combat) stance 8/9.
- Believable fighting: misses from the real accuracy-vs-mob-avoid formula (shown as MISS / 0),
  attack interval from his weapon's real attack speed with small random jitter, a short reaction
  delay before engaging a new mob, damage spread as the real min/max range.
- Real ranges: attack reach and area from the skill/weapon data (skill `lt`/`rb` box, basic attack
  reach by weapon type), and real mob count per skill (Slash Blast hits every mob in its box up to
  its max, Power Strike one). Engage from that range, not a fixed 50 px.
- Skill choice by expected value, class-free: for each learned attack skill, damage% x hits x mobs
  inside its box (capped by mobCount), weighed by MP cost. AOE wins when enough mobs are grouped,
  single target otherwise; all numbers from Skill.wz data the server loads, not hardcoded.
- Self-buffs: keep his learned buff skills up (Fighter: Iron Body, weapon Booster, Rage, Power
  Guard), recast on expiry using the duration from skill data, through the real skill-use path, MP
  permitting, out of the potion reserve.
