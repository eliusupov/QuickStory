package server.bot.life;

import client.Character;
import client.Character.FameStatus;
import client.Client;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.GiveFameHandler;
import net.server.channel.handlers.PlayerInteractionHandler;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotPackets;
import server.bot.brain.BotVoice;
import server.life.NPC;
import server.maps.FieldLimit;
import server.maps.MapleMap;
import server.maps.MiniGame;
import server.maps.MiniGame.Note;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

/**
 * A resident's Omok or Match Cards room in a town, opened and played through PlayerInteractionHandler like a client would, only while a real player
 * is on the map. He is always the owner; the real player is the visitor. Fame goes through GiveFameHandler, so the game's own daily rule decides.
 * Spec: docs/work-plan/specs/MINIGAMES.md
 */
public final class BotMiniGame {
    // Turn limits and the card flip-back beat, from the client dialogs as reverse-engineered in HaRepacker's MapSimulator (COmokDlg 30 s,
    // CMemoryGameDlg 15 s, mismatch hide 900 ms). No Omok / Match Cards packets were ever recorded in client-truth.log.
    static final long OMOK_TURN_MS = 30_000, CARD_TURN_MS = 15_000, HIDE_MS = 900;
    // behaviour, not game data
    static final long ROLL_MS = 120_000, IDLE_MS = 300_000;
    static final int OPEN_PCT = 35, ROOMS_PER_MAP = 4, FAME_MIN_LEVEL = 15; // owner: more town idlers open a game or a fame room

    static final int OMOK_SET = 4080000, CARDS = 4080100, MONSTER_CARD = 4030012, TABLE_NPC = 1012008, TABLE_MAP = 100000203, ROOT = 4030009;
    // Casey's Omok recipes (scripts/npc/1012008.js): 99 of each piece and one ROOT per set
    static final int[] OMOK_A = {4030000, 4030000, 4030000, 4030010, 4030011, 4030011}, OMOK_B = {4030001, 4030010, 4030011, 4030001, 4030010, 4030001};
    static final int CRAFT_PIECES = 99, CRAFT_CARDS = 15;
    static final int MISS_PCT = 20; // owner: bots played too well; a five on the board or a card in mind is overlooked this often

    enum Kind { FAME, DEFAME, GAME }

    enum End { WIN, LOSS, TIE }

    private static final String[][] TITLES = {
            {"fame me", "f4f", "fame me pls", "fame 4 fame", "need fame"},
            {"defame me lol", "defame me", "defame me plz xD"},
            {"omok 1v1", "omok anyone?", "omok gg", "play omok w me"},
            {"match cards 1v1", "cards anyone?", "match cards gg"}};
    private static final String[] HELLO = {"hi", "hey", "yo", "gl hf"}, ASK_NICE = {"say pls lol", "ask nicely lol", "magic word?"},
            DONE = {"done", "there u go", "np"}, BACK = {"ur turn", "now u", "f4f ^^"}, TODAY = {"i already famed today, tmrw", "cant, only 1 a day"},
            MONTH = {"i famed u this month already", "already did u this month"}, LOW = {"im too low lvl to fame"},
            WON = {"gg", "gg wp", "ez", "noob lol"}, LOST = {"gg", "nice", "wp", "gj"}, TIED = {"gg", "tie lol", "close one"}, QUIT = {"gg u win", "ok ok u win"};
    // CHILL GRINDER MERCHANT SOCIAL SHY JOKER VET FASHION
    private static final int[][] KIND_WEIGHT = {{3, 1, 1, 5, 2, 3, 2, 5}, {1, 0, 0, 1, 0, 5, 0, 0}, {5, 5, 5, 3, 5, 2, 6, 2}};
    private static final int[] WIDTH = {3, 1, 2, 3, 3, 4, 1, 3}, MEMORY = {8, 12, 10, 8, 10, 6, 12, 8};
    private static final Pattern ASK = Pattern.compile("(?i)\\b(f4f|fame|defame)\\b"), DOWN = Pattern.compile("(?i)\\bdefame\\b"), SWAP = Pattern.compile("(?i)\\bf4f\\b"),
            POLITE = Pattern.compile("(?i)\\b(pl(ea)?se|pl[sz]|plz|thx|thanks|ty|kindly)\\b");

    private static final PlayerInteractionHandler PI = new PlayerInteractionHandler();
    private static final GiveFameHandler FAME = new GiveFameHandler();
    static final Map<Integer, Room> ROOMS = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> NEXT_ROLL = new ConcurrentHashMap<>();

    private record Due(long at, LongConsumer run) {
    }

    static final class Room {
        final Character c;
        final MiniGame game;
        final boolean omok;
        final Kind kind;
        final Random rng;
        final int width, memory;
        final List<Due> due = new ArrayList<>();
        Character guest;
        long idleSince;
        boolean ready, playing, botTurn, queued, nicely;
        int games, botPiece;
        int[][] board;
        BotCardMemory mem;
        int first = -1, firstId, botPairs, guestPairs;
        End end;

        Room(Character c, MiniGame game, boolean omok, Kind kind, Random rng, int width, int memory, long now) {
            this.c = c;
            this.game = game;
            this.omok = omok;
            this.kind = kind;
            this.rng = rng;
            this.width = width;
            this.memory = memory;
            this.idleSince = now;
        }
    }

    private BotMiniGame() {
    }

    // ---- the town hook ----

    /** Called every bot tick while a town activity owns him; true while a room holds him. */
    public static boolean tick(Bot b, Character c, MapleMap map, long now) {
        Room rm = ROOMS.get(c.getId());
        if (rm != null) {
            return step(rm, now, real(map));
        }
        Long next = NEXT_ROLL.get(c.getId());
        if (next != null && now < next) {
            return false;
        }
        Random r = Bot.rng();
        NEXT_ROLL.put(c.getId(), now + ROLL_MS / 2 + (long) (r.nextDouble() * ROLL_MS));
        boolean standing = b.body != null && b.body.phys.onGround() && !b.body.phys.climbing() && !b.move.inMotion() && c.getChair() < 0;
        if (!standing || r.nextInt(100) >= OPEN_PCT || !real(map) || rooms(map) >= ROOMS_PER_MAP) {
            return false;
        }
        if (omokSet(c) < 0 && !c.haveItem(CARDS)) {
            craft(c);
        }
        return open(c, r, now) != null;
    }

    /** A game in progress holds him where he is. */
    public static boolean playing(Character c) {
        Room rm = ROOMS.get(c.getId());
        return rm != null && rm.playing;
    }

    /** Ends the room the town activity ends with. */
    public static void close(Character c) {
        Room rm = ROOMS.remove(c.getId());
        if (rm != null) {
            leave(rm);
        }
    }

    private static boolean real(MapleMap map) {
        for (Character p : map.getAllPlayers()) {
            if (!(p.getClient() instanceof BotClient)) {
                return true;
            }
        }
        return false;
    }

    private static int rooms(MapleMap map) {
        int n = 0;
        for (Room rm : ROOMS.values()) {
            n += rm.c.getMap() == map ? 1 : 0;
        }
        return n;
    }

    // ---- the room ----

    /** The piece type (0..11) of the first Omok set he owns, -1 for none. */
    static int omokSet(Character c) {
        for (int t = 0; t <= 11; t++) {
            if (c.haveItem(OMOK_SET + t)) {
                return t;
            }
        }
        return -1;
    }

    static Room open(Character c, Random r, long now) {
        return open(c, r, now, null);
    }

    static Room open(Character c, Random r, long now, Kind force) {
        MapleMap map = c.getMap();
        int omokType = omokSet(c);
        boolean cards = c.haveItem(CARDS);
        if (omokType < 0 && !cards || !c.isAlive() || FieldLimit.CANNOTMINIGAME.check(map.getFieldLimit()) || c.getMiniGame() != null || c.getTrade() != null
                || c.getPlayerShop() != null || c.getChalkboard() != null || c.getEventInstance() != null) {
            return null;
        }
        boolean omok = omokType >= 0 && (!cards || r.nextBoolean());
        BotPersona.Archetype a = BotPersona.of(c).type();
        Kind kind = force != null ? force : kind(a, r);
        String[] pool = kind == Kind.FAME ? TITLES[0] : kind == Kind.DEFAME ? TITLES[1] : TITLES[omok ? 2 : 3];
        OutPacket o = mode(PlayerInteractionHandler.Action.CREATE.getCode());
        o.writeByte(omok ? 1 : 2);
        o.writeString(pool[r.nextInt(pool.length)]);
        o.writeByte(0);
        o.writeByte(omok ? omokType : r.nextInt(3));
        send(c, o);
        if (c.getMiniGame() == null) {
            return null;
        }
        Room rm = new Room(c, c.getMiniGame(), omok, kind, r, WIDTH[a.ordinal()], MEMORY[a.ordinal()], now);
        ROOMS.put(c.getId(), rm);
        return rm;
    }

    static Kind kind(BotPersona.Archetype a, Random r) {
        int[] w = {KIND_WEIGHT[0][a.ordinal()], KIND_WEIGHT[1][a.ordinal()], KIND_WEIGHT[2][a.ordinal()]};
        int x = r.nextInt(w[0] + w[1] + w[2]);
        return x < w[0] ? Kind.FAME : x < w[0] + w[1] ? Kind.DEFAME : Kind.GAME;
    }

    /** One tick of the room; false once it is closed. */
    static boolean step(Room rm, long now, boolean real) {
        Character c = rm.c;
        if (c.getMiniGame() != rm.game || rm.game.getOwner() != c) {
            ROOMS.remove(c.getId());
            return false;
        }
        Character v = rm.game.getVisitor();
        if (v != rm.guest) {
            rm.guest = v;
            rm.ready = rm.playing = rm.botTurn = rm.queued = rm.nicely = false;
            rm.due.clear();
            rm.idleSince = now;
            while (rm.game.poll() != null) { // a leftover of the last visitor
            }
            if (v != null) {
                chat(rm, HELLO, 30);
            }
        }
        for (Note n; (n = rm.game.poll()) != null; ) {
            rm.idleSince = now;
            hear(rm, n, now);
        }
        if (rm.playing && !rm.game.isMatchInProgress()) {
            finish(rm, now);
        }
        for (Due d : new ArrayList<>(rm.due)) {
            if (d.at() <= now && rm.due.remove(d)) {
                d.run().accept(now);
            }
        }
        if (rm.playing && !rm.game.isMatchInProgress()) {
            finish(rm, now);
        }
        if (!real || now - rm.idleSince > IDLE_MS && !rm.botTurn) {
            ROOMS.remove(c.getId());
            leave(rm);
            return false;
        }
        return true;
    }

    private static void leave(Room rm) {
        if (rm.c.getMiniGame() != null) {
            send(rm.c, mode(PlayerInteractionHandler.Action.EXIT.getCode()));
        }
    }

    private static void hear(Room rm, Note n, long now) {
        switch (n.mode()) {
            case 0x3A -> {
                rm.ready = true;
                if (!rm.playing) {
                    later(rm, now, think(rm, CARD_TURN_MS), t -> start(rm, t));
                }
            }
            case 0x3B -> {
                rm.ready = false;
                rm.due.clear();
            }
            case 0x34 -> rm.end = End.WIN; // the visitor gave up
            case 0x33 -> rm.end = n.a() == 1 ? End.TIE : rm.end;
            case 0x32 -> later(rm, now, think(rm, CARD_TURN_MS), t -> answerTie(rm));
            case 0x3F -> {
                rm.first = -1;
                turn(rm, true, now);
            }
            case 0x40 -> {
                if (rm.playing) {
                    rm.board[n.b()][n.a()] = n.c();
                    rm.botPiece = 3 - n.c();
                    if (five(rm.board, n.a(), n.b(), n.c())) {
                        rm.end = End.LOSS;
                    } else {
                        turn(rm, true, now);
                    }
                }
            }
            case 0x44 -> {
                if (rm.playing && rm.mem != null) {
                    seen(rm, n.a(), n.b(), now);
                }
            }
            case 6 -> talk(rm, n.text(), now);
            default -> { }
        }
    }

    // ---- play ----

    private static void start(Room rm, long now) {
        if (rm.playing || !rm.ready || rm.game.getVisitor() != rm.guest || rm.guest == null) {
            return;
        }
        send(rm.c, mode(PlayerInteractionHandler.Action.START.getCode()));
        rm.playing = true;
        rm.ready = false;
        rm.end = null;
        rm.games++;
        rm.first = -1;
        rm.botPairs = rm.guestPairs = 0;
        if (rm.omok) {
            rm.board = new int[BotOmokAi.N][BotOmokAi.N];
            rm.botPiece = rm.games % 2 == 1 ? 1 : 2; // the handler's own note: the pieces swap every game
        } else {
            rm.mem = new BotCardMemory(rm.game.getMatchesToWin() * 2, rm.memory, MISS_PCT);
        }
        turn(rm, rm.game.getLoser() == 1, now); // 1: the owner starts
    }

    private static void turn(Room rm, boolean bot, long now) {
        rm.botTurn = bot;
        if (bot && !rm.queued && rm.playing) {
            rm.queued = true;
            later(rm, now, think(rm, rm.omok ? OMOK_TURN_MS : CARD_TURN_MS), t -> {
                rm.queued = false;
                if (rm.omok) {
                    omokMove(rm);
                } else {
                    pick(rm, true, t);
                }
            });
        }
    }

    private static void omokMove(Room rm) {
        if (!rm.playing || !rm.botTurn || !rm.game.isMatchInProgress()) {
            return;
        }
        if (BotOmokAi.lost(rm.board, rm.botPiece) && rm.rng.nextBoolean()) {
            send(rm.c, mode(PlayerInteractionHandler.Action.GIVE_UP.getCode()));
            rm.end = End.LOSS;
            line(rm, QUIT);
            return;
        }
        int[] m = BotOmokAi.choose(rm.board, rm.botPiece, rm.rng, rm.width, MISS_PCT);
        if (m == null) {
            send(rm.c, mode(PlayerInteractionHandler.Action.REQUEST_TIE.getCode()));
            return;
        }
        OutPacket o = mode(PlayerInteractionHandler.Action.MOVE_OMOK.getCode());
        o.writeInt(m[0]);
        o.writeInt(m[1]);
        o.writeByte(rm.botPiece);
        send(rm.c, o);
        rm.board[m[1]][m[0]] = rm.botPiece;
        if (five(rm.board, m[0], m[1], rm.botPiece)) {
            rm.end = End.WIN;
        } else {
            rm.botTurn = false;
        }
    }

    static boolean five(int[][] b, int x, int y, int who) {
        int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int[] d : dirs) {
            int n = 1;
            for (int s = -1; s <= 1; s += 2) {
                for (int cx = x + s * d[0], cy = y + s * d[1]; cx >= 0 && cx < BotOmokAi.N && cy >= 0 && cy < BotOmokAi.N && b[cy][cx] == who; cx += s * d[0], cy += s * d[1]) {
                    n++;
                }
            }
            if (n >= 5) {
                return true;
            }
        }
        return false;
    }

    private static void seen(Room rm, int turn, int slot, long now) {
        if (turn == 0 && rm.first < 0) {
            return;
        }
        int id = rm.game.getCardId(slot);
        rm.mem.seen(slot, id);
        if (turn == 1) {
            rm.first = slot;
            rm.firstId = id;
        } else if (rm.game.getCardId(rm.first) == id) { // a pair: the picker goes on
            rm.mem.matched(rm.first, slot);
            rm.guestPairs++;
            rm.first = -1;
        } else {
            rm.first = -1;
            turn(rm, true, now);
        }
    }

    private static void pick(Room rm, boolean firstPick, long now) {
        if (!rm.playing || !rm.botTurn || !rm.game.isMatchInProgress()) {
            return;
        }
        int slot = firstPick ? rm.mem.first(rm.rng) : rm.mem.second(rm.first, rm.firstId, rm.rng);
        if (slot < 0) {
            return;
        }
        OutPacket o = mode(PlayerInteractionHandler.Action.SELECT_CARD.getCode());
        o.writeByte(firstPick ? 1 : 0);
        o.writeByte(slot);
        send(rm.c, o);
        int id = rm.game.getCardId(slot);
        rm.mem.seen(slot, id);
        if (firstPick) {
            rm.first = slot;
            rm.firstId = id;
            later(rm, now, think(rm, CARD_TURN_MS), t -> pick(rm, false, t));
        } else if (rm.game.getCardId(rm.first) == id) {
            rm.mem.matched(rm.first, slot);
            rm.botPairs++;
            rm.first = -1;
            if (rm.game.isMatchInProgress()) {
                turn(rm, true, now);
            }
        } else {
            rm.first = -1;
            rm.botTurn = false;
        }
    }

    private static void finish(Room rm, long now) {
        rm.playing = rm.botTurn = rm.queued = false;
        rm.due.clear();
        if (rm.end == null) {
            rm.end = rm.omok ? End.WIN : rm.botPairs > rm.guestPairs ? End.WIN : rm.botPairs < rm.guestPairs ? End.LOSS : End.TIE;
        }
        chat(rm, rm.end == End.WIN ? WON : rm.end == End.LOSS ? LOST : TIED, 60);
    }

    private static void answerTie(Room rm) {
        if (!rm.playing) {
            return;
        }
        boolean winning = rm.omok ? BotOmokAi.lost(rm.board, 3 - rm.botPiece) : rm.botPairs > rm.guestPairs;
        OutPacket o = mode(PlayerInteractionHandler.Action.ANSWER_TIE.getCode());
        o.writeByte(winning ? 0 : 1);
        send(rm.c, o);
        if (!winning) {
            rm.end = End.TIE;
        }
    }

    // ---- fame ----

    enum Fame { GIVEN, NOT_TODAY, NOT_THIS_MONTH, TOO_LOW }

    /** The real fame handler decides; this only reads the game's own verdict first and afterwards. */
    static Fame fame(Character bot, Character to, boolean up) {
        if (bot.getLevel() < FAME_MIN_LEVEL) {
            return Fame.TOO_LOW;
        }
        FameStatus st = bot.canGiveFame(to);
        if (st != FameStatus.OK) {
            return st == FameStatus.NOT_TODAY ? Fame.NOT_TODAY : Fame.NOT_THIS_MONTH;
        }
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(to.getObjectId());
        o.writeByte(up ? 1 : 0);
        FAME.handlePacket(BotPackets.in(o), bot.getClient());
        return Fame.GIVEN;
    }

    private static void talk(Room rm, String text, long now) {
        if (rm.kind == Kind.GAME || text == null || !ASK.matcher(text).find()) {
            return;
        }
        if (!POLITE.matcher(text).find() && !rm.nicely) {
            rm.nicely = true;
            line(rm, ASK_NICE);
            return;
        }
        boolean swap = SWAP.matcher(text).find();
        Character to = rm.guest;
        later(rm, now, think(rm, CARD_TURN_MS), t -> {
            if (to != rm.guest) {
                return;
            }
            Fame f = fame(rm.c, to, !DOWN.matcher(text).find());
            line(rm, f == Fame.GIVEN ? (swap ? BACK : DONE) : f == Fame.NOT_TODAY ? TODAY : f == Fame.NOT_THIS_MONTH ? MONTH : LOW);
        });
    }

    // ---- crafting: the NPC "sells" the sets as Casey's recipes ----

    /** Casey makes a Match Cards set from 15 Monster Cards, or an Omok set from pieces; the bot talks to him as the salon bots do. True when a set was made. */
    static boolean craft(Character c) {
        int pick = c.getItemQuantity(MONSTER_CARD, false) >= CRAFT_CARDS ? -1 : -2;
        for (int i = 0; i < OMOK_A.length && pick == -2; i++) {
            pick = enough(c, i) ? i : -2;
        }
        return pick != -2 && craft(c, pick);
    }

    /** Recipe -1 = Match Cards, else the Omok set index of the script; false unless he holds every material. */
    static boolean craft(Character c, int recipe) {
        if (c.getMapId() / 1000 != TABLE_MAP / 1000 || c.getMiniGame() != null || recipe >= 0 && !enough(c, recipe) || recipe < 0 && c.getItemQuantity(MONSTER_CARD, false) < CRAFT_CARDS) {
            return false;
        }
        NPC npc = c.getClient().getChannelServer().getMapFactory().getMap(TABLE_MAP).getNPCById(TABLE_NPC);
        if (npc == null) {
            return false;
        }
        Client cl = c.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        if (!nsm.start(cl, npc.getId(), npc.getObjectId(), null, c)) {
            return false;
        }
        nsm.action(cl, (byte) 1, (byte) 0, 0);
        if (recipe < 0) {
            nsm.action(cl, (byte) 1, (byte) 0, 5);
        } else {
            nsm.action(cl, (byte) 1, (byte) 0, 4);
            nsm.action(cl, (byte) 1, (byte) 0, 0);
            nsm.action(cl, (byte) 1, (byte) 0, recipe);
        }
        nsm.dispose(cl);
        return true;
    }

    private static boolean enough(Character c, int i) {
        return c.haveItem(ROOT) && c.getItemQuantity(OMOK_A[i], false) >= CRAFT_PIECES && c.getItemQuantity(OMOK_B[i], false) >= CRAFT_PIECES;
    }

    // ---- small helpers ----

    /** A think time for one move: from the client's flip-back beat to a third of the turn limit. */
    static long think(Room rm, long limit) {
        return HIDE_MS + (long) (rm.rng.nextDouble() * (limit / 3 - HIDE_MS));
    }

    private static void later(Room rm, long now, long ms, LongConsumer run) {
        rm.due.add(new Due(now + ms, run));
    }

    private static void line(Room rm, String[] pool) {
        String s = pool[rm.rng.nextInt(pool.length)];
        BotVoice.deliver(rm.c.getId(), s, 0, t -> {
            if (rm.c.getMiniGame() == rm.game) {
                OutPacket o = mode(PlayerInteractionHandler.Action.CHAT.getCode());
                o.writeString(t);
                send(rm.c, o);
            }
        });
    }

    /** Says a line with the chance (percent) his persona's talk trait allows. */
    private static void chat(Room rm, String[] pool, int pct) {
        if (rm.rng.nextInt(100) < pct * BotPersona.of(rm.c).talk() / 100) {
            line(rm, pool);
        }
    }

    private static OutPacket mode(byte m) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(m);
        return o;
    }

    private static void send(Character c, OutPacket o) {
        PI.handlePacket(BotPackets.in(o), c.getClient());
    }
}
