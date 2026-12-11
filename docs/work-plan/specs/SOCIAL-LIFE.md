# SOCIAL-LIFE spec (G1 G3 G4 I2 I3 I5 I6 D1)

Rules for all: every rule applies to every real player (owner and friends). Scripted first. LLM only in I3, only when a real player is on the map, at most 1 call per moment, `Prio.DIRECT`, so inside the existing DIRECT budget and breaker. Bots never create items; they give only what they own. Bots never scam. Code lives in `server/bot/life/` (new files) with one-line hooks. Tests need no network and no DB.

Entry points: `BotSocialLife.start()` (20 s sweep on the timer), `BotSocialLife.heard(speaker, text, chat, named)` (player chat; true = taken), `BotSocialLife.levelUp(p)`, `BotSocialLife.event(c, kind, a, b, c2, d)` (bot event), `BotRep.spread(...)` (from `BotRelation.note`).

## G1 buddies remember you (`BotSocialLife`)
- A bot with a `bot_player` row for the player (known, not a scammer) may whisper him now and then: from memory (PARTY: "wanna hunt?" with his map; DEAL: "got more stuff?"; LEVEL/MET: "long time").
- AC1 at most one such whisper per player per 15 min, per bot-player pair per 2 h; chance weighted by persona `social` (+friend, +party memory); a bot that is busy, in a PQ or in a trade is skipped.
- AC2 a level-up of the player: known bots NOT on his screen whisper "gz" (BotReact already covers bots on screen); at most 2 per level, milestone levels (multiple of 10) always, others 1 in 3, by `social`.
- AC3 nothing for a scammer, nobody when no real player is online. No LLM.

## G3 etiquette (`BotSocialLife`)
- AC1 crowded map (bots on it >= `BotZones.capOf`) with a real player on it: one bot (grinder/joker/vet types first) says "cc plz" style lines, per map once per 10 min.
- AC2 KS drama: the line a robbed bot says is persona flavoured and escalates with how often he did it (`ksLine`); the KS is remembered (BotRelation KS note, existing).
- AC3 never KS a real player: EXISTING (`BotTarget.farmable` skips mobs damaged by anyone outside own party; `BotEngage` emits KS). Not changed.

## G4 begging both ways (`BotSocialLife`, `BotCharity`)
- AC1 noob bots (level <= 20) on a real player's screen sometimes ask him for mesos, a map ("where do i go at lv N") or directions; per player 1 per 20 min, per bot 2 h.
- AC2 a player asks a bot in map chat or whisper for mesos ("1k plz", "can i have 5k"): `BotCharity` decides by `generous`, relation score and amount. A scammer or a stranger asking for a lot gets no. Gives drop real mesos the bot owns (10..50000, `MesoDropHandler` path), never more than 10% of his mesos, per pair 1 per 30 min. No free item creation. Item begs ("steelies") stay with the trade driver (`BotDeal` ASK_GIFT, its gift caps).
- AC3 a no is a short persona line; a yes says one line and drops.

## I2 real players first (`BotPartyYield`)
- AC1 a real player says "open to party?" / "can i join" / "any room" to a bot of a full (6) bot-only party: the lowest-tie member (lowest relation, never the leader, never one with a real friend) leaves the party with a graceful line, and the leader invites the player.
- AC2 a party of fewer than 6 only invites. A party with a real member is untouched.
- AC3 field boss or map: a bot camping a boss on the map where a real player arrives or asks ("can i have this boss", "boss?") yields: says "go ahead" and walks off (`BotPartyYield.yieldTo`, flag read by the camp code through `BotPartyYield.yielding`).

## I3 emotional moments (`BotMoment`)
- Moments: scroll boom on a valuable item, a 10% success, a rare drop (equip pick-up with high value), a level-up, a death.
- AC1 real player on the same map and on screen: ONE LLM line (DIRECT, effort via `ask`, max tokens 60), persona voice, item name and fair value (read-only `BotWorth.quote`) in the prompt; the line passes `BotVoice.rejects`, else a scripted line.
- AC2 nobody in earshot: scripted line or silence (cooldown 5 min per bot, chance by persona). Never an LLM call.
- AC3 LLM budget spent or model off: scripted line. At most one call per moment, one per bot per 5 min, one per map per minute.

## I5 bot friendships (`BotCircles`)
- AC1 stable circles of 3-5 bots: seeded from persona type, level band and the map history key (same id hash always gives the same circle), computed with no state.
- AC2 two or more circle members on one map with a real player on screen chat to each other from a scripted pool (rare, per circle 6 min). Real shared parties are NOT formed (a bot-led party stalls its members through `Bot.leader()`); only the chat is visible.

## I6 reputation (`BotRep`)
- AC1 a deed (fair deal, gift, help, KS, lowball, scam) noted for a bot is told to up to 4 other bots (witnesses on the map first): each gets a FACT memory "heard ..." (importance 3) and an in-RAM entry.
- AC2 weight halves every 7 days; below 0.3 it is gone. Strangers (no relation) on his screen may say "ur that guy who ..." once per pair per 6 h, rare (8% per sweep).
- AC3 scripted only. Deeds are about real players only.

## D1 where do I train / how do I get to X (`BotGuide`)
- AC1 "where do i train at 30", "best place to level" -> up to 2 real map names, trainable (`BotZones.trainable`), fitting (`BotZones.fits`), reachable from his map, nearest mean mob level to his level.
- AC2 "how do i get to perion" -> the map names of the route (`BotTravelMap.route`), at most 4 steps, boat/NPC noted.
- AC3 0 LLM calls. A line the rules cannot read (no level, no map found) is left to the normal brain.
- AC4 the nearest bot on screen (or the named one) answers, in persona; a shy bot may not know ("idk sry").

## Sim (`BotSocialSimTest`)
One scripted player meets bots through: a known bot whispers, he levels (gz), a crowd says cc plz, he begs 1k, a noob begs him, he asks to join a full party, a scroll booms in earshot (one LLM stub call), a stranger has heard of him, he asks where to train and how to reach a town.
