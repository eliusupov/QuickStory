# Bot megaphones (checklist G2, G2b, J7)

Bots buy megaphones with their own NX and shout like players. Code: `life/BotMegaphone`; hooks: `Bot` tick and level-up, `BotLook.wanted`.

## Types in the v84 data (Commodity.img on sale, Item.wz 0507, UseCashItemHandler case)
- 5071000 Megaphone: SN 30100000 (1x, 300 NX). The handler broadcasts channel-wide, which is the whole world on one channel.
- 5072000 Super Megaphone: SN 30100002 (1x, 1300 NX). World broadcast.
- 5076000 Item Megaphone: SN 30100040 (1x, 1300 NX). World broadcast, shows one inventory item.
- 5077000 Triple Megaphone: SN 30100038 (1x, 2500 NX). World broadcast, 1-3 lines.
- 5390000 / 5390001 / 5390002 / 5390005 / 5390006 Avatar messengers (Diablo, Cloud 9, Loveholic, Cute Tiger, Roaring Tiger): SN 30100018 / 30100026 / 30100022 / 30100044 / 30100042 (1x, 1700-2000 NX). World broadcast with the avatar, 4 lines, handler `itemType == 539`.
- Not used: 5070000 Cheap Megaphone, 5073000 Heart, 5074000 Skull (no Commodity line, no handler case); 5075xxx MapleTV (a different feature).
- NPC shops 1337 / 9999993 sell them for 1 meso (owner's custom shops): bots do not use that path.

## Acceptance
1. Purchase: only through `BotLook.buy` (the cash shop handler's sequence). Debits the shop price from earned NX; refused with less NX; the saved-for store permit is not touched (`BotLook.spare`).
2. Use: through `UseCashItemHandler` with the client's own packet, so everyone sees it; one megaphone is consumed, only when the bot holds one (bought or earlier).
3. Item megaphone carries a real inventory item that `BotWorth.highEnd` accepts; nothing below that threshold is advertised. Sell/buy lines are the bot's own `BotHangout.ad` text (parses back) and are posted to the order board.
4. Purposes by persona: SELL (item), BUY (a real want), GZ (level 30/40/... within 10 min), DRAMA, JOKE, PARTY. Weights per archetype; MERCHANT sells and buys only, SHY almost never talks; GZ only after a milestone.
5. Wording is scripted from pools, 2005 style, at most 70 chars a line, archetype voice tail. No LLM. A real player's whisper reply goes through the existing chat/brain path.
5b. One message, one megaphone: a message of several scripted lines that joins to at most 70 chars goes out as one line on a regular/super one; the triple is only for lines that do not fit joined. Kind per purpose: SELL item, BUY super, the rest regular or super, 8% an avatar messenger of the five.
6. Rate: one global limiter for world-wide types (super, item, triple): gap = 60 s x uniform(0.5, 1.5), so about 60 an hour. A separate limiter for the regular one: mean 5 min. A bot talks again after 20-40 min. A failed purchase or use gives the slot back. A shout holds the other limiter back 30 s, so two bots never fire back to back.
7. Tests (no network): purchase debit/refusal, rate over a sim hour, item carried in the packet, persona mix, threshold.
