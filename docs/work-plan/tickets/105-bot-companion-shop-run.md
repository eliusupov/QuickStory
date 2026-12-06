# 105 - Bot companion: shop run (sell, restock potions)

## Goal

When his inventory is full or his potions run low, the bot goes to the nearest town shop, sells his
loot, buys potions and comes back to where he was. Minimal.

## Scope

- Trigger: any inventory tab full (equip/use/etc) or HP/MP potion count under a small threshold.
  Also on owner instruction (103: "go shop").
- Nearest shop: the current map's return town; a shop NPC on that town map whose shop sells the
  potions he uses (from the server's shop data). Warp there (map change like a return scroll), and
  stand next to the NPC.
- Sell: all equips not worn and all etc items, through the existing shop sell path (meso as a real
  sale). Keep use items.
- Buy: the best HP and MP potions that shop sells that he can afford, up to a fixed amount each,
  through the existing shop buy path. Keep a meso reserve.
- Return: warp back to the map he left, then carry on (follow / farm / instruction).
- Tell the owner in party chat when he leaves and when he is back.

## Out of scope

Walking to town, Free Market, storage, scrolls, trading, choosing gear.

## Acceptance

- Compiles; one small pure test (trigger + what to sell/keep).
- Owner check in game: fill his inventory -> he leaves, sells, buys potions, comes back.
