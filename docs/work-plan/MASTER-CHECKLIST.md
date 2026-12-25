# Master checklist (orchestrator). Tick only after review plus a passing test.

**Owner priority (now):** trading in every form comes FIRST:
- bots buying and selling, with each other and with the owner;
- farming and scrolling for trade, merching;
- market prices and item availability.
That is sections B and H1-H4. Everything else follows.

**Speed is the priority everywhere:** server CPU, test time, agent turnaround and LLM latency.

**Specs:** each feature is specced (/to-spec) before agents build it, and reviewed against its spec. Trade and market specs are BOT-MARKET-DESIGN.md, BOT-TRADE-INTERACTION-DESIGN.md, BOT-TRADE-SCENARIOS.md and GMS-2005-PLAYER-BRIEF.md.

**Owner, 2026-12-11: no more approvals; work without him.** The paid-LLM money rule still stands, and nothing is paid before 2026-12-15 PT.

## Finish plan (owner: timely, cost-conscious, full quality)
- **Owners (no new agents):**
  - trade lead: B, G5, G7, H3, H4, I1, I2 (no snipe), I9 clock, J6
  - LLM agent: C, I7, I9 recency, persona unify, embeddings, J4
  - farming agent: H1, H2, J2 hotspots
  - perf agent: P1-P3, then E3 STUCK
  - tests agent: P4
  - megaphones agent: G2, G2b
  - minigames agent: I8
  - social agent: D1, G1, G3, G4, I2 (party/yield), I3, I5, I6
  - builds agent: H5, perma-beginners, then I4
- **Agents:** build several features, then run only their own changed tests; commit compiling states early; specs in docs/work-plan/specs/.
- **Orchestrator:**
  - reviews each report against its spec, spot-reading key hunks;
  - sends each red back to its owner;
  - never re-does agent work.
- **Fable (owner-approved, sparingly):** a Fable low-effort agent only for the hardest planning or review questions; never for routine work.
- **Endgame, once all agents report:**
  1. one compile of HEAD;
  2. one fast full suite (P4) → a single regression agent fixes the list;
  3. build and deploy;
  4. raise ONLINE_MAX to the P3 number;
  5. 30-min soak (cache %, spread, STUCK, bot_talk);
  6. ping the owner to play;
  7. F cleanup and merge after his ok.

## A. Live server
- [x] 1 channel, all 2,300 bots online (500 logins a minute, full in about 5 min)
- [x] LLM key loaded by the launcher; local llama stopped
- [x] Deployed: chat/party fixes 9fb09164f, trade stopgap 6163c05ea, whisper hotfix 407fe92aa
- [ ] The [llm] hourly line shows cache >= 90%; check after each deploy

## B. Trade (lead agent)
- [ ] B1 BOT-TRADE-SCENARIOS.md: 60+ player-side scenarios seeded from LongBoi's bot_talk
- [ ] B2 each scenario as a scripted sim test with a stubbed LLM
- [x] B3 (365bb6ce2.., router ed37ccd00, I2 dc3976061, typing 746285c4a) W2 driver (BotDeal FSM), then the router committed (in the tree plus scratchpad w2g-router.patch)
- [ ] B4 W3 budgets, stalls, ads
- [ ] B5 rules hold:
  - same map: trade invite, not whisper
  - "offer for X" with an empty window = a bid, ask which %
  - offered items judged by value; a 10% vs 60% is accepted or countered
  - prices from the market for every item, no hardcoding
  - normal chat is never parsed as trade (BotNotTradeTest)
- [~] B7 (BotGoal; BotCoherentAdsSimTest) goal planner (owner): per-slot goals over ALL sources (NPC/Inkwell/scroll shop, drops→farm the map, craft, FM); cheapest path; substitutes when broke; goals change with level/money/market; one plan feeds ads, wants, farming and trade talk. No WTB for NPC-sold items.
- [~] B8 (2b281deda: storage at its fee, junk to the NPC, best permit 16/24 slots, no hired merchants; craft budget 75dc7ff7b) storage NPC for valuables to sell later (real fee path); personal store permits, basic and upgraded, character present; NO hired merchants (overrides decision 5)
- [x] B9 (T124-T127) fairness (owner): when a real player lowballs his own item (under Quote.low or ~60% of fair), most personas tell him and pay at least low; merchants sometimes point it out and otherwise pay his ask; an ask under 10% of fair is always questioned as a typo
- [~] B6 scenarios: 127 cataloged; A 33 green/9 disabled, B 51/8 disabled, C 49 green/6 disabled; workers SH/F1/F2 on the mechanisms; BotOutOfPots red
- [ ] B6 known reds fixed: BotPlayerAdSimTest snipe, BotDealTest.wrongItemNoMesos, BotTradeChatTest.fullDeal/genericPostAsksWhichOnes

## C. LLM and memory (LLM agent)
- [ ] C1 reasoning_effort medium (low on the fast path only if medium is over 3x latency); latency and tokens measured
- [ ] C2 memory audit: why it fails today
- [ ] C3 long-term per-bot memory in MySQL (changeSet), embedded, top-k into the volatile tail only; nothing deleted, old memories consolidated; patterns from ai-influencer
- [ ] C4 structured output plus one retry, few-shots from real transcripts, persona voice, 2005 slang, short lines
- [ ] C5 eval of 30 bot_talk lines, before vs after: intent accuracy, cache %
- [~] C1/C2/C3/C4/C5 landed 5cda893ce (reviewed); persona unify, trade LOW effort (TRADE_MS 8 s), Relaxer removed, I7 $1/day total cap with WARNs, uptime recency: 99f4c63ea 5c9fb2d0c b1226077d. Embeddings 587902640: int8 MiniLM on ONNX Runtime, 3.7 ms/embed, model in gitignored models/, hashed fallback; changeSet bot-memory-2; measure RAM in the E2 soak
- [ ] C7 scripted first: confident parsers/FSMs act with no LLM; the LLM tool call only for low-confidence or free-form lines, or where a template feels fake (owner): static tool defs in the cached prefix; code validates every call; parsers are fallback only; trade tools call the BotDeal driver API
- [ ] C6 budgets rechecked before 2026-12-15 PT, when the free period ends: ask the owner before spending changes

## D. Player interactions (done 9fb09164f / e0735c73d)
- [ ] D1 "where do I train" / "how do I get to X" answered from map knowledge (matrix row MISSING)
- [ ] D2 live check: hi, who wants party, invite, buddy, whisper, all answered (bot_talk)

## E. Verify and ship
- [~] E1 ran on d1ee65232: 3662 tests, 14 failures + 4 errors (log scratchpad/e1.log): BotResidentSim nlc warp, BotVoice surfaces, BotMapSweep 45-69 bands <90%, BotNoFreeLunch (BotCharity gainMeso), BotSoloFullSim no channel hop (1 channel now: test obsolete), BotStallSim price, BotZones corridor cap, BotKpqRun, BotSummon, BotDealSay G 5 lines, ScenariosA t21, BotTalkSim x3 (trade not closed), SoloChurn DB pool, BotMarketSim IIP init. FIXED: 548420c93, ce773e566 (charity mesos via trade, '1 sec' not a bid), b44610d03 (BotData fail-soft, Teleport hop, 1 channel), cfe00a3b0 (zones room vs hotspot crowd). Open: learned route penalties can give a knocked-off bot a 70-80 s detour live (watch in E5)
- [ ] E1 full suite once on the final tree (`./mvnw -o -q test -Dsurefire.excludedGroups=eval`, never empty: empty runs paid eval); real regressions fixed. Snapshot reds to triage: BotChatLeakSim, BotZones, BotPlayerAsksSim, BotTalkSim, BotEtiquette, BotFreshSim, BotTownTrainSim, BotTrainingSpread, BotHotspot, BotMapSweep, BotSoloFullSim, BotOutOfPotsSim, BotPlayerAdSim, BotShopVisitSim x2
- [ ] E2 build, deploy, 30-min soak: bot_talk quality, TRAIN_PICK spread, STUCK rate, [llm] spend and cache
- [ ] E3 STUCK rate (600-900 per 10 min) investigated
- [ ] E4 maps: BotRouteSweepTest/BotNavSweepTest re-run after the ride change

## L. Bot learning (owner: yes, except "move to another trade spot")
Cheap and explainable: each bot keeps outcome stats for its own choices (EWMA / bandit per choice, persisted, uptime clock) and prefers what worked. Physics and client timings never change; learning only shapes CHOICES.
- [ ] L1 training: real exp, mesos and loot per hour by map → better map picks over time (farming agent's map choice)
- [x] L2 (1444ae8b8, 00abcd078) L2 deals: which asks sold, how fast, and which bids got accepted → each bot learns its own pricing on top of the ledger (trade lead)
- [ ] L3 (pathing agent) movement: per-route success and time by nav edge → avoid edges that got it STUCK and prefer fast routes (perf agent, with E3)
- [ ] L4 fighting: kills per minute by target choice, position and skill use → better target and skill choice (client timings fixed)
- [ ] L5 skill grows with experience: new and noob bots make more mistakes; the mistake rate falls with playtime (ties to I3)
- [ ] L6 shared tips: good maps and deals spread through buddy circles (I5) as gossip, so the population learns too
- [~] L7 (1f27ae9bc: 20 bots took 20 distinct valid chains; stops from client-truth; Teleport; edge learning in bot_route_edge; Haste untested, turn rate not data-backed) pathing variety (owner): seeded per-bot route noise plus a persona style, k-shortest alternatives, varied jumps and drop-downs, class movement skills (Teleport etc., from WZ data); within client physics; spec specs/PATHING.md
- Out: changing trade locations because the FM is crowded

## P. Performance (owner: utmost performance, no quality loss; faster means more bots)
- [~] P1-P3 (4b7c22bce: real p95 tick log, dearest map first, get-first caches, one-lock inventory scans, Trixter STUCK fix about 27%; projected about 3,100 bots; c30c1b920 platformAt cache, ice-brake STUCK fix (60 bots on El Nath: 17-25 STUCK → 0); FM idle is already cheap in the sim; LOD plan in BOT-PERF.md, only phase 3 pays; fight/ agent running; live JFR: 2,300 bots = about 7.5 cores, 52 µs per bot-tick; d940fce62 movePlayer no map copy, 78593fc5f MonsterStats.copy/route key/drive locks, 5102e9848 fight path -22-24% via per-map mob/drop snapshots; shop/ live hotspots with the trade lead; re-measure live in E5) P1 profile the bot tick with JFR; hotspot table in BOT-PERF.md
- [ ] P2 top fixes landed with equivalence tests (same seed, same result); no client-derived behaviour changed
- [~] P4 (b281f89fd: fast run `./mvnw -o -q test` 2m21, full `-Dsurefire.excludedGroups=eval` 8m36; reuseForks dropped because static state leaks; eval guard -Dbot.eval sent to the LLM agent) fast tests: per-core forks, shared WZ setup per JVM, right-sized sims, @Tag("slow") for long sims; fast dev run plus full run documented in WORKFLOW.md; no coverage lost
- [ ] P3 3,000 bots online at p95 tick ≤ 16 ms on 1 channel; then raise ONLINE_MAX

## F. Cleanup (last)
- [ ] delete target-* folders, temp files and scratchpad patches; git status clean
- [ ] remove the build-tmp worktree, prune branches, merge fix/2026-12-10 into master, push

## H. Living economy
- [~] H1/H2/J2/L1 (a4ada33fc, 8fad19e14: exp+drop worth by persona, boss camps, hotspots with the top 20% holding 51-62% and 95-99% coverage, learned rates, blind-map guard; E1 must re-run BotSolo/Spread/Zones/churn) market-driven farming: map worth = exp + the ledger value of drops/hour (by persona); farm goals for valuable or needed drops; caps keep the spread; prices fall as supply rises
- [ ] H2 boss farming: field bosses (Mushmom, Zombie Mushmom...) camped near respawn by bots strong enough, for lucrative drops (Ilbis); one camper per boss; loot sold or used to upgrade
- [ ] H3 reinvest: profits flow into upgrades (gear, scrolls) via the goal planner (B7)
- [~] H4 (0c5b0b3f2, c64534fbd: hammer/clean slate/karma on real handlers) H4 scrolling business live (crafters buy, scroll and sell; keep upgrades), plus Vicious' Hammer 5570000 (+1 slot, max 2), Clean Slate 2049000-3 (restore a slot) and Scissors of Karma 5520000/5520001 (make tradeable), all with earned NX/mesos and valued by production cost
- [~] H5 (+ perma-beginners about 1%, c8aa8ddf8; accuracy guard for lv20+ beginners sent to the farming agent) build variants (a175941bc: dexless/standard sin and bandit, low-DEX/dexless warrior, lukless mage, pure-DEX archer, pure pirate; roster 3,000 characters, created at next start; online 2,300 until P3). Perma-beginners: about 1%, never advance (owner yes). Islanders: NO. Joke builds: not built. Was: researched and live (dexless/normal sin, LUKless/normal mage, perma-beginners, pure-DEX archers, ...) in BOT-BUILD-VARIANTS.md; roster raised toward 3,000 within tick headroom

## G. Owner-approved player-interaction additions (after B/C land)
- [~] G1/G3/G4/I2/I3/I5/I6/D1 social life f9622576b 3821378ae (+ KS hook); follow-up cf59c00ff: bot-led circle parties (BotCircleParty), item gifts through BotDeal (live window handshake to check in E2)
- [ ] G1 buddies remember you: bots you met whisper later, say gz on your level, ask to hunt (built on C3 memory)
- [~] G2 megaphones (dadd3c8de, reviewed; final suite pending): for fun (gz, drama, jokes) and for selling high-end items (godly, 7/7 or 9/9 60%, 10%/30% successes, GM/white scrolled); scripted, LLM only to answer the player
- [~] G2b (dadd3c8de: Megaphone, Super, Item, Triple; Heart/Skull/Cheap have no v84 commodity or handler) all megaphone types the v84 data has (map megaphone, super megaphone, item megaphone showing the item, and others like triple or heart/skull if present), bought legitimately and used by persona and purpose
- [ ] G7 inventory management: keep, NPC or store by value and plan; bag never jammed; storage for later sales and gear (B8)
- [ ] G3 map/KS etiquette (no "cc", owner): map claims, KS drama, sharing a map
- [ ] G4 begging both ways: noob bots ask for help, mesos or directions; the player can beg bots (e.g. for Steelies) and some give, by persona
- [ ] G5 scrolled/godly value from rarity and production cost (scroll prices / success-path probability) → sent to the trade lead
- [ ] G6 cash-shop outfits: believable, nostalgic NX looks per persona/age/wealth (audit what bots wear now, fix clutter); the outfit is part of how the bot feels real
- Later (not now): more PQs (LPQ, OPQ, PPQ, LMPQ), boss runs (Zakum, Papulatus)
- Not wanted: guild recruiting, weddings (minigames are now wanted, see I8; fame is given by the I6 reputation)

## I. Owner-approved world angles
- [ ] I1 inflation guard: track total mesos hourly; when the supply grows too fast, bots lean harder on real sinks (scroll gambling, potions, megas, fees, NX-shop costs); money is never deleted
- [ ] I2 real players first: bots never snipe the owner's deals instantly, yield a boss/map to him, and a full bot party asked "open to party?" kicks a bot and invites him
- [ ] I3 human imperfection: some deaths, failed scrolls, bad deals, rage lines, typos; by persona and rare. Emotional moments (a 30%/70% boom on a valuable item, a 10% success, a rare drop, a level-up, a death): the bot reacts aloud. A real player in earshot gets an LLM line, in persona and with the item's value; with nobody there, a scripted line or nothing; a rare smega for big moments (LLM only if a real player is online, capped per day)
- [~] I4 (11593675e: persona-paced brb/gtg breaks of 3-45 min, lines only when a real player is in the map) online rhythm: bots take short "gtg/brb/back" breaks while most stay online. The server is up only a few hours a day or week, so all state persists and nothing assumes 24/7 uptime
- [ ] I5 bot friendships: bot buddy circles that party and chat together, visible to the player
- [ ] I6 the owner's reputation spreads bot-to-bot (deals, help, KS); strangers may have heard of him
- [ ] I7 LLM cost guard: hard daily cap plus an [llm] alert; any paid spend after 2026-12-15 PT needs the owner's yes
- [~] I8 (4864ad885: Omok/Cards AI, fame rules, rooms only near real players, none in the FM (v84 forbids); sets from Casey; Casey sets 89bd4f8c3 (BotSet: cheapest recipe, budget hold, real NPC script path); check the answerTie line in E1) minigame boards: some bots open Omok/Match Card rooms titled like "fame me"/"defame me", and play casually
- [ ] I9 clocks run on server uptime, not the wall clock: price decay, scam/reputation decay, memory recency and cooldowns count hours the server was up, because it's off most of the week
- [ ] I10 several real players (owner plus friends): "real players first", memory and reputation apply to each one

## J. Orchestrator review: owner choices (answers recorded here)
- J1 world between sessions: **FROZEN**. It resumes exactly where it stopped (pairs with I9 uptime clocks)
- J2 crowd shape: **HOTSPOTS**. Popular maps, towns and the FM busy; every map still visited. Owner 2026-12-11: caps are back, one bot per 8 standing mobs; a hotspot fills first but never past its room. World 0 on 2 channels
- J3 roster: **3,000 ONLINE AT ONCE**. Needs tick-performance work so 1 channel holds it without lag (H5 agent measures; perf fixes before the raise)
- J4 trade replies: **LOW thinking plus human typing time** (about 3-5 s); chat stays medium
- J5 memory embeddings: **small local model inside the server JVM**, loaded only while the server runs, so RAM is freed when it stops (owner: yes, best quality for least resources)
- J6 scammer bots: **NEVER** scam real players
- J7 smegas: **MEDIUM**, about 1 a minute world-wide
- J8 minigames: **signs plus real Omok/Match Card play** with the player
- J9: decided (owner: "work without me"): CLAUDE.md now says Sonnet agents and lists this checklist
- J10: decided, monitor first (the [econ] hourly line); act only if inflation shows
