# Gearing plan (owner, 2026-12-14) — NOT BUILT, waiting for the owner's go

Goal: bots gear like real players. Choices look dynamic, differ between bots, and are never dumb beyond a set bound.
Scope: everything gearing-related, scrolls included. Shopping and trading are considered complete.

## Owner's decisions

- Defense (weapon and magic) is worth nothing, everywhere.
- Savvy mix: 25% perfect, 65% normal, 10% careless. No-lifers are always perfect.
- A careless bot's mistake costs at most about 10% damage against the best he could afford; never unusable gear.
- The ~1,600 bots created Dec 12 with identical starter gear are re-dressed once, free, by the new chooser.
- Scrolls are built together with gear.
- Simple, generic, performant. Knowledge gaps "a little bit, not crazy".

## Found gaps (verified in code or DB unless marked)

- Starting outfits use a separate rule (BotSeed.best): armour by PDD+MDD only, from shop lists. 1,616 of 1,647 worn Red Christmas Socks belong to bots created Dec 12.
- BotGoal.cands keeps, per slot, the 10 items asking the highest level before scoring; a lower-level item with better stats can be cut unseen.
- BotGear.better ranks damage first, damage taken as tie-break; speed, jump, avoid not counted (to confirm).
- Market: an item counts as buyable only with trade history (BotWorth basis TRADES).
- Scroll choice not studied yet. Symptom: 7 of 66 bamboo hats scrolled; useless Dark INT helmet scrolls kept.

## Plan

1. Baseline: on the live DB, count bots wearing something clearly worse than what they own or can afford.
2. One scorer for starter outfits, shops, stalls, drops and scrolls. Attack and main stat first; accuracy only while he misses his mobs; avoid for thieves; HP a little; defense nothing. Ties: open scroll slots, looks, price. Confirm the server's hit and damage formulas first.
3. Every wearable item scored; best 10 per slot by value; cached per class and level. Value counts how long he will use it. Combinations compared: two-handed vs one-handed plus shield, overall vs top plus bottom.
4. Savvy: one fixed number per bot from his id. Perfect: knows all items, always the best affordable. Normal: knows local shops, own drops, stalls seen; takes anything close enough. Careless: sometimes second or third best, or keeps a piece too long, inside the 10% bound.
5. Scrolls, same scorer:
   - Use: which item gets which scroll, by expected gain; how much risk (10% / dark scrolls) depends on savvy and wealth.
   - Buy: a scroll is a purchase like gear, part of the goal he saves for.
   - Keep: scrolls that fit gear he wears or will wear soon.
   - Sell: scrolls of no use to him go to a stall or trade (rare-item rule stays).
   - Open slots on an item are valued by the scrolls he owns or can afford.
6. Choices re-run on events (level-up, drop, new stall listing, price change), with a minimum gain before swapping.
7. Availability: current stall listings, quest / party quest / gachapon rewards count as sources. Verify bots sell outgrown gear and that prices respond to demand.
8. One-time free re-dress of the Dec 12 bots at the restart.
9. Proof: sim (perfect bots optimal, careless inside the bound, mix varied), BotMarketSimTest, and the baseline measured again after deploy.

## Waiting

- Owner's go to build.
- Restart also carries the shutdown save fix (748f7302c); owner logs out first.
