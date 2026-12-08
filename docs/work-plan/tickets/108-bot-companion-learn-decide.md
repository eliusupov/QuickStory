# 108 - Bot companion: learn from play, decide on events (LLM)

## Goal

The bot learns from what happens to him and makes the rare big choices with the LLM, so he gets
better over time. Routine play stays plain code. One bot only; multi-bot (107) comes last.

## Scope

- Play log (code, no LLM): per map he farms, track kills, EXP/hour, deaths, potions used, time.
- Events that call the LLM (never per tick): level up, map cleared/empty for a while, death,
  potion run done, owner idle for a few minutes, and "stale" play: no EXP for a few minutes, same
  map far too long, the same failure repeating (stuck, dying, empty map). At most one call per few
  minutes.
- Against stuck/boring play: on a stale event the LLM must pick something different from his
  recent choices (new map from the table, restock, suggest a PQ, or a short party-chat line to the
  owner). Recent choices are in the prompt so he does not loop.
- Each call gets: his status, the play-log summary, his notes file, and real game data for
  choices - e.g. a training-spot table built from the server's own data (maps with their mobs'
  levels and EXP), not the model's memory.
- The LLM answers with (a) learnings to write to his notes ("map X at lvl 33: died twice, too
  strong") and (b) at most one decision from a fixed list (stay, move to map id from the table,
  go restock, suggest a PQ to the owner in party chat). Owner instructions always win.
- Learning from the owner stays as in 103 (`remember`); notes are summarized when they grow (final
  pass of 103).

## Out of scope

Several bots, questing, trading, job advancement.

## Acceptance

- Compiles; one small pure test (event throttling / reply validation).
- Owner check in game: after a level up or a death a sensible line appears in his notes, and he
  moves to a better map only when it makes sense and the owner did not tell him otherwise.
