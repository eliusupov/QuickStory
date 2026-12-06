# 107 - Bot companions: several bots at once

## Goal

Several bots online at the same time, each its own character with its own brain, build, notes and
mode. Today `Bot` is a static singleton with `BOT_CHAR_ID = 53`.

## Scope

- `Bot` becomes one instance per bot character; a small registry of running bots by character id.
- `!bot on <charname>` / `!bot off <charname>` (no name = all of the caller's bots). Refuse a
  character whose account is logged in for real; block real logins to accounts with a bot online.
- Each bot has an owner (the GM who spawned it), its own replay queue, mode, notes file
  (`bots/<charname>.md`), build (by its job), potion run.
- LLM only where judgment is needed: understanding owner chat and summarizing notes. Everything
  else (moving, fighting, potions, build, shop) stays plain code. One shared LM Studio; requests
  from all bots go through one queue so the GPU is never asked for two answers at once; a bot
  waiting for its answer keeps playing.

## Out of scope

Bots without an owner, other classes' attacks/builds (separate tickets per class).

## Acceptance

- Compiles; `Bot*` tests pass.
- Owner check in game: two bots on, both follow/fight, each answers its own chat.
