# 111 - Bot: attacks, skills and hits from game data (all classes)

## Goal

Every attack, skill, buff and hit the bot does shows in other players' clients exactly like a real
player's, for any class, with real timing. Builds on the attack-visibility fix.

## Scope

- Timing from data: attack action delays from `Character.wz` action frames, skill actions from
  `Skill.wz`, weapon speed + boosters, as the client does (HeavenClient as reference).
- Packet builders for the three attack families (close-range, ranged, magic) and for hits (mob
  touch and mob attacks), each with a round-trip test through the server's own parser.
- Attacks need the body from 110: stand or jump attack, facing the target; can't walk while
  swinging; jump attacks happen naturally when attacking in the air.
- Class stays data-driven: Basher (Fighter) is the one wired now; others only need their skill
  list.

## Acceptance

- Compiles; round-trip tests for all three attack families and hits pass.
- Owner check in game: he sees the bot's swings, skill effects, buffs, damage numbers on mobs, and
  the bot getting hit with numbers over his head.
