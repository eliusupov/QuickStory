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

## Realism (owner, after first playtest)

- Teleporting to town and back is fine (the owner is a GM and does it too), announced in chat.
- In town it must look like a real player: arrive at the town's normal spawn point (like a return
  scroll), walk to the potion NPC with his own body/nav (109/110), stand at the NPC a few seconds
  as if shopping, buy, then announce and teleport back to where he was.
- Town choice (owner): fixed for now - Henesys potion shop (Ludibrium's is equally fine). No
  nearest-town logic needed yet.
