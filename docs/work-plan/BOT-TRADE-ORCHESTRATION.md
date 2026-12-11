# Trade and market rebuild: orchestration

Sources: `BOT-MARKET-DESIGN.md` (M) and `BOT-TRADE-INTERACTION-DESIGN.md` (I). Their phases are merged here into one schedule with no file owned by two agents in the same wave.

## Owner decisions (defaults taken by the orchestrator; the owner may override)

1. Inkwell keeps selling Chaos (1m) and White (2.5m) scrolls; those prices are capped just under that.
2. Sniping a real player's obvious mispricing: yes, at most one bot, after 20-60 s.
3. Bots buy megaphones with NX: yes, rarely (merchant persona, real stock to sell).
4. Market-wide scam reputation: on, 30-day decay; the owner's accounts (19 and the GM account) are exempt.
5. Hired merchant: if it is not buyable for NX, merchant-persona bots get one at creation.
6. Agents: Sonnet (owner's global rule beats the repo's Opus line).
7. Stall bots may lower a listed price in shop chat if phase 0 proves relist works; otherwise prices are firm.
8. A buyer bot may put mesos in first after 20 s for players with no scam strike.
9. Bot-to-bot FM deals: a few pool lines in map chat only when a real player is on the map.
10. READ model stays qwen3-8b unless the eval shows a clear win.

## Rules for every agent

- Branch `fix/2026-12-10` in the main checkout; no worktrees, no branch switch, no stash or reset; commit only your own files by name.
- Own only the files listed for your phase. A needed change in another file: the smallest possible hunk, and say so in the report.
- Tests: only the classes listed for your phase plus the ones you add. No new sim unless listed. Maven lock is mandatory (see the brief).
- Few comments; no new config, flags or commands; DB changes only as new Liquibase changeSets; deletions only with literal absolute paths.
- Report in 6 lines.

## Schedule

| wave | agent | owns | source |
|---|---|---|---|
| 0 | Contracts | new `shop/BotWorth` (facade), `BotMarket` new defaults, `BotEvents` QUOTE/MARKET/DEAL kinds and SHOP_LOOK FULL, changeSet `bot_price`, new `life/BotShops` (enter/leave wrappers, no callers), `BotDealFsm`/`BotDealIntent`/`BotDealSay` types only, `BotHooks.onShopChat` stub, `BotVoice.Register`, the disabled characterization tests (one per live failure), the relist check and the hired-merchant NX check | M 11.2 phase 0 + I 14 phase 0 |
| 1 | 1A value | `BotWorth`, `BotValue`, `BotScrolled`, `BotItems`, `BotGear` (use value) | M 1A |
| 1 | 1B ledger | new `BotLedger`, `BotPrices`, `BotAdLog` | M 1B |
| 1 | 1C venues | `BotShops`, `BotStall`, `BotBrowse`, `BotWorld`, `BotWorldTown`, `BotLife`, `HiredMerchant`, `PlayerShop`, `OwlWarpHandler` | M 1C |
| 1 | 1D budget | new `BotBudget`, `BotPlan`, `BotSupply`, `BotShop`, `BotScrolls` | M 1D |
| 1 | I-A machine | `BotDealFsm` | I A |
| 1 | I-C reader | `BotDealIntent`, `BotTradeParse`, `trade-slang.tsv`, `deal-intents.tsv` | I C |
| 1 | I-D wording | `BotDealSay`, `deal-lines.tsv`, `BotVoice` | I D |
| 2 | 2A sellers + haggle walk | `BotAsk`, `BotMerchant`, `BotCraft`, `BotEcon`, `BotOrders`, `BotTrade` | M 2A + I B |
| 2 | I-E log and memory | `BotTalk`, `BotRelation`, `PlayerShop`/`HiredMerchant` chat hooks, `BOT-LOGS.md` | I E |
| 2 | 2B hired merchants and Owl | new `BotHired`, new `BotOwl`, `BotLook` | M 2B |
| 3 | I-F driver | `BotDeal`, `Trade.java` | I F |
| 3 | I-G router and crowd | `BotTradeChat`, `BotAdLog`, `BotHooks`, `BotBrain`; deletes `BotRequests` and `BotTradeText` after porting every intent they serve (party requests included) | I G |
| 4 | I-H shops and ads | `BotStall`, `BotBrowse`, `BotHangout`, `BotSpam` | I H |
| 4 | Eval and economy | `BotTradeEval*`, `BotMarketSimTest`, `BotEconomyWeekSimTest`, the section 7 SQL | I I + M 2C |
| 5 | Cleanup | dead code of M 11.1, `BOT-FEATURES-AND-RULES.md`, `BOT-LOGS.md` | M phase 3 |
| join | orchestrator | full bot suite once, jar, owner told before restart, one live hour against M section 7 | |

## Open work, by priority (orchestrator's list; update as items close)

**P1 - bug fixes in flight (finish, commit, no new scope)**
- [ ] Map coverage: Line 3 unban, even fill of every in-band map (draw weights), real TRAIN_PICK pool size, NO_MAPS audit, hidden streets
- [ ] Trainers with zero kills (pillar-top bot on 221024300) + general no-kill re-plan
- [x] Party bot (5efbdacdd): farm/follow/stay/go requests act for real; no rope idling; portals not warps; no pet-trailing in town
- [ ] KPQ Pirate gets no home platform
- [ ] LLM on Muse Ember: per-feature caps (TRADE/DIRECT $0.50, AMBIENT $0 scripted, eval $0.05), test guard, prompt caching, hourly [llm] line
- [ ] Trade-chat stopgap (last patch before the rebuild): buyer places agreed mesos, final means final, same-channel replies
- [ ] Trade eval baseline (compiles; real-LLM run inside the eval cap)

**P2 - checkpoint deploy (after P1)**
- [ ] Full bot suite once; build jar; tell the owner; restart (3 channels, permit + NX refund changeSet 189)
- [ ] 30-min live soak: bot_talk transcripts, TRAIN_PICK spread, FARM per trainer, STUCK rate, [llm] spend; findings go to P3 or P4

**P3 - trade and market rebuild, cut to the minimum that fixes what the owner hits (owner: minimal work, speed matters)**
- [x] Wave 0 (1 agent; a1c48e523): contracts + one failing test per owner-reported failure (Pianiajia, bSenpai, "show spear", "pm me", final price, 3.8m gloves, boots-att scroll variant: a want without % accepts any variant, counter at the variant's ledger/prior value)
- [x] Wave 1 (5 agents; value a8ab97d95/340b91c7a, ledger 63f61e29d, machine aa4235d52, reader 970700fdc, wording 74a593b84): 1A value (scrolled/godly/clean, NPC-anchored caps; scroll variants blend ledger price with the rarity/drop prior, never a hard-coded % ranking); 1B ledger (BotLedger, bot_price, clearing price; no trend/index); I-A machine + I-B haggle walk; I-C reader (unspecified spec = any); I-D wording
- [ ] Wave 2 (2 agents): I-F driver (BotDeal, Trade; offered substitute judged by BotPlan.judge/BotWorth, counter at its value or decline naming the want); I-G router (BotTradeChat, BotAdLog, BotHooks; delete BotRequests/BotTradeText after porting party intents)
- [ ] Wave 3 (2 agents): 1D budget (bots can afford to buy); I-H stall/browse/ads talk
- [ ] Each wave: orchestrator review; tests = the failure tests + each agent's own unit test only. Join: full suite once, eval, jar, owner told, restart, 30-min soak
- Deferred to P4 (not needed for the owner's failures): ledger trend/index extras, hired-merchant and Owl bots, FM room spreading, week economy sim, dead-code cleanup

**P4 - after the rebuild**
- [ ] STUCK still 600-900 per 10 min: root causes
- [ ] Remaining LLM ideas from BOT-LLM-PLAYER-INTERACTION.md, each with a budget the owner approves first

**P5 - final cleanup (last step)**
- [ ] Delete every `target-*` build folder and temp test files; `git status` clean
- [ ] Remove the build-tmp worktree (`git worktree remove`), prune stale branches
- [ ] Merge `fix/2026-12-10` into master, push
