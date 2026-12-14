# Scroll dials plan (owner, 2026-12-14) — NOT BUILT, waits for the owner's go

Owner: "Everyone loves scrolling. Some people do it more, some less." No fixed styles ("dark and chaos on
everything" is rejected as not dynamic). Styles must come out of the bot's own numbers, the item, his money
and the scrolls on offer: 10% on cheap bases until one lands, 30% twice in a row, 60% as the safe gamble,
white scrolls on good items, dark scrolls only where the loss is bearable.

Part 1 of the gearing plan (GEARING-PLAN-2026-12-14.md) is already in the tree: defense counts zero,
money-scaled worth, savvy 25/65/10, looks for bare slots, cheapskates (10%), starter outfit by the chooser,
one-time re-dress. This plan is the scroll half. One agent, `gp-sonnet-high`, no parallel maven.

## Design: two dials, one formula

Two numbers per bot, fixed from his id, continuous (no two bots alike). New record in `BotGear`, replacing
the flags of `enum Play` (BotGear.java, top of file):

- `nerve` 0..1. His `BotLife.type` sets the range so one person stays coherent: CAREFUL 0..0.5,
  LAZY 0.25..0.75, AGGRESSIVE 0.5..1; position inside the range from a hash of his id (new multiplier, not
  the savvy or cheapskate one). No-lifers are not special here.
  - Felt chance of a scroll: `felt = p ^ (1.4 - 0.8 * nerve)`. A 100% stays 100%. Bold: 10% feels like 25%.
    Careful: 60% feels like 49%.
  - Loss weight: `lossW = 2 - 1.5 * nerve` (careful: a loss hurts twice; bold: half).
- `love` 0..1 from another hash of his id.
  - Gain weight: `gainW = 0.7 + 0.8 * love`.
  - Stake: the mesos one scroll session may spend = `(0.2 + 0.6 * love) x (mesos - BotPlan.reserve)`.

One value for any scroll `s` on worn piece `p` (replaces the `ev` / `plain` lines in `BotScrolls.plan`,
BotScrolls.java ~line 80-95):

```
felt value = felt(s) * gainW * means * worth(now, after)          // as today, with felt chance
           - price(s)                                              // see "price" below
           - (1 - felt(s)) * lossW * loss
loss       = s.cursed/100 * p.value()                              // the item, if it can blow up
           + (white used ? 0 : min(slotWorth, p.value()))          // the slot, never more than the item
```

`means` stays as it is (his money against MESOS_PER_FULL_DAMAGE). `slotWorth` stays as computed today.
A white scroll is chosen when `felt value with white - white price > felt value without`, for everyone
(delete `Play.white` and `WHITE_MIN_LEVEL`: a cheap item never justifies a white scroll by the numbers).

Chaos (today `chaosFor`, BotScrolls.java ~line 141): same formula with a made-up gain: success moves the
attack stat by `+a` or `-a` equally often, `a = max(1, chaosRange / 2)`.
`felt value = felt(p) * (0.5 * gainW * worth(+a) - 0.5 * lossW * |worth(-a)|) - price`. Positive only for
high nerve. Keep the existing guards (weapon / glove only, attack > 0, owned stock only). Delete
`dumpChaos`, `waryChaos`, `minSuccess`, `cursed` flags and the dead `chaosWorse` plumbing (both callers
pass `Set.of()`).

Nothing else is a style. The mean bot (nerve 0.5, love 0.5 → exponent 1, lossW 1.25, gainW 1.1) plans
almost as today.

## Holes found, and the simplest cover for each

1. **A bot blows up his only weapon and cannot kill anything (soft lock).** A scroll with `cursed > 0`
   on slot -11 is allowed only when he holds another weapon he can wear in his bag, or
   `mesos left after the scroll >= cheapest price of a weapon he can wear` (`BotGoal.cheapest` /
   `BotGoal.shopEquips`). Other slots need no guard.
2. **"10% on ten bases" cannot happen today.** `BotGear.best` (BotGear.java, `removeIf` right under
   `Map<Integer, Piece> out = best(..., true)`) drops any bought piece not *better as it is* than the worn
   one, and the own-bag pass compares as-is too, so a clean copy never replaces a failed one. Fix in
   `pick()`: on an as-is tie (both `better(a,b)` and `better(b,a)` false) the piece with more open slots
   wins; and the `removeIf` keeps a piece whose as-is score ties the worn one when it has more open slots.
   The failed base is then sold by the existing outgrown-gear path. The worth-against-price test already
   bounds it: nobody rebuys a dear base for one slot.
3. **Losing without end.** Bold bots lose on average, by design. Bound: the stake above; `BotPlan.reserve`
   (potions) is never touched; `Market.mesos` (BotScrolls.plan(Character...), last method of the file) is
   `min(stake, spendable)`.
4. **Use / keep / sell disagree.** `BotValue.fate` (BotValue.java ~line 624) says USE for any scroll that
   fits a worn item, so useless ones (INT helmet scroll on a thief, defense scrolls) are kept forever. New
   rule there: a 204xxxx scroll is USE only when `BotPlan.scrollSteps(c, id, marketPrice) > 0` (make it
   package-visible; it is memoised per bot already), else it falls through to the normal KEEP (stall) /
   SELL rules. Chaos and white scrolls: USE when the plan uses them, else KEEP.
5. **Owned rare scrolls cost nothing in the plan.** `Market.price` comes from `BotPlan.scrollPrices()`
   (NPC shops only), so an owned 10% / 30% has price 0 and is always used. In `scrollPrices()` add, for
   scrolls with no shop price that he owns, `BotWorth.quote(item, null).low()` when its basis is TRADES,
   else `BotValue.value(id)`. Then a careful bot's 10% scroll is worth more sold than used, and he sells it.
6. **Buy then sell back (thrash).** After a success the item is worth more and the same scroll may now be
   a sell. Hysteresis in the fate rule only: an owned scroll's price counts at `KEEP_SHARE = 0.7` of market
   when deciding USE, full price when deciding to buy.
7. **Scrolling what he replaces next level.** Multiply the gain by `min(1, hours / BotGear.HALF_HOURS)`
   where `hours = BotPace.hoursTo(c, next)` and `next` = the lowest level above his at which a shop piece
   for that slot unlocks (`BotGear.cands(line)`, cached per line; none → factor 1; infinite hours → 1).
   Careless bots (`BotGear.savvy`) skip the factor: that is their mistake.
8. **Scrolls rank after gear in his wants.** BotPlan.java ~line 661 gives scroll wants `gainPerMeso = 0`
   ("ponytail: scroll gain unmeasured"). Have `BotScrolls.plan` return the felt value per step (add a field
   to `Step`), and pass `felt value / price` there, so a scroll competes with gear for his mesos.
9. **Overpaying for scrolls.** Already capped: `useLimit` (BotPlan.java ~line 379) limits by `hi` and the
   shop price. Do not change.
10. **Defense-only scrolls** have zero gain under the scorer: never used, sold by rule 4. Nothing to add.
11. **Speed / jump / HP scrolls** are not in the score. Left out on purpose; they are sold. Say so in the doc.
12. **Gachapon.** It costs NX, not mesos (`BotLook.ticket`). Only the rate changes: in `BotErrand.begin`
    (BotErrand.java ~line 51) `GACHA_PCT * (0.5 + 1.5 * nerve)`, rounded.
13. **`BotGear.lift`** (what open slots are expected to add when judging a purchase) stays on the plain
    shop scroll and real odds. Do not feed felt chance into it: it would make every bot's shopping drift.
14. **CPU.** Same loops as today, run only at a shop visit and inside the existing memo
    (`BotPlan.scrollSteps`, fingerprint `fp`). The dials are pure functions of the id: no new state, nothing
    per tick. Put the dials in the fingerprint in place of `BotGear.play(id)`.

## Steps for the agent

Read first: `BotScrolls.java` (whole, 189 lines), `BotGear.java` (`enum Play`, `savvy`, `cheapskate`,
`pick`, `best`, `lift`, `scrollFor`), `BotPlan.java` lines 355-385, 505-600, 634-665,
`BotValue.fate` + `fitsWorn`, `BotShop.scroll` (~line 795), `BotErrand.begin`,
`ScrollHandler` + `ItemInformationProvider.scrollEquipWithId` (server truth: success, cursed, white).

1. `BotGear`: `record Dials(double nerve, double love)` with `felt(p)`, `lossW()`, `gainW()`, `stake(long)`
   and `static Dials dials(int id)`. Keep the name `Play` out of new code; delete `enum Play`, `play(id)`,
   `WHITE_MIN_LEVEL`. For tests, three named constants: `Dials.CAREFUL (0.25, 0.5)`, `Dials.MID (0.5, 0.5)`,
   `Dials.BOLD (0.9, 0.9)`.
2. `BotScrolls.plan` / `usable` / `chaosFor`: the formula above; holes 1, 3, 7; `Step` gains `value`.
3. `BotGear.pick` + `best`: hole 2.
4. `BotPlan`: holes 5, 8, the fingerprint; `BotValue.fate`: holes 4, 6; `BotErrand.begin`: hole 12;
   `BotShop.scroll`: pass the dials.
5. Tests. Update the ones that assert the old flags (`BotGearTest` scroll cases, `BotFmSimTest`,
   `BotPlanScrollMemoTest`): same scenario, new expectation, one line saying the owner replaced styles by
   dials. New `BotScrollDialsSimTest` (`@Tag("sim")`, `BotSim.initOnce()`, real Item.wz scrolls):
   - 1,000 ids, one cheap clean claw, a market with 100% / 60% / 10% / 30% / 70% scrolls: the first scroll
     chosen is not the same for everyone, and every one of the five is somebody's pick.
   - The same bots after three successes on that claw: fewer cursed picks than on the clean one; white
     scrolls appear only now.
   - A bold bot with one weapon, no spare and no money for another: no cursed scroll on it.
   - A bot whose 10% fails on a cheap base buys a clean copy; on a dear base he does not.
   - No plan spends more than the stake; potion reserve intact.
   - A thief holding an INT helmet scroll: fate is not USE.
   - Dials are stable for an id and spread over the whole range; mean bot's plan equals today's EV plan on
     a 100%-only market.
6. Run: `./mvnw -o test "-Dtest=server.bot.shop.**,server.bot.life.BotErrand*" -Dsurefire.excludedGroups=
   -Dsurefire.failIfNoSpecifiedTests=false`, then `BotMarketSimTest` on its own (project rule after any
   price / trade change).
7. Docs: a "## Scrolls: nerve and love" section in `docs/work-plan/BOT-FEATURES-AND-RULES.md`; tick this
   file's title to BUILT. Commit with explicit pathspecs. Never touch `docs/work-plan/BOT-TRADE-EVAL.md`.

## Rules for the agent

- No restart, no game client, DB SELECT-only (root/root, `cosmic`); no schema change is needed here.
- No new commands, flags or config keys. Few comments. No per-tick work.
- Numbers above (exponent range, weights, stake share, KEEP_SHARE) are behaviour constants, not client
  data: name them as constants with one line of why. Scroll odds, cursed chance and chaos range come from
  Item.wz / the server config as today.
- Never `git add -A`, stash or reset. Delete files only by literal absolute path.

## After deploy (owner's go)

Baseline from `bot_event` kind SCROLL (a = scroll id, b = item, c = 1 success / 0 fail / 2 destroyed):
share of picks per success %, per nerve third; destroyed weapons with no replacement must be zero.
