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
- Built 51296e650 + minigames; none live until restart.
- [ ] Restart only on the owner's go (he is playing).
