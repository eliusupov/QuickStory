# Owner asks, 2026-12-14 (night session)

- [x] Rare items (no shop, craft or drop; 63 of the gachapon pool) never go to an NPC: only stalls and trades. Live (ce3e4cf1e).
- [x] Steady bot stream: cap 4000 living characters, 100 new a day spread over the day, mostly new accounts.
- [x] Bots quit for good after ~40 days on average (exponential, no wave); top 2% (no-lifers) never quit.
- [x] Bots sometimes take 1-5 days off (no-lifers too), then come back.
- [x] No-lifers may open a new character too ("go crazy" on it).
- [x] 4th channel in config (needs a restart).
- [ ] HPQ lobby on channel 1 filled with 10-20 bots like KPQ: comes from the young-bot stream; check after it runs.
- [x] Branch sweep: all our branches were fully merged; deleted local fix/2026-12-10 and origin boss-spawn, codex/portal-drift, initial-features. Upstream (P0nk) quest 21010 fix not taken: WZ has no reward data to confirm it.
- [x] More town-idle bots open minigames: OPEN_PCT 15 -> 35, ROOMS_PER_MAP 2 -> 4 (rooms only while a real player is on the map).
- [x] Fame asks already exist: ~46% of bot rooms are "fame me"/"f4f"/"defame me" rooms; they rise with the open chance above.
- [ ] Laptop client crash report at 01:25 (Xpower, FM room 910000012): offered to look.
- [x] Weapon choice: any weapon type of his branch, by damage a second (mastery, speed, booster). Maple claws/staffs/spears now chosen when better.
- [x] Fixed tests that failed on master: ring slots (real bug), shop visit sent out of FM rooms (real bug), stale claw and map-sweep expectations; scroll memo and rotation tests fixed after this session's changes. Flaky only under full-suite load: BotShopBoardSim wand, BotKpqLeadSim stage 1, BotScenariosA t15 / C t115, BotSellerAskSim (all pass alone).
- Built 51296e650 + minigames; none live until restart.
- [ ] Restart only on the owner's go (he is playing).
