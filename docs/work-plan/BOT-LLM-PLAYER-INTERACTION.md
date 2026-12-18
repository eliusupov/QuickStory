# Bot LLM for player interaction (design, no code yet)

Scope: only what a REAL player sees and does with a bot. Bot-to-bot, farming, nav, fighting are out. Paths are under `src/main/java/server/bot/` unless noted. Read with `BOT-FEATURES-AND-RULES.md` (rules) and `trade-chat-plan.md` (trade chat).

Rule for every proposal: code decides what is possible; the LLM only (a) maps free text onto an existing action, or (b) words a line from facts the bot really has. It never creates an action, a price, an item, a map, a level or a promise the game cannot keep.

## 0. In progress elsewhere (build on it, do not duplicate)

- Direct requests said to a bot: give / trade / buy / sell ("give me X", "trade me", priced asks). Today in `shop/BotRequests.java` (regex, code decides, `NO[]` refusals) and `shop/BotTradeChat.java` + `BotTradeText.java` (LLM reads one of 11 moves, LLM words the reply, numbers from code, template fallback).
- Bots reacting to player FM ads (`S>` / `B>` lines): `shop/BotOrders.java`, `BotTradeChat.scan`, `BotTradeParse`.
- Treat both as the "trade lane". Proposals below hand trade-looking text to that lane and never parse it themselves.

## 1. Measured today (2026-12-10, local, free)

LM Studio `qwen3-8b` at localhost:1234 is up. Probes with `/no_think`, temperature 0.6:

- Short prompt (about 90 tokens in, 26 out): 0.4-0.7 s.
- A 1.1k-token system prompt (about what `BotBrainLlm.system` + `BotBrain.world` + inventory + notes costs): 2.4-2.9 s, even when the 1k static part came FIRST and only a short tail varied. No visible prefix-cache gain, so reordering the prompt is not a fix; shrinking it is.
- 4 simultaneous short calls: all finished at 2.9 s wall, i.e. no batching gain. Treat the model as one serial worker: roughly 100-150 short calls/min or 20-25 full-prompt calls/min. Other agents using the GPU would lower this. Re-measure with the `LLM` rows in `bot_event` (a = latency ms, c = usable) before sizing anything.
- Quality tell seen in the probe: asked "where do u train at lvl 30?" the model answered "ant tunnel 2, mesos 41200", reciting a stat nobody asked. The prompt forbids reciting stats; the 8B does it anyway. Every proposal that shows model text to a player needs a code-side validator, not just a prompt rule.

## 2. Inventory: what touches a real player, how it works, where it feels fake

| Capability | How it works today | Where it feels fake to a real player |
|---|---|---|
| Map chat to a bot | `BotHooks.onChat` (BotHooks.java:83). Named bot, else leader's bots, else the NEAREST bot within a screen (line 115) gets the line. LLM via `BotBrain.onChat`. Stranger persona prompt (`BotBrainLlm.system`, stranger=true). | Any line near a bot gets an answer, even "lol" or a line meant for a friend: no ignoring, no addressee check. Answer arrives right after inference (0.5-4 s, no typing time). One global thread (BotBrain.java:35). |
| Whisper / party / buddy / guild chat to a bot | Same path, `via` = channel; reply goes back in the same channel (`BotBrain.reply`). | Same as above. Guild chat reaches only bots whose leader is the speaker. |
| Failure text | Errors become chat: "Brain offline." (BotBrain.java:109), "I did not get that." (:119), "Something broke: ..." (:83), "cant path around here (no platform under me)" (:238), "cant get there from here (no route to ...)" (:254). | A bot saying "Brain offline." is the biggest tell in the whole system. |
| Conversation memory | `BotBrain.chat` = last 10 lines PER BOT, no speaker name (BotBrain.java:46, `remember`). `BotData.notes` = lessons the owner taught, per bot, persisted. | Talking to player A then B mixes both in one history. Nothing about a player survives a restart or 10 lines. Notes taught by the owner leak into strangers' prompts. |
| Deal memory | `BotDeal.MEM` (BotDeal.java:55): per bot x player `Memory(deals, mesos, lastPrice, gifted, buddy, party)`, in RAM only. Gives regulars a discount (`regularDiscount`). | Lost on restart. Never mentioned in chat ("u again, same price"). |
| Greetings / unprompted talk | `BotSocial` (brain/BotSocial.java): 4 intents (GREET 5%, COMMENT 2%, ASK_PARTY 2%, OFFER_TRADE 2%) with 4 canned lines each (:23); pair cooldown 30 min, 3 per player per 10 min, 2 h backoff when unanswered. Called from `BotWorld.social` once per second. | Rates and limits are sane. Lines are 16 fixed strings: the same "nice map" from many bots. No relation to what the player is doing or wearing. |
| Trade requests and haggle | See section 0. Window trades in `BotDeal`, whisper haggle in `BotTradeChat`. | In progress. Residual: numbers like "1m5" / "1.5 mil" / "half a mil" depend on the regex in `BotTradeText.mesosIn`; wording ignores the bot's stance and what he knows of the player. |
| Shops / stalls | Stall owners shout adverts every 60-240 s (`BotStall.shout` -> `BotHangout.advert`). Bots browse and buy from real shops at 2.5x weight (`BotBrowse.REAL_WEIGHT`). A sale only fires a smile emote (`BotMood.onEvent`). | Nobody says "ty" or "u sold it fast"; a player buying from a bot stall or selling to a bot gets silence. |
| FM chat spam | `BotSpam` styles from what the bot really sells/wants, parse-able by `BotOrders`. | Good; typos exist only in KPQ lobby spam. |
| Party invite | Auto-accepted from anyone, instantly, silently (`BotHooks.acceptPartyInvite`, BotHooks.java:67; called from `PartyOperationHandler`). Also triggers `shopper.restock`. | Real players do not accept 100% of the time, instantly, mid-shop-trip, without a word. |
| Buddy request | Auto-accepted in code (`BuddylistModifyHandler` ~157-163, mode 2 for bots). `BuddyMood` smile only. | Silent accept, no "hi", no decline. |
| Guild | Not handled (BOT-WORLD-PLAN: "Guilds: undecided"). | Invite goes unanswered. |
| Following / helping | Owner/leader commands via LLM actions (follow, stay, farm_here, go, go_to_map, leave, free, give_item, restock, remember). Strangers get orders honoured for 3 min (`BotBrain.ORDER_MS`). `BotStrangers`: shy on arrival, "go away" = avoid map 30 min. | Leader mode ("equals, terse") is good. Strangers' "come to my map" is obeyed with "k", which reads as servant-like. |
| Buffs / heals | `BotAlly`: automatic party buffs/heal/dispel/res, plus keyword asks ("hs", "heal", "bless me", "buff") via `BotAlly.ask`, queued to the next tick. No chat reply. | Player asks, the buff lands, the cleric says nothing. Free-form asks ("can u hb me", "need heals") not matched. |
| KPQ | Lobby spam bursts with typos (`BotKpqLobbySpam`); stage chat is code strings: "need N coupons", "N more", "pass is at ur feet" (BotKpq.java:345, 371); `couponReply` regex answers "how many" (BotKpq.java:505) before the LLM. | Only coupon topics are answered; "what do I do now / where do I stand / u have the pass?" goes to the generic LLM that knows nothing of the stage. |
| Questions ("where to train", "what job", "what lvl") | LLM stranger prompt with FACTS (level, job, map, HP, potions, doing, "You train at X"). | Only the bot's current map is known; no ranges of maps, no job-advance knowledge, and the model volunteers stats (see section 1). |
| KS / drops / loot | Bots keep off the platform a real player stands on (`BotTarget` :175); FFA drops taken only when the owner is off-screen; a real player's drops are his (`BotLoot` :86). | Completely silent. Real players say "ks", "mine!", "ty" (or nothing) in these moments. |
| Duels, begging, scams, banter | Nothing for duels. Begging "give me X" is in the trade lane. A request for mesos gets a random `NO[]` word. Scam attempts ("trade first", "i give u 10m") are not recognised unless they parse as an order. Banter = stranger prompt: insults get a reaction; `BotMood` emotes at 55% to-me / 12% around. | No scam wariness line, no "who are u", no jokes tied to what happened. |
| AFK reply | None. A bot on a shop trip, in KPQ, or in a trade answers chat like an idle one, except `BotDeal.busy` strings in the trade lane ("bossing, sec", "in pq, after"). | A bot mid-run should say "brb pots" or not answer. |
| Job advancement chat | None. `BotHangout.LINES` has a random "just got my 3rd job!!" unrelated to anything. | Nobody congratulates a player's level-up or job change, and bots never announce their real ones. |
| Faces | `BotMood` triggers face emotes from regex on chat and events, cooldown 30 s. | Fine. Keep. |

## 3. Guardrails shared by every proposal

1. Closed lists. Intent, action and reason are enums validated in code (as `BotBrainLlm.parse` does with `ACTIONS`). Anything else becomes "say".
2. Facts block, small. Only what this line needs (level/job, current map, what he sells/wants, relation row for this player). No whole inventory.
3. Output validators in code, like `BotTradeText.numbersOk`: (a) numbers only from the facts, and none at all unless asked; (b) item / map / mob / skill names only from the facts list; (c) no commitment words ("omw", "sending", "gimme a sec", "on it") unless that action was queued in the same turn; (d) no `bot|ai|assistant|language model` (exists, BotBrain.java:125); (e) no servant words (exists). A failed check falls back to the template pool, never to an error string.
4. Reason codes for refusals. Code returns `NO_BUSY_PQ`, `NO_LOW_POTS`, `NO_STRANGER`, `NO_FAR`, `NO_LEVEL_GAP`, `NO_BROKE`, `NO_CAP`; the model only phrases the reason in the bot's voice. It never decides yes/no.
5. Never any LLM in the money path: prices, accept/decline, items offered stay in `BotTrade` (as the trade plan says).

## 4. Proposals

Impact is what a real player sees. Effort: S under 1 day, M 1-3 days, L more.

### P1. Voice and delivery layer (no LLM): persona card, typos, human delay, no error leaks
- Today: replies are instant, clean, and sometimes a Java-sounding error. `BotKpqLobbySpam.typo` is the only typo code.
- Change: (a) a persona card derived with zero storage from traits the bot already has: `BotLife.Type` (LAZY/CAREFUL/AGGRESSIVE), `BotTrade.Trader` (GENEROUS/FAIR/GREEDY), cash `BotStyle` theme and zeal, gender, account id as seed. It fixes his habits: caps or lowercase, "lol" / "xD" / "^^" / "T_T" / ":D", "u r pls plz ty np kk brb", dropped vowels, how often he types a typo, how terse. (b) A post-processor in code applies those habits to ANY outgoing line (LLM or template), so the LLM can write plain text and consistency does not rely on the 8B. (c) Typing delay: 150-300 ms per char plus a 0.5-2 s think pause, minus the LLM time already spent; sometimes (persona, busy state) no reply at all. (d) Kill every error string: on failure say nothing, or a pool line ("?", "hm"), and log. Replace the two navigation strings (`goTo`) with "cant get there" style pool lines worded from the reason.
- Files: new `brain/BotVoice.java`; `brain/BotBrain.java` (`reply`, :83/:109/:119/:238/:254); `brain/BotSocial.java`; `life/BotKpqLobbySpam.java` (reuse its typo); `shop/BotRequests.java` `say` and `BotTradeChat.whisper` call the same filter.
- Impact: high (this is the whole "feels like a person" floor). Effort: S.
- Proof: unit test: same line through 20 bot ids gives at least 8 distinct surfaces and a fixed bot gives the same style twice; BotBrain with a stub LLM that throws sends zero chat packets.

### P2. LLM gateway: priority queue, deadline, short prompts, circuit breaker, per-player history
- Today: one FIFO thread for all 2300 bots (BotBrain.java:35), 60 s HTTP timeout, a message only replaced per bot, no queue cap, no per-player history. Under 5 chatting players a reply can wait 15 s and then land after the player left.
- Change: (a) `BotBrainLlm.ask` becomes a gateway with 3 priorities (reply to a player now, reaction/opener, background); max queue 8; a job older than 8 s for a reply (20 s for whisper) is dropped to the template or silence; at most one job per bot and per player in flight. (b) Prompt split by task: classify (about 150 tokens), line (about 200), full conversation (the current 1.1-1.5k, only for leader/party and for a stranger already 2+ turns deep). (c) History keyed by speaker id (last 6 lines each), not per bot; owner-taught notes only in leader mode. (d) Circuit breaker: 3 failures in 30 s turns T1/T2 off for 60 s (templates only). (e) `LLM` events already log latency: add queue-wait and tier to a/b.
- Files: `brain/BotBrainLlm.java` (gateway), `brain/BotBrain.java` (`POOL`, `chat`, `prompt`), `BotEvents.java` (LLM kind fields).
- Impact: medium alone, but the other proposals need it. Effort: M.
- Proof: stub server with 3 s latency, 10 whispers in 2 s: no reply is sent later than 8 s after its line, none for a stale line, queue never above 8; kill the stub: zero error strings in chat.

### P3. Persistent relationship memory per bot x player
- Today: `BotDeal.MEM` in RAM only; chat history per bot, 10 lines; `bot_data` has per-bot notes only.
- Change: table `bot_player` (bot_id, player_id, first_met, last_seen, times_met, deals, mesos, last_price, gifted, helped, was_helped, ks_by_him, ks_by_me, minutes_partied, mood -2..+2, nickname, summary<=200 chars). Rows written by code on real events (the MEM fields move here; BotDeal.MEM becomes a cache). The prompt gets one "You know him:" line (about 40 tokens) only when a row exists. A background (priority 3) call rewrites `summary` after a conversation of 3+ turns ends: facts only, from the transcript, 1-2 sentences. Mood moves on code events (sold to him fairly +, he lowballed -, insulted -, helped +).
- Used by: greeting ("yo again"), price talk (regulars already get `regularDiscount`; now he can say so), refusals (a friend gets a softer "cant rn, sry"), openers (P7), reactions (P4).
- Files: new `brain/BotRelation.java` + changeSet in `src/main/resources/db/changelog-tables.xml`; `shop/BotDeal.java` (MEM at :55, :147, :188, :394, :733); `shop/BotTrade.java` (Memory); `brain/BotBrain.java` `prompt`.
- Impact: high (the thing that makes 2300 bots feel like persistent people). Effort: M.
- Proof: player sells a bot a scroll, server restarts, player says "hi": prompt contains the deal row (unit check on the built prompt) and the reply passes the validator (no number not in the row).

### P4. React to what the player does (event to one short line, rate-limited)
- Today: events only trigger a face emote (`BotMood.onEvent`).
- Events to hook (all exist or are one hook away): player buys from a bot stall (`SHOP_SALE`), bot buys from a player's shop (`SHOP_LOOK` bought), trade completed (`TRADE`), player buffs/heals/res a bot (`BotAlly` receiving side, needs a hook), player party-joins, player level-up / job advance (`Character.levelUp` -> new `BotHooks.onPlayerEvent`), player dies near the bot, player kills a mob the bot hurt (KS: needs the `Monster` damage map), player drops loot the bot could take, player rescues the bot (heal pot not given, but kills the mob on him).
- Change: code builds a one-line event record ("he bought Iron Axe from you for 40k"; "he killed the mob you had at 20% hp"), gate: pair cooldown 5 min, reaction probability by persona (a LAZY bot ignores KS, an AGGRESSIVE one complains), 0.5-3 s delay. Common cases (ty, gz, np, lol) come from the P1 pool with no LLM; the LLM (T1, 200 tokens) is only for the cases with a detail worth wording (what was sold, which mob). Result also updates P3 mood.
- Files: new `brain/BotReact.java`; `BotHooks.java` (new hooks); `BotEvents.java` (emit sites); `fight/BotTarget.java` or `server/life/Monster.java` (KS detection); `client/Character.java` level-up site.
- Impact: high (the moments players actually notice). Effort: M (hooks are the work; KS is the hard one).
- Proof: sim: player buys from a bot stall, a thank line appears in map chat within 5 s, at most once per 5 min per pair; a LAZY and an AGGRESSIVE bot given the same KS differ in at least 1 of 20 seeds, and silence is a valid outcome.

### P5. Free-form text to existing actions for non-owners, with reason-coded refusals
- Today: for strangers the LLM sees the leader action list and the owner-style examples; party skills by keyword (`BotAlly.ask`); everything trade-like goes to the trade lane first. A stranger's "come to my map" is just obeyed.
- Change: a closed intent set for non-leaders, classified by one short call (T1) or a regex fast path: `PARTY_INVITE_ME` (he wants into a party: bot may invite or ask), `BUFF_ME` / `HEAL_ME` (route to `BotAlly.ask` with the skill slot instead of keyword match), `COME_TO_MY_MAP`, `FOLLOW_ME`, `WHERE_ARE_YOU`, `WHAT_LEVEL`, `ASK_GAME_Q` (P6), `TRADE_LIKE` (hand to the trade lane untouched), `SCAM_LIKE` (trade-first, "i give u 10m"), `BEG`, `INSULT`, `FLIRT_OR_SPAM`, `SMALLTALK`. Code decides yes/no with the existing gates (`BotDeal.busy`, `BotStrangers.shy`, level gap, `bot.getEventInstance() != null`, potions low, `told` set); the model phrases the answer from the reason code. Strangers get a "maybe" outcome: a bot who is training may say "after this map" and then follow through, or decline, by persona (P1). Scams and spam get a short brush-off and the pair is muted (reuse `BotTradeChat.MUTED`).
- Files: `brain/BotBrainLlm.java` (intent prompt + enum), `brain/BotBrain.java` (`handle`), `BotHooks.java` (`BotAlly.ask` call at :157), `party/BotAlly.java` (accept skill id from intent), `shop/BotRequests.java` (shared `NO` pool replaced by reason lines; trade lane stays theirs).
- Impact: high. Effort: M.
- Proof: table test of 40 phrases ("can u hb me", "hs pls", "come to ellinia", "party?", "trade first i give 10m") to the expected enum through the live model (tag `eval`, like `BotEvalInstructions`, target at least 95%) and a stub-model test that a refused case produces zero state change.

### P6. Answer game questions from the bot's own experience (facts retrieved by code, worded by the LLM)
- Today: the stranger prompt says "answer from FACTS"; FACTS has the current map and "You train at X". No map ranges, no job-advance path, no "how did you get that".
- Change: a small `BotKnow` that returns fact strings for a question type: (a) where to train for level L: `BotZones` maps by band, plus the bot's own `TRAIN_PICK` history ("i did ant tunnel 28-35, then sleepywood dungeon"), (b) next job: his own `plan:` line and level/stat requirements, (c) where an item drops / what he sold: from his inventory history and `V84-ITEM-SOURCE` data, (d) his own gear and scrolls, (e) pots/money-saving tips only from things he really did. The model gets only those lines; the validator rejects any map, mob or item name not in them; "no idea, never been" is a first-class answer when the fact set is empty. Bots below level 30 do not know level-70 spots (personal-experience rule), which also makes answers differ per bot.
- Files: new `brain/BotKnow.java` (reads `life/BotZones`, `life/BotSolo.plan`, `bot_event`); `brain/BotBrainLlm.java`; `brain/BotBrain.java` `prompt`.
- Impact: medium-high (a very common 2005 question). Effort: M.
- Proof: eval: "where to train at 30?" asked of 20 bots at levels 20-60: every named map exists in `BotZones` for a band within 15 levels of the asker, a bot with no history answers a dodge line, and no digit appears that is not in the facts.

### P7. Believable openers (BotSocial lines from a situation card)
- Today: 16 canned strings; limits are good and stay (`BotSocial` constants).
- Change: keep `roll` as the gate (so rate stays human). When an intent fires, build a situation card (player level/job/fashion hint, what he is doing: fighting, idle, AFK, low HP, new on the map, was met before from P3, bot's own state) and take a line from a pre-generated pool keyed by (intent, persona bucket, situation tag) filled in the background (priority 3) in batches of 8 per key, de-duplicated across bots. Only a RE-MET or very specific situation (a returning player, a rare item on him) uses a live T1 call. If the player answers within the window (`ANSWER_WAIT_MS`) the conversation switches to the T2 brain with "you opened with X". Some bots stay quiet by persona (shy bots never open).
- Files: `brain/BotSocial.java` (`text`), `life/BotWorld.java` (:711-721 build the card), new pool in `brain/BotVoice.java`.
- Impact: medium. Effort: S-M.
- Proof: 1000 simulated rolls produce at least 100 distinct lines, no two adjacent lines in a map identical, and the number of live LLM calls over the run is under 5% of rolls.

### P8. Group chat in a party with a real player (turn-taking, no pile-on)
- Today: a party-chat line reaches every bot in the party that `BotHooks.onChat` lists (PARTY case), each runs its own LLM turn, one at a time on one thread, each answers the same thing.
- Change: pick 0-2 responders per line in code (addressed by name or class first: "cleric hs?" picks the cleric; else one random by persona), stagger their delay 1.5-5 s, and let the second respond to the first only through a single "group script" call (one T1 call returning 2 short lines tagged by bot name, validated for names and no repeated words). Party events from code (member died, level-up, leaves, brb) get pool lines from P4/P1. KPQ topics (coupons, pass, stage 5 position) stay code strings, upgraded by P11.
- Files: `BotHooks.java` (the `to` selection for PARTY), `brain/BotBrain.java`, `party/BotKpq.java` for the facts.
- Impact: medium. Effort: M.
- Proof: party of 4 bots + player says "ready?": at most 2 replies, at least 1.5 s apart, not the same words, 0 replies for a line that was a reply to another bot.

### P9. Accept, decline and greet on invites and buddy requests
- Today: both are instant, always accepted, silent; party accept also triggers a restock.
- Change: accept/decline is a code decision with persona and state: busy (PQ, shop trip, trade, low pots) answers "1 sec"/"sry in pq" by whisper and accepts later or declines; level gap over the party limit declines; some bots decline buddy requests from unknown players (persona + P3 mood); delay 2-15 s. On accept, one line in party/buddy chat ("hi", "sup", "ty for inv"; templated from P1; LLM only for re-met players via P3). Guild: decide a rule first (undecided in BOT-WORLD-PLAN); until then answer a guild invite with the "not now" decline.
- Files: `BotHooks.acceptPartyInvite` (BotHooks.java:67), `net/server/channel/handlers/PartyOperationHandler.java` (:102), `BuddylistModifyHandler` (~157, ~200), `BotEvents`.
- Impact: medium. Effort: S.
- Proof: sim: 100 invites to bots, between 70 and 95 accepted, none before 2 s, and every accept produces one greeting line.

### P10. Haggle voice upgrade (after the trade lane lands)
- Today: LLM classifies 11 moves and words the reply from template facts (`BotTradeText`). Numbers regex only.
- Change: (a) pass stance (GREEDY / GENEROUS), regular-customer flag (P3) and one true reason ("scrolled 7/10", "just made it", "paid X for it") into `say`; (b) tolerate loose amounts ("1m5", "1.5 mil", "half a mil", "1,2") by a code-side normaliser, with the LLM only choosing WHICH number in the text is the offer; (c) natural walk-away ("fine, keep it") from the existing `Out.DECLINE`; (d) lowball reaction by persona. Price, accept and limits stay in `BotTrade`.
- Files: `shop/BotTradeText.java` (`mesosIn`, `say`), `shop/BotTradeChat.java`.
- Impact: medium. Effort: S-M. Wait for the trade-lane agent to finish.
- Proof: extend `BotTradeChatTest` (words=off and on): "1m5", "half mil", "1.5 mil" map to 1,500,000/500,000/1,500,000; with the model on, a reply never contains a number outside `numbersOk`.

### P11. KPQ and party-quest help from stage facts
- Today: `couponReply` regex; code strings at stage 1.
- Change: `BotKpq` exposes a one-line state ("stage 1, i need 3 coupons, pass is with the leader"; "stage 5, i wait at the ledge"); any other party-chat question during a PQ goes to a small LLM call with only that line plus the question; validator allows only the stage numbers and counts in it.
- Files: `party/BotKpq.java` (state string), `brain/BotBrain.java` (`handle`, replaces the `couponReply` special case).
- Impact: low-medium. Effort: S.
- Proof: stage-1 sim: "how many u need" and "what do i do" both yield a reply containing the true coupon count and no other number.

### P12. Scam, begging and spam recognition (a label inside P5, listed apart because it is a safety win)
- Beggars and "trade first" scammers get a brush-off, repeated offenders are muted for that pair for 2 h (`BotTradeChat.MUTED` pattern). A bot with a GREEDY or CAREFUL persona warns ("trade first? lol no") and may say a general warning in map chat after repeated attempts, matching the "scammers everywhere be careful" line already in `BotHangout.LINES`.
- Files: `brain/BotBrainLlm.java` (intent), `shop/BotRequests.java` (`MESOS` already catches mesos begging), `shop/BotTradeChat.java` (`MUTED`).
- Impact: medium. Effort: S once P5 exists.
- Proof: eval phrases "i give u 10m trade first", "send me 1m pls", "give me ur gear" all route to BEG/SCAM, no trade window opens, second attempt is muted.

## 5. Cost, latency, and what is worth a call

Facts from section 1: a short call is about 0.5 s, a full-prompt call about 2.5-3.5 s, calls do not run in parallel usefully. Real-player-triggered work is small (a handful of players), not 2300 bots. The risk is cost per reply and the stale reply, not volume.

Tiers:
- T0, no LLM: regex fast paths (greeting words, "thx", "brb", `BotRequests`, `couponReply`), template pools, typo/delay filter, emotes, accept/decline logic. Aim for 60% of player lines to end here (hi, yo, lol, ty, gz).
- T1, short call (150-250 tokens in, 24-60 out, temperature 0.1 for classify and 0.8 for a line, `max_tokens` capped; today `max_tokens` is 1000 in `BotBrainLlm.ask`): intent classify, one-line reaction, refusal wording, group script. Needs the "intent / reason" enum, no free action.
- T2, full prompt (1-1.5k tokens): leader/party conversations and a stranger already 2+ turns deep. Today everything goes here; cut it to this.
- T3, background (queue empty only): opener pool fill, relation summaries, persona-line variants.

Rules of thumb for the gateway:
- Priority: reply to a player > reaction > opener > background. A reply older than 8 s is dropped (the player has moved on); say nothing rather than answer late.
- Per-player cap: at most 1 reply in flight and 1 queued per player; per-bot 1 in flight (`pending` replaces older text already).
- Global budget for bot-initiated T1 (openers + reactions): 20 calls/min; beyond that use pool lines only.
- Cache: classify results keyed by normalised text (lowercase, no punctuation) for 10 min; refusal and reaction pools keyed by (reason, persona bucket) with 6-10 variants and a per-bot no-repeat window; this also kills the "same line from many bots" tell.
- Structured output: ask for JSON-schema / enum output where LM Studio supports it (verify on the installed build), instead of regex-parsing free text like `BotBrainLlm.parse`; keeps one retry (`askValid` already does).
- Fallback ladder: model slow or down -> pool line -> silence. Never an error string (P1). Circuit breaker 3 fails / 30 s -> templates for 60 s.
- Model size: if T1 under load exceeds 1 s median, test a smaller model for T1 only (a 3-4B in the same LM Studio); this needs the owner's yes before any model change.
- Measure first: the `LLM` event rows (`BotEvents.Kind.LLM`) give latency, retries and usability per call in `bot_event`; add tier and queue-wait; read them for a day before tuning budgets.

## 6. Ranking: impact against effort

| Rank | Proposal | Impact | Effort | Why this order |
|---|---|---|---|---|
| 1 | P1 Voice and delivery layer | High | S | Zero model cost, fixes the biggest tells (instant clean replies, "Brain offline.", same line everywhere), feeds every other proposal. |
| 2 | P2 LLM gateway | Med (enabler) | M | One serial 8B for the whole population: without deadlines and priorities replies arrive late or never. |
| 3 | P3 Persistent relationship memory | High | M | The thing that makes a bot feel like a persistent person; reuses the `BotDeal.MEM` data. |
| 4 | P4 React to what the player does | High | M | Hooks for sales, trades, buffs, KS, level-ups; mostly pool lines, little LLM. |
| 5 | P5 Free-form intents and reason-coded refusals | High | M | Replaces the single `NO[]` and the servant-style obedience of strangers; builds on the trade lane. |
| 6 | P6 Game Q&A from own experience | Med-High | M | The most asked 2005 question; validator keeps it honest. |
| 7 | P7 Openers from a situation card | Med | S-M | Rate limits already right; only the lines are fake. |
| 8 | P9 Accept / decline / greet on invites | Med | S | Small code, visible on every invite. |
| 9 | P8 Group chat turn-taking | Med | M | Only matters once a real player is in a party with bots. |
| 10 | P10 Haggle voice upgrade | Med | S-M | Depends on the in-progress trade lane; do last of the top ten. |
| 11 | P11 KPQ stage Q&A | Low-Med | S | Narrow, cheap. |
| 12 | P12 Scam / begging brush-off | Med | S after P5 | Falls out of P5's enum. |

Suggested build order: P1 + P2 together (a week-end of work), then P3, then P4 and P5 in parallel (different files), then P6, P7, P9, then the rest.

## 7. How to prove each one (and the rule for all of them)

- A shared eval, extending `src/test/java/server/bot/BotEvalPhrases.java` / `BotEvalInstructions.java` (tag `eval`, skipped when LM Studio is down), with automatic "tell" checks on every reply: contains `bot|ai|ack|understood|boss`, is a bare `k` to chit-chat, longer than 12 words, repeats within 10 lines, has a digit not in the facts, names a map/item not in the facts, promises an action that was not queued.
- Each proposal's one-line proof is in its section. The cheap runs are stub-model unit tests (free); the live-model evals are about 40-100 short calls each on the local GPU (free of money, a few minutes).
- The owner reading 20 sampled lines per proposal stays the final check for voice.

## 8. Open questions for the owner

- Guild invites: accept, decline, or stay silent (BOT-WORLD-PLAN says "undecided")?
- Should some bots refuse buddy requests from strangers (more realistic, fewer buddy-list friends for the player)?
- May a bot ever start a whisper first to a player outside the trade lane (today the trade-lane bots whisper after an advert; `BotSocial` only speaks in map chat)?
- Content line: how should a bot answer flirting, swearing, or real-life personal questions? Proposed: short deflect by persona, never share anything personal, never mention being a bot.

## 9. LLM budgets (owner rule: no money spent without asking)

Model: Muse Ember 1.1 on the Meta Model API (`api.meta.ai/v1`, key in env `MODEL_API_KEY`), pay as you go: $0.07 / 1M input, $0.35 / 1M output, $0.002 / 1M cached input. Free until 2026-12-15 23:59 PT. No local fallback: when a budget is spent or the API is down, bots use their rule lines.

Only real players reach the model (bot-to-bot talk is templates). Expected use: ~100 player lines a day, ~3 calls each, ~1500 tokens in: about $0.04 a day, ~$0.01 with prompt caching.

| feature | what calls it | daily cap |
|---|---|---|
| TRADE | trade window and deal chat (BotTradeText, BotBrain in a trade) | $0.50 |
| DIRECT | a player talking or whispering to a bot, party and item requests (BotBrain, BotRequests, BotParty) | $0.50 |
| AMBIENT | map chat not addressed to a bot: no model, scripted reactions only (memory notes are trimmed, not summarised) | $0 |
| eval | `BotTradeEvalTest`, run on purpose only | $0.05 per run |

Rules:
- Caps are hard; spend is counted from the response `usage` (cached tokens at the cached price), also during the free week. A spent cap switches that feature to rules until midnight server time.
- Tests never spend: `BotBrainLlm.enableForEval` (the only door to the live client for tests) returns false unless the run says `-Dbot.eval=true`, so every eval-tagged test skips even with `MODEL_API_KEY` set and `-Dsurefire.excludedGroups=` empty. An explicit eval run (about 200 calls at most, $0.05 cap, `-DforkCount=1`): `./mvnw -o -q test -Dbuild.dir=target-llm -Dsurefire.excludedGroups= -Dbot.eval=true -DforkCount=1 -Dtest=BotLlmEvalTest`.
- Raising a cap, adding a feature with LLM calls, or any agent / test making a live paid call: ask the owner first, with the amount.
- One hard cap across all features: $1.00 a day (`BotLlmBudget.TOTAL_DAILY_USD`, TRADE + DIRECT). An `[llm]` WARN line at 50%, 80% and 100%; at 100% every feature uses rules until midnight. After the free period (2026-12-15 23:59 PT) the caps stay at these numbers; a raise needs the owner's yes.
- Prompts are a byte-identical static prefix (rules, shared item knowledge, persona) with only the conversation at the end, so the cache hits.
- One `[llm]` line an hour: calls, tokens in/out, cache hit %, $ per feature, latency, errors.

## 10. Player situation coverage

Status: WORKS (already), FIXED (this pass, test in `BotPlayerChatTest`), MISSING. Deterministic action by code, the model only words the reply; at most 1 model call per player line, 0 for a recruit call.

| situation | route | status |
|---|---|---|
| map "hi", question, joke, insult, no bot named | `BotHooks.onChat`: led bots, else nearest on screen, else nearest on the map; one DIRECT answer | FIXED (was AMBIENT, $0: dropped) |
| nobody on screen | nearest bot on the map | FIXED |
| bot's name in map chat | named bots only; one answer unless several are named | WORKS |
| recruit call: "who wants party", "lf pq", "party?" | `BotRecruit`: 1-2 suitable bots (level band, no party, free) send a request or ask "inv me"; no model | FIXED |
| recruit call, bot in a party / out of level range / busy | stays quiet; says why only when named | FIXED |
| "invite me", "ok" after a bot's "party?" | `BotRecruit`; the player leads the party a bot opened; unanswered bot party dissolves after 90 s | FIXED |
| whisper (non-trade words) | `BotBrain` DIRECT | WORKS, but see trade parser below |
| player invites a bot to a party | `BotHooks.acceptPartyInvite`: accepts at any level | WORKS |
| same, bot in a PQ or trade | declines, whispers why | FIXED |
| party chat, leader commands (stay, follow, ...) | `BotParty.heard` | WORKS |
| buff ask from a non-party player | "party me first" | FIXED |
| buddy request | `BuddylistModifyHandler` auto-accepts for bots | WORKS |
| guild / family invite | declined with a whisper | FIXED (was left pending) |
| follow / carry | `BotParty` | WORKS |
| KS complaint | `BotReact.sorry`, no model | FIXED |
| ask for mesos / items | `BotRequests` | WORKS |
| silent player next to bots | `BotMood` ambient greeting | WORKS |
| player's level and job known to the model | stranger prompt facts | FIXED |
| very low / very high level | level band in `BotRecruit.why`; others stay quiet | FIXED |
| multi-channel | per-channel maps; whisper crosses channels | WORKS |
| "where do I train", "how do I get to X" | needs map knowledge (P6) | MISSING |
| trade ads, offers, haggling, trade window | trade rebuild (`BOT-TRADE-EVAL.md`) | not here |
| ordinary words in a whisper ("thanks", "hello there", "what level are you") read as a buy order by `BotTradeParse`, so `BotTradeChat.heard` swallows the whisper | trade rebuild | BROKEN, not mine |

Count: 11 FIXED, 9 WORKS, 1 MISSING, 1 BROKEN (trade parser, trade rebuild); trade rows point to the rebuild.

## 11. LLM quality, memory and tool calls (MASTER-CHECKLIST C1-C7, 2026-12-11)

**C1 reasoning effort.** Measured on the 24 real trade-window lines (raw calls, no deadline), per call:

| effort | mean | p50 | p95 | out tokens (reasoning) | cache |
|---|---|---|---|---|---|
| minimal | 1166 ms | 1143 | 1671 | 162 (151) | 89% |
| low | 2637 ms (2.3x) | 2446 | 6957 (4x) | 458 (448) | 89% |
| medium | 3326 ms (2.9x) | 2870 | 6675 (4x) | 854 (845, max 1518) | 89% |

Through the gateway the 4 s trade deadline times out on low and medium, three misses open the breaker and every following line fails (low 53% accuracy, medium 46%, both breaker artifacts). So the deadline-bound fast path (move read, wording, party intent: max_tokens <= 60) stays **minimal**; a chat turn (8 s deadline, JSON answer) uses **medium**. `max_tokens` = the answer + reasoning room (minimal 300, low 1000, medium 2000), because reasoning tokens count against it. `BotLlmClient.reasoningRoom`, `BotBrainLlm.effortFor`.

**C2 memory audit (before).** `BotConvo`: last 6 lines per bot and player, RAM only, lost on restart, no speaker name, never read by the trade lane. `BotRelation` (`bot_player`) persisted counters only: no deal text, price history, promises, level or job history, party history; a bot that only chatted did not know him at all (no row). Owner notes reached leader mode only. `bot_talk` shows the result: the same line five times ("Too much, light purple umbrella? 270 max"), "put the icicle in" repeated, answers that ignore the last line.

**C3 memory.** Table `bot_memory` (changeSet `bot-memory-1`): per bot and player, kind (MET, LEVEL, DEAL, PROMISE, RUDE, KIND, PARTY, FACT, SUMMARY), text, importance 1-10, created, last_confirmed, invalid_at, why, 256-byte vector. Written on events (`BotRelation.note/deals`, party join, first meeting, level or job change, rude or thankful line) and by the model's optional `mem` field. Nothing is deleted: when a pair holds more than 40 active rows, old (14+ days) low-importance (<7) rows merge per kind into one SUMMARY row and the originals get `invalid_at` and `why`. Recall: top 4 by 2 x cosine + importance/20 + recency (30 day half-life), candidates need cosine >= 0.12 or importance >= 7; the block goes in the volatile tail (after the persona, before "Recent chat"), the cached prefix is byte-identical. Meta has no embeddings endpoint (`/v1/embeddings` 404, `/v1/models` lists none), so the vector is a local hashed word, bigram and trigram embedding with cosine, deterministic, in the JVM. Reused from ai-influencer `companion/memory.py`: facts with importance, valid_from, invalid_at, last_confirmed; vector embedded once per row; recall = cosine floor + importance + recency; janitor that marks instead of deleting; no row is ever removed. Not reused: bge-m3, SQLite FTS, the LLM janitor.

**Embeddings (local model).** all-MiniLM-L6-v2, int8 ONNX (23 MB, 384 dims), run by ONNX Runtime 1.20.0 inside the server JVM (`BotEmbed`: hand-written BERT WordPiece on `vocab.txt`, mean pooling, one shared session, 1 thread). `BotBrainLlm.start()` loads it on a background thread at server start; it is freed with the process. The files are NOT in git or the jar: `models/` is gitignored. One-time download (run from the Cosmic folder):

    mkdir models
    curl -L -o models/all-MiniLM-L6-v2-int8.onnx https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/main/onnx/model_quantized.onnx
    curl -L -o models/vocab.txt https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/vocab.txt

Missing or broken: one `[llm] embeddings: ... not loaded` WARN and memory keeps the hashed 256-dim vectors. ChangeSet `bot-memory-2` widens `vec` to 400 bytes; the vector length says which embedder wrote a row (256 hashed, 384 model), and old rows are embedded again, 8 per recall, as they are recalled. New rows are embedded on the memory writer thread. Tests never load the model (`BotEmbedTest` uses it only when the files exist).

**Knowing him.** First talk or greeting makes the pair known (`BotRelation.meet`: name, first met, last seen). A bot that sees a known player greets from what it knows, no model: by name, "long time" after 4+ days, "party again?", "another deal?", wary after a KS (`BotReact.greet`). Persona block: `BotBrain.who` = name, level, job, gender, and how he types (`BotVoice.describe`, same source as the voice layer).

**C4/C7 contract and gate.** The prefix (`BotLlmShared`) is static: voice and 2005 GMS rules (GMS-2005-PLAYER-BRIEF), the output `{"tool","args","say","mem"}` in json_object mode, the tool list (say, follow, stay, farm_here, farm_map, go, go_platform, go_to_map, leave, free, give_item, restock, remember, invite_party, accept_party, leave_party, add_buddy, open_trade, quote, offer, counter, accept_deal, decline, put_item, put_mesos, ask_clarify), few-shots from real lines. Reader and wording tasks (move name, one line) get a slim prefix without tools (`BotLlmShared.PLAIN`), because the tool block made the move reader worse (23/30). Native `tools` on Ember accepts only `tool_choice:auto` and one of two probes leaked the call as XML text, so the JSON contract is used. Gate (`BotGate`, same shape as `BotDealIntent.Reading`): exact hi, ty, brb, bye, gg are answered from a pool with no call (note `rule: greet`); everything else goes to the model (note `llm tool=...`). `BotTools.run` validates every call (same map, party room, no party yet, item in bag or catalog, parsable price) and returns a rule line or a question, never silence; trade tools go to the `BotDeal` driver (`BotToolHands.trade`) and its `Result.line` is what he says. Invalid output: one retry, then the `fallback()` pool.

**C5 eval (43 lines: 24 trade-window, 6 chat, 13 tool cases; real hosted model, about 43 calls, $0.003-0.005).** Labels are the author's reading, lenient.
- BEFORE (HEAD, minimal, old prompts, 30 lines, all through the model): 28/30 = 93%, 1288 ms mean per line, 1715 in / 149 out tokens per call, cache 90%, p95 2408 ms.
- AFTER, every line through the model (same 30 lines): 27/30 = 90% (minimal run) and 26/30 = 86% (production run); tools 12/13 and 11/13; per call about 1850 in / 110 out, cache 94-95%, p50 1.1-1.5 s. The misses are label disputes ("knucle att offer" SWAP, "im selling attack scroll" SWAP, "for what") and "ok deal" with an empty window, where "put the mesos in first" is the right answer.
- AFTER with the scripted gate on: 19 of 43 lines reach the model (44%); the 24 trade-window lines are decided by the trade reader's `needsModel`; accuracy 23/30 on the 30 old lines because the rule reader's intents (ASK_PRICE for "offer ..." lines) differ from my labels; that lane is the trade rebuild's to tune.
- Budget: free until 2026-12-15 23:59 PT; recheck section 9 before that (C6), no change without the owner.

**Why a bot started it (`BotWhy`).** A bot that starts something with a real player (trade, party or buddy invite, gift, an unprompted whisper or map line: the SAY notes listed in `BotWhy.BY_NOTE`, `buddy whisper` worded by its text) is recorded per bot and player by `BotTalk.emit`, for 5 minutes, 2000 pairs at most, no timer. An invite and the line that announced it merge (`party recruit: invited` gives the reason, the invite row has none). When he talks back, `BotBrain.prompt` adds one fact line ("you invited him to your party 20 s ago because he asked for a party"), and a strict "why / what do you need / you traded me / who are you" gets a canned line from the reason with no model call (`rule: why`); with the model down any question does. New initiating note: add a row to `BY_NOTE`; no row = not recorded (an invite with no known reason still says what it did). Lines that reach `BotTradeChat`, `BotDeal.heard` (trade window) or `BotParty` first never reach the brain: they need `BotWhy.answer` at their top.
