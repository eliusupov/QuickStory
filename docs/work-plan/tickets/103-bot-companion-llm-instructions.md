# 103 - Bot companion: follow in-game instructions (LLM)

## Goal

The owner talks to the bot in party chat in plain words ("stay here", "farm this map", "come",
"give me your potions", "remember: in KPQ stage 1 bring coupons to me"). A local LLM turns each
message into one action from a fixed list, the bot does it and answers in party chat. Lessons the
owner teaches are saved to a notes file and fed back into every prompt.

Waits for 101 + 102 to be checked in game by the owner.

## Scope

- LLM: LM Studio local server, OpenAI-style `POST http://localhost:1234/v1/chat/completions`,
  model Qwen3 8B. URL and model id are two constants. Called off the game thread; the bot keeps
  playing while it waits. LM Studio down -> bot answers "brain offline" and keeps its last mode.
- Input: party chat from the owner only. Output: party chat from the bot.
- Fixed action list (JSON reply from the LLM, validated; unknown action -> ignored with a reply):
  `follow`, `stay`, `farm_here` (fight within a radius of the current spot), `go_to_map <id>`,
  `give_item <name|id> <qty>` (drop it next to the owner), `remember <text>`, `say <text>`.
- Notes: `remember` appends one line to a per-bot notes file (e.g. `bots/<charname>.md`); the file
  is part of the system prompt each call. Plain text, owner can edit it by hand.
- Prompt: who the bot is (name, class, level, map, HP/MP, inventory summary), the action list,
  the notes file, the owner's message.

## Out of scope

Kerning PQ actions (rope/platform standing, coupon handover), selling, skill build, trading
window. They become new actions in the list later; the LLM can only combine actions that exist.

## Acceptance

- `./mvnw -o package` passes.
- One small test for the JSON-reply parsing/validation.
- Owner check in game: "stay" / "come" / "farm here" work; "remember X" shows up in the notes file
  and changes later answers.
