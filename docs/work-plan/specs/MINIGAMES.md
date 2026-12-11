# Minigame rooms (I8 / J8): Omok and Match Cards

Code: `server/bot/life/BotMiniGame` (room life, play, fame), `BotOmokAi`, `BotCardMemory`. Hooks: `MiniGame.note` (visitor's packets queued only while a bot owns the room), `BotWorld.tick/end`.

## Rules
- A resident bot in a town activity opens a room through `PlayerInteractionHandler` CREATE (type 1 Omok, 2 Match Cards), the same bytes a client sends. He plays through READY/START/MOVE_OMOK/SELECT_CARD/GIVE_UP/REQUEST_TIE/ANSWER_TIE/CHAT/EXIT. He is always the owner; only a real player visits. No bot-vs-bot.
- The set must be in his bag (Omok 4080000-4080011, Match Cards 4080100). No shop sells them in the DB. The legitimate source is Casey the Game Master (npc 1012008, Henesys Game Park): 15 Monster Cards (4030012) make Match Cards; Omok sets need 99+99 pieces and 1 item 4030009 (`scripts/npc/1012008.js`). A bot in Henesys with the materials runs that script (`craft`); bots hold none of the Omok pieces today, so Omok rooms stay rare until they farm them.
- Rooms only where the map's field limit allows (`FieldLimit.CANNOTMINIGAME`): towns yes; the Free Market and its rooms are forbidden by the v84 map data (fieldLimit bit 0x80), so no FM rooms.
- A room exists only while a real player is on the map. At most 2 rooms per map. It closes when the map has no real player, after 5 min with no visitor/READY/move (idle), or when the town activity ends. A game in progress holds the bot.
- Titles by persona: fame boards ("fame me", "f4f", "fame me pls"), defame boards ("defame me lol"), game boards ("omok 1v1", "match cards 1v1"). Ad-text titles are not used: an ad must match what the bot really sells (coherence rule).

## Play
- READY from the visitor, then START after a human delay. Loser starts the next game (the server's `getLoser`). Visitor GIVE_UP: bot wins. Bot gives up only when Omok is lost for sure (open four / two fours), half the time. Tie: the bot accepts a visitor's tie request unless he is ahead; he asks for one only on a full board.
- Omok AI: take a five, else block a five, else best score of five-cell windows (attack + 0.9 defence). Persona sets how many near-best cells he may pick from (1 to 4). The server counts any run of 5 or more.
- Match Cards: a memory of the faces he saw (the oldest forgotten beyond 6 to 12 cards, by persona). Half of a remembered pair first, else an unseen card; second card is the partner when remembered. A pair keeps the turn.
- Chat from small scripted pools in persona (gg, nice, noob lol), chance scaled by the persona's `talk`.
- Fame: on a fame/defame board only. A request containing "fame", "f4f" or "defame" gets "ask nicely" until it has please/pls/plz/ty/thx. Then `GiveFameHandler` runs with a bot client, so the game's rule decides: level 15+, once per 24 h per giver, once a month per target. The bot answers by what the game said.

## Timing source
- No Omok / Match Cards packets exist in `logs/client-truth.log` (checked). The turn limits are 30 s (Omok) and 15 s (Cards), the flip-back beat 900 ms: HaRepacker MapSimulator's reverse-engineering of the v84 dialogs (`porting-resources/reference-sources/HaRepacker-src/.../SocialRoomModels.cs`, `MemoryGameField.cs`). Not recorded client data: flagged.
- A move delay is uniform from the 900 ms beat to a third of the turn limit (behaviour choice inside the documented limit).
- Piece types: owner 1 on odd games, 2 on even (the handler's comment); he takes the opposite of the visitor's first stone when the visitor moves first. Unconfirmed by client data.

## Acceptance (tests: `BotMiniGameTest`)
1. Omok AI takes a winning five over a block, blocks a four, blocks an open three, detects a lost position.
2. Card memory plays a remembered pair and a full table to the end.
3. A Match Cards game runs to the end through the real handler (open, join, ready, start, picks, result).
4. An Omok game runs to the end through the real handler; a tie request is accepted.
5. Fame obeys the daily rule: first request given, second the same day refused; an impolite ask waits for "pls".
6. A room closes on idle and when no real player is around.
