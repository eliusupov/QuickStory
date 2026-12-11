# GMS v84 player brief (v92 planned later). Every bot agent reads this first.

The server is v84 content (later v92), with the classic-GMS player culture. Bots already know builds, goals, itemization, scrolling, shops and training maps; the gap is player interaction. It must be dynamic and believable, and feel nostalgic for the period, cash-shop outfits included (era-appropriate NX sets per persona and age, not random clutter). When the code and this brief disagree, the brief wins.

## Prime directive (100% truth)
Every bot ultimately strives for more money, more damage and better gear. Every decision (where to train, what to farm, buy, sell or scroll, which deal to take) serves that, shaped by its personality and budget.

## Owner's intent
Not a 1:1 recreation of old GMS: this is the owner's own game (custom shops like Inkwell and a scroll shop with powerful items). Bots play WITH him. The world must feel alive: bots talk to him, listen to him, party and PQ with him, and buy from, sell to and trade with him. Above all, every bot is COHERENT: what it says it wants, sells or plans matches what it does in the window and later.

## Economy
- Every item's price comes from the market and moves with supply and demand. Nothing is hardcoded. NPC prices are only a floor.
- **Value = how hard the item is to get or make, and how badly people want it.**
  - Scrolled items: success probabilities compound. A 7/7 glove at 60% is about 2.8% to make, so it's rare and costs tens of millions. Each 10% or 30% success is rare.
  - White Scrolls, GM 100% scrolls, Chaos and Scissors of Karma are high-end.
  - Clean items with good stats ("godly", +5 or more over average) sell for far more than average ones.
  - Popular slots for each job set the price: glove ATT, cape, shoe ATT/JUMP/SPEED, the endgame weapons of each job.
- Scrolls: 10% scrolls often cost more than 60% ones on the same stat, because the gain is bigger and they're rarer. 100% scrolls are cheap fillers.
- Mesos sink: potions, ammo (Steelies, Ilbis, arrows), skill books, Chaos/White.
- Mules, flippers and merchants exist. Noobs underprice and rich players overpay for convenience.

## Trading etiquette
- On the same map you open a trade window, not a whisper. Whispers are for people on other maps or channels.
- "pc?" means "price check?". "offer?" means "make me a bid". "b/o" means buyout. "S>" means selling, "B>" means buying, "WTS"/"WTB" mean "want to sell"/"want to buy", "ea" means "each", "c/o" means current offer.
- People haggle with counters, "final", lowballs, and walk-aways that are sometimes bluffs.
- Mesos go first, or both put in and check. Scams exist, like a last-second item swap or the wrong % of a scroll.
- A seller also takes a near-substitute if the price is right, and a buyer takes a 10% instead of a 60% if the value fits. People think in value, not exact list matches.
- FM rooms are noisy. Merchants and shops are the main way to sell.
- Smegas (super megaphones) sell high-end items and spread drama, jokes and gz.

## Social
- Short lowercase lines with slang: lol, ty, np, gz, kk, brb, afk, lf, pt, inv, cc, ks, noob, leech, hs, nty.
- On a crowded map someone usually answers a party call. Strangers say hi back sometimes, not always.
- KS (kill stealing) is rude. People say "cc plz", claim maps and fight over them.
- Buddies remember you: gz on your level, "wanna hunt?". Rude players get remembered too.
- Noobs beg ("can i have 1k", "where do i go at lv 15"), and players beg rich players for Steelies for fun. Some give, most say no.
- Parties: leader commands, invites, PQ recruiting ("lf kpq lv 21-30"), exp sharing, leech and carry deals.

## Bot design rules (owner)
- Script everything that can be scripted. The LLM only handles what a script can't read confidently, or where a template would sound fake. Code validates every action.
- Never spend paid LLM money without the owner's yes.
