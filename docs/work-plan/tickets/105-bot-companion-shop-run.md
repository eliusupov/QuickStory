# 105 - Bot companion: potion run

## Goal

Potions are his lifeline. When his HP or MP potions run low, the bot goes to the nearest town shop,
buys potions and comes back to where he was. Minimal.

## Scope

- Trigger: HP or MP potion count under a small threshold. Also on owner instruction later (103).
- Nearest shop: the current map's return town; a shop NPC on that town map whose shop sells
  potions (from the server's shop data). Warp there (map change like a return scroll), stand next
  to the NPC.
- Buy: the best HP and MP potions that shop sells that he can afford, up to a fixed amount each,
  through the existing shop buy path. Keep a meso reserve.
- No space in the USE tab: sell (existing shop sell path) other use items first - weaker/other
  potions and useless use items - but keep scrolls. Still no space: sell whatever use items are
  needed to fit the potions, scrolls included.
- Return: warp back to the map he left, then carry on (follow / fight).
- Tell the owner in party chat when he leaves and when he is back.

## Out of scope

Selling loot from the equip/etc tabs, walking to town, Free Market, storage, trading.

## Acceptance

- Compiles; one small pure test (trigger + which use items to sell/keep).
- Owner check in game: drain his potions -> he leaves, buys, comes back.

## Follow-up (final pass)

- Never sell any HP/MP restoring item: mixed potions (Elixir, Power Elixir) are counted as "other"
  and can be sold today.

## Realism (owner, after first playtest) - simple version

- No town trip. When he needs potions he announces it, moves (with his own body/nav) to a safe
  spot on the current map - a rope/ladder or a platform with no mobs - stays there a few seconds
  as if shopping, and buys through a GM-style remote shop the way the owner would with a shop
  command (reuse `!gmshop`'s shop or the potion shop's data and the real buy path). Then announces
  he's back and returns to fighting.
- Replaces the warp-to-town flow; remove that code.
