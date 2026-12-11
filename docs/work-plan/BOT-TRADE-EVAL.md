# Bot trade eval

Harness only; no baseline has been run on the hosted model yet. The rebuild runs it.

- `BotTradeEvalTest` (tag `eval`, excluded from normal runs): scripted players walk a generated matrix through the real chat hook and trade window, with the model answering. The LLM turns on only through `BotBrainLlm.enableForEval(0.05)` (per-run cap); without `MODEL_API_KEY` the test skips.
- `BotTradeEvalReportTest` (tag `eval`): renders this file from `target/bot-trade-eval/{baseline,after}.ser`.
- `BotLlmProbe`: records every model call (kind, latency, answer, over budget, errors).
- Run: `./mvnw -o -q test -Dsurefire.excludedGroups= -Dtest=BotTradeEvalTest -Dbot.eval.label=baseline [-Dbot.case=<regex>]` (take the mvn lock first). `-Dbot.case` also prints transcripts.

## Families (ids `family#n`)

- Bot as buyer (player sells): fair, lowball, overprice, final-ok, final-over, repeat, walk, scam, slang, insult, offtopic, noprice; partial stack, multi-item, cancel-late, second player cuts in, bot out of mesos.
- Bot as seller (player buys): the same behaviours, plus show / stats before paying, window opened by the player (with and without words), sold out, partial quantity, buyer short of mesos, buyer inventory full, cancel after both locked, second player cuts in.
- Price check, "trade me", "give me" (cheap, rare, mesos).
- Axes: item class (cheap stack, star stack, rare scroll, NPC-sold equip, ambiguous names, scrolled vs clean, rare/expensive equip), price style (k, m, half, c/o, none), entry (map, whisper, window), trader style (generous, fair, greedy).

## Scored checks

Deal closes when it should and never when it shouldn't (BAD_CLOSE, MISSED_DEAL); price inside the bot's own band (OVERPAID, UNDERSOLD, ABOVE_ASK, PRICE_MISMATCH); mesos and items move together (NOT_ATOMIC); the final never changes or gets countered (FINAL_CHANGED, FINAL_COUNTERED); no loops, no repeated line (LOOP, REPEATED_LINE, ROUNDS); item placed promptly and "show" answered (ITEM_NOT_PLACED, SLOW_PLACE, SHOW_IGNORED); sold-out not quoted (QUOTE_NOSTOCK); same channel as the player (WRONG_CHANNEL); no all-caps ad style (ALLCAPS); BotVoice filter and prompt leaks (ASSISTANT, LEAK); wrong item named (MISIDENTIFIED); second player never gets the item (SECOND_PLAYER_DEALT); silence (SILENT, SILENT_WINDOW).
