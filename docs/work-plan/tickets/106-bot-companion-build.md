# 106 - Bot companion: AP/SP build on level up

## Goal

When the bot levels up he spends his AP and SP like a real player of his class following a common
build guide, so his fighting gets stronger and uses the new skills. Minimal.

## Scope

- AP: a standard warrior split (mostly STR, DEX for the job's accuracy/requirements), applied
  through the existing AP-assign path. Also spend any AP he has unspent at spawn.
- AP and SP builds come from ayumilove's old classic (pre-Big Bang) MapleStory guides (owner's
  choice). Basher only: hardcode the Warrior -> Fighter guide's AP split and skill order (1st and
  2nd job) and put the guide URL in a one-line comment.
- SP: that fixed skill order. Respect max levels and prerequisites; existing
  SP-assign path. Also spend unspent SP at spawn.
- Fighting (102) already picks the best learned attack skill; new attack skills get used through
  that. Buffs are out of scope here.
- Job advancement is not automatic.

## Out of scope

Other classes, buffs, job advancement, equipment.

## Acceptance

- Compiles; one small pure test (next AP stat / next skill choice).
- Owner check in game: level him up (GM command) -> AP and SP are spent sensibly.

## Follow-up (final pass)

- Axe detection: 1H axe is 131xxxx and 2H axe 141xxxx; only 131 is checked, so a 2H axe trains
  Sword Mastery/Booster. Check both.
- Classic order: Improved MaxHP Increase first (its HP bonus only applies to future level ups),
  then Power Strike, Slash Blast, Iron Body.
- Bot memory (103): keep the last ~10 chat lines in the prompt; when the notes file grows past
  ~2k tokens, ask the LLM to summarize it in place. LM Studio context 8k.
