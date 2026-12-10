# Bot cash fashion and NX spending

Goal: bots spend the NX they really get (NX cards they pick up, `Character` pickup → `gainCash(1, …)`; no other source, no trickle) like 2008 players: pet, store permit, a coordinated look.

## Pieces
- **BotStyle** (done, curated): 8 themes from on-sale v84 Commodity lines (478 ids, all checked on sale): CUTE, DARK, SCHOOL, STREET, ROYAL, SPORTY, WINTER, ORIENTAL. Each theme = cash equips (hat, face/eye acc, earring, top/overall/bottom, shoes, glove, cape, weapon cover, label/quote/effect ring) + hair colours, lens colours, skins. `zeal(seed)`: 40% don't care, 50% outfit + colours, 10% all-out (every slot, haircut, face). `spender(seed, greedy)`: TRADER (greedy traders) permit first, FASHION look first, PET pet first. `suits(id, gender)`: id thousands digit 0 male / 1 female.
- **BotLook** (job A): spending order by `spender`; themed outfit replaces the random clothing pick; slot "held" only by cash items (catalog members); weapon covers 170 and rings 111 in the catalog. `snFor(itemId, nx)` (done) gives coupon SNs. Buying stays `BotLook.buy` (the handler's own sequence).
- **BotPet** (job B): `dress` puts cash equips into their cash slot through `ItemMoveHandler` (one per visit), only into an empty slot; regular gear untouched.
- **BotSalon** (job C): in a town with a salon NPC, buys the coupon (`snFor` + `buy`) and drives the salon NPC script (as `BotErrand.talk`) to the theme's hair colour, lens colour, skin; all-out bots also a VIP haircut/face from the script's own list. One change per visit, only when it differs.

## Not done
- Couple/friendship rings (need a partner), hired merchants (store flow uses permits), megaphones, gachapon beyond the existing errand.
