# The HD / Ezorsia v2 client on v84

**Scope:** finish the owner's 1280x720 widescreen HD client so it launches and plays on v84,
decomposed into five tickets S1-S5 (files `74`-`78`). This is the specification; the tickets carry
the addresses, the acceptance criteria and what blocks each one. Nothing here restates a file path
or an offset, because both go stale and the tickets are where they belong.

This continues tickets `30-hd-client-v84` and `30b-hd-v84-phase1`. Those two are the record of the
port and the verified patch set; this spec does not repeat them. Read them for the history.

---

## The exception, stated first so nobody re-files it

HD / Ezorsia v2 is a **client-side resolution mod** - a widescreen renderer that runs on top of the
v84 client. It is **not in the v84 data.** By the standing rule (*is it in the v84 data? if no, we
do not build it*) it fails the parity test outright.

It is here anyway because the **owner asked for it** - the same shape of exception as the
`v83 legacy` rows. It is **owner-requested**, not a v84-parity gap, and **must never be relabelled
as one.** If a future audit finds an HD row and reasons "this isn't in v84, refuse it," the audit is
wrong: the owner gated this work in, and only the owner gates it out. Class: `owner-requested-hd`.

Licence: MapleEzorsia v2 is **AGPL-3.0**. The owner runs it himself, which is fine; anything derived
and ever redistributed inherits AGPL. Note it in whatever ships.

---

## Problem statement

The v84 cutover is done and an Evan plays on a real v84 client - but on the stock 800x600 client.
The owner's HD client is the one feature the cutover has not yet carried across. Ezorsia's effect
stack is hardcoded against v83 addresses; on v84 those addresses have moved, so the patches have to
be relocated to the v84 binary before the HD client will run.

The relocation is essentially done. An offline harness ports Ezorsia's hardcoded-v83 patches to a
v84 formula-based patch table and verifies them without ever launching the client. The shipping set
is at **99.7%** (288/289): the v83->v84 address port passes, the loader DLL builds and deploys, and
a full HD client is already assembled. What remains is one unresolved patch op, a short tail of UI
drift values, a mount check on the packaged UI archive, and the one thing an agent cannot do - a
human launching the client and walking every screen.

---

## The server-is-a-no-op finding - do not re-open server work

**HD requires zero server-side work.** It adds no opcodes and no packet deltas. `sendops-84` and
`recvops-84` already serve both v84 clients, HD and stock alike; every v84 wire fix this project
needed landed under tickets 22, 32, 36, 38, 40 and 41. HD is a rendering mod - it changes how the
client draws, not what it says on the wire.

This is stated plainly so nobody opens a server ticket for it. If a bring-up screen misbehaves, the
cause is a patch op or a UI value in the **client** stack, never a packet layout. No changeSet, no
opcode, no PacketCreator edit belongs to this effort.

---

## What "full support" means

The HD client **launches on v84 and plays end to end** at 1280x720: login, character select,
character creation, in-game with a correct status bar and chat, the inventory and equip windows, the
cash shop, the boss HP bar, super-megaphone rendering, and the Mu Lung Dojo UI - each drawing
correctly at the widescreen resolution, with no leftover v83 patch relocating a wrong address and no
UI element clipped or misplaced. The owner signs off after playing it on a copied client directory.

---

## The five slices

1. **S1 - close the last patch op and the flagged cave edits.** One op is still open
   (`ccLoginDescriptorFix` at `0x0060D85B`) and two cave-body edits are flagged. RE/harness work,
   fully offline - no launch. Agent.
2. **S2 - fold the 17 vanilla-drift UI values into the loader formula.** Seventeen UI coordinates
   that drift from the formula, folded in as explicit entries. Agent writes it; only the owner can
   confirm the pixels are right, on launch.
3. **S3 - verify `EzorsiaV2_UI.wz` mounts on v84 and its four StringPool ids resolve.** Offline
   structural check. Whether it renders needs a launch. Agent.
4. **S4 - first-launch bring-up walkthrough.** Boot the assembled HD client and walk every screen,
   fixing per screen. **Cannot be an agent** - it is a client launch, which agents may not do.
5. **S5 - owner verification sign-off** on a **copied** client directory. Human-only, launch.

S1-S3 are startable now, offline, by an agent. S4-S5 are blocked on the client launch and are the
owner's to run.

---

## Asset HD treatment for v84 new/changed content - RESOLVED

HD is **runtime render-scaling**, not a per-asset treatment: a DLL (`hd-res-3.3.0.dll`) patches EXE
addresses so vanilla art draws at 1280x720. Byte-compares confirm `client-hd\Map.wz` and `UI.wz` are
**byte-identical** to the pristine v84 carve - the HD client ships stock v84 art. So v84's new
content (dragonRoad/dragonDream, Neo City, Slumbering Dragon Island, RaceSelect BtEvan, DragonEquip,
new MobGage bars) inherits HD **automatically** at launch, with no processing. There is **no asset
pipeline and no "HD2" tool** - none exists on disk or upstream. The only per-content work is optional
**launch-time viewport tuning** of new UI screens that look wrong at 1280x720, done by hand-editing
`EzorsiaV2_UI.wz` exactly as the v83 client did - discoverable only by launching (S4).

Evidence and byte-compares: `docs/work-plan/HD-ASSET-METHOD-FINDINGS.md`.

## Out of scope

- **Any server change.** See the no-op finding above.
- **Any `.wz` data edit or client/loader code change** authored from this spec. The tickets that
  touch the harness and loader are S1-S3; this document authors nothing.
- **Upstream's dinput8-proxy architecture.** Our fork delivers effects through the `ijl15.dll` +
  `edits\` stack; the port targets that, not upstream's proxy.
- **Re-deriving the patch table or the assembled client.** Both exist. This effort closes the tail
  and verifies, it does not rebuild.
- **Relabelling this as parity work.** It is owner-requested. Permanent.

## Character Info item tooltip (userinfo-tooltip.dll, 2026-12-14)

- Hovering an item in another character's Character Info > Item List shows the inventory tooltip with that item's real stats.
- Server: after CHAR_INFO, `PacketCreator.charInfoItems` sends opcode 0x7FFE (char id, count, equipped items). Clients without the DLL drop the unknown opcode.
- Client: `tools/userinfo-tooltip` (build.cmd), copied into `edits\`. Hooks ProcessPacket 0x49B502 and the Item List's mouse-move vtable slot 0xB8FB2C; v84 addresses are listed in the source.

## Item lock and shop Sell All (item-lock-sellall.dll, 2026-12-14)

- **Lock:** right-click an inventory item. The client sends `QS_ITEM_LOCK` (0x7FF0) `{byte tab, short slot}` and
  `ItemLockHandler` flips the item's `LOCK` flag (the Item Guard seal) and re-sends the item. The v84 client
  already draws its padlock for that flag and refuses to sell it by hand. A timed item can only be unlocked:
  the expiry check turns a locked timed item permanent.
- **Sell All:** a SELL ALL button at (372,15) on every NPC shop, above SELL ITEM, drawn in the shop's own BtSell art (`gen_button.py`). The top strip of the shop is its drag handle, so the hit test (0x77628A) is hooked to let the button take clicks. It totals the open sell
  tab as the client built it, asks with the client's Yes/No dialog ("N items from your X tab for M mesos"),
  then sends `NPC_SHOP` mode 4 `{byte tab, short n, n x (short slot, int itemId)}`. `Shop.sellAll` re-checks
  every item (same id, not locked, not cash, not a star or bullet, not a quest item, no meso overflow;
  0-meso items are sold too), sells whole stacks and answers with one shop result.
- Source and addresses: `tools/item-lock-sellall/`. Install by copying `item-lock-sellall.dll` into the
  client's `edits\`. A client without it never sends these packets.

## Equip tooltip roll ranges (equip-range-tooltip.dll, 2026-12-18)

- Each equip stat line in the item tooltip ends with the fresh-drop roll range, e.g. `WEAPON ATTACK : 55 (50-60)`, the bracket in the tooltip's regular (non-bold) white font.
- Range is `ItemInformationProvider.getRandStat` on the WZ base value b: `r = min(ceil(b*0.1), cap)` (cap 10 for HP/MP/W.DEF/M.DEF, else 5), `b-r ~ b+r`. Shown when b != 0 and r > 0, also for a scrolled value outside it. Client-only: the base comes from the client's own Character.wz.
- Source and addresses: `tools/equip-range-tooltip/` (build.cmd). Install by copying `equip-range-tooltip.dll` into the client's `edits\`.
## Item tooltip market price (price-tooltip.dll, 2026-12-18)
- Every tradeable item's tooltip ends with its estimated market price band, e.g. `MARKET PRICE : 50k-100k` (equips, a line after the hammer line) or `Market price: 1m-1.5m` (use/setup/etc, last line of the description). Cash, quest and untradeable items show none.
- Server `server.bot.shop.PriceTooltip`: BotWorth's clean low..high per id, opcode 0x7FFD; the whole table on login, then only entries whose text changed, every 5 minutes. The client keeps it in memory: a hover is one hash lookup.
- The equips a player holds are priced per copy (rolls, scrolls, luck: BotWorth.unit of the instance), opcode 0x7FFC, keyed by an FNV-1a hash of id, slots, scrolls used and the 15 stats; the server rescans every second (at once on login, on its own thread) and resends only when the set changed. Other copies (shops, trades) show the clean band.
- Source and addresses: `tools/price-tooltip/` (build.cmd). Install by copying `price-tooltip.dll` into the client's `edits\`.
