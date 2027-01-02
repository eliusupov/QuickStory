package server.bot.party;

import client.Character;
import net.server.world.Party;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotVoice;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import tools.PacketCreator;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A bot in a party with a real player: what the player asks (rules first, the model for free text) becomes one Order and one executor, and
 * the bot answers only once the action has started. Also says once when the leader's map does not suit him.
 */
public final class BotParty {
    public enum Order { FARM, FOLLOW, STAY, GO, BUFF, ERRAND, LEAVE, WHERE, LEVEL, YES, UNFOLLOW, GIVE } // append only: BotTalk stores the ordinal

    /** map: the destination for GO (-1 = named in the line). */
    public record Req(Order order, int map) {
    }

    static final long MODEL_MS = 3_000;
    static final long FARM_ACK_MS = 15_000; // behaviour: farm not started by now, he says so
    static final long OFFER_MS = 60_000;    // behaviour: a "yes" this soon after his offer takes it
    static final long ERRAND_MS = 75_000;
    static final int WEAK_GAP = 15;         // behaviour: every mob this many levels under him is not worth the time
    static Executor pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-party");
        t.setDaemon(true);
        return t;
    });

    private static final String LEAD = "^\\W*(?:(?:ok|okay|k|pls|plz|please|just|now|u|you|can|could|will|we|lets|let us|go|start)\\s+)*";
    private static final Pattern LEVEL = Pattern.compile("\\b(?:what|wat|whats|ur|your)\\b.*\\b(?:lvl|level)\\b|\\bhow (?:high|strong) (?:r|are) (?:u|you)\\b");
    private static final Pattern WHERE = Pattern.compile("\\bwhere (?:are|r) (?:u|you|ya)\\b|\\bwhere (?:u|ya) at\\b");
    private static final Pattern LEAVE = Pattern.compile("\\b(?:leave|quit|exit) (?:the |this |my |our )?party\\b|^\\W*(?:bye+|byebye|gtg|g2g|cya|seeya|see ya|got to go|gotta go)\\b");
    private static final Pattern ERRAND = Pattern.compile("\\bbrb\\b|\\bbe right back\\b|\\bgo (?:and )?(?:sell|shop|restock)\\b|\\bsell (?:your |ur |the )?(?:stuff|junk|loot|etc)\\b");
    private static final Pattern GIVE = Pattern.compile("\\b(?:give|gimme|drop|hand|bring)\\b.*\\b(?:pass|passes|coupons?|tickets?|keys?|cakes?|items?|them|those)\\b|^\\W*(?:passes|pass pls|passes pls)\\W*$");
    private static final Pattern UNFOLLOW = Pattern.compile("\\b(?:dont|do not|stop|quit|no|not)\\s*(?:follow|following|chasing|come|coming)\\b|\\bleave me alone\\b|\\bstop following\\b");
    private static final Pattern STAY = Pattern.compile(LEAD + "(?:stay|wait|hold on|hold up|dont move|stand still|stop)\\b");
    private static final Pattern FOLLOW = Pattern.compile(LEAD + "(?:follow|come|comeback|over here|get over here|join me|get here)\\b|\\bcome (?:here|over|to me)\\b|\\bfollow me\\b");
    private static final Pattern FARM = Pattern.compile(LEAD + "(?:farm|farming|train|training|hunt|hunting|grind|grinding|kill|killing|level|lvl|exp|xp)\\b");
    private static final Pattern BUFF = Pattern.compile("\\b(?:buff|heal|bless|haste|holy symbol|hs)\\b");
    private static final Pattern GO = Pattern.compile("(?:^|\\b(?:lets|let us|pls|plz|please|ok|can we|could we|we)\\s+)(?:go|head|travel|move|port|warp)\\s+(?:to\\s+)?(?!away|back|home|sell|shop|train|hunt|farm|kill|there|here|now|up|down|left|right|top|bottom)\\S");
    private static final Pattern YES = Pattern.compile("^\\W*(?:ok|okay|k|kk|yes|yea|yeah|ya|yep|sure|go|lets go|do it|pls|plz)\\W*$");
    private static final Pattern PARTYISH = Pattern.compile("\\b(?:farm|train|hunt|grind|kill|follow|come|stay|wait|go|head|leave|bye|buff|heal|sell|brb|where|lvl|level|map|town|party)\\b");
    private static final Pattern ORDER = Pattern.compile("\\b(FARM|FOLLOW|STAY|GO|BUFF|ERRAND|LEAVE|WHERE|LEVEL)\\b");

    /** party id -> places already offered by any bot of it: one offer per place for the whole party, whatever the answer. */
    private static final java.util.Map<Integer, java.util.Set<Integer>> OFFERED = new java.util.concurrent.ConcurrentHashMap<>();

    private final Bot b;
    private Order pending; // an order whose answer waits for the action to start
    private long pendingAt;
    private Character askedBy;
    private BotBrain.Chat askedIn = BotBrain.Chat.PARTY;
    private int offerMap = -1; // the map he suggested, taken by the next "ok"
    private long offerAt;
    private int judgedMap = -1;
    private long errandEnd;
    private long killsAtAsk;
    private long recruitAt; // he opened a party for a player who asked

    public BotParty(Bot b) {
        this.b = b;
    }

    /** Rules: null = not an order. */
    static Req read(String text) {
        String s = text.toLowerCase().replace("'", "").strip();
        if (LEVEL.matcher(s).find()) {
            return new Req(Order.LEVEL, -1);
        }
        if (WHERE.matcher(s).find()) {
            return new Req(Order.WHERE, -1);
        }
        if (LEAVE.matcher(s).find()) {
            return new Req(Order.LEAVE, -1);
        }
        if (ERRAND.matcher(s).find()) {
            return new Req(Order.ERRAND, -1);
        }
        if (BUFF.matcher(s).find()) {
            return new Req(Order.BUFF, -1);
        }
        if (GIVE.matcher(s).find()) {
            return new Req(Order.GIVE, -1);
        }
        if (UNFOLLOW.matcher(s).find()) {
            return new Req(Order.UNFOLLOW, -1);
        }
        if (STAY.matcher(s).find()) {
            return new Req(Order.STAY, -1);
        }
        if (FOLLOW.matcher(s).find()) {
            return new Req(Order.FOLLOW, -1);
        }
        if (GO.matcher(s).find()) {
            return new Req(Order.GO, -1);
        }
        if (FARM.matcher(s).find()) {
            return new Req(Order.FARM, -1);
        }
        return YES.matcher(s).matches() ? new Req(Order.YES, -1) : null;
    }

    private static final java.util.Map<String, Long> SAID = new java.util.concurrent.ConcurrentHashMap<>(); // party:line -> when said
    private static final long SAME_LINE_MS = 5_000;

    /** A real player of his party: the only one whose words move him. */
    public static boolean mine(Bot b, Character speaker) {
        Party p = b.bot == null ? null : b.bot.getParty();
        return p != null && speaker != null && !(speaker.getClient() instanceof server.bot.BotClient) && speaker.getParty() != null && speaker.getParty().getId() == p.getId();
    }

    /** True = taken, the brain never sees the line. */
    public static boolean heard(Bot b, Character speaker, String text, BotBrain.Chat chat) {
        if (!mine(b, speaker) || BotPqJoin.waiting(speaker.getId()) != null) { // a join run's bots take no orders until it is in
            return false;
        }
        Req r = read(text);
        if (r == null || r.order() == Order.YES && !b.party.offered() || r.order() == Order.GIVE && b.bot.getEventInstance() == null) { // outside a party quest a give is the brain's (give_item)
            return false;
        }
        pool.execute(() -> b.party.apply(r, speaker, chat, text));
        return true;
    }

    /** The model reads a party-sounding line the rules left; none, slow or down: the brain gets it. True = taken (the brain is told by us). */
    public static boolean fallback(Bot b, Character speaker, String text, BotBrain.Chat chat, Runnable brain) {
        if (!mine(b, speaker) || BotPqJoin.waiting(speaker.getId()) != null || !PARTYISH.matcher(text.toLowerCase()).find()) {
            return false;
        }
        pool.execute(() -> {
            Req r = null;
            try {
                String out = CompletableFuture.supplyAsync(() -> {
                    try {
                        return BotBrainLlm.ask(BotLlmGateway.Prio.DIRECT, null, MODEL_MS, "You read one chat line a Maple Story player says to his party mate and say what he wants the mate to do. "
                                + "Answer with ONE word: FARM (hunt monsters here), FOLLOW (come to him or follow), STAY (wait), GO (travel to a named map), BUFF (buff or heal him), "
                                + "ERRAND (go sell or restock, he is away), LEAVE (leave the party), WHERE (asks where he is), LEVEL (asks his level), NONE (anything else).", text, 20);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).get(MODEL_MS, TimeUnit.MILLISECONDS);
                Matcher m = ORDER.matcher(out.replaceAll("(?s)<think>.*?</think>", "").toUpperCase());
                r = m.find() ? new Req(Order.valueOf(m.group(1)), -1) : null;
            } catch (Exception e) {
                // slow or down: the brain
            }
            if (r == null) {
                brain.run();
            } else {
                b.party.apply(r, speaker, chat, text);
            }
        });
        return true;
    }

    void recruiting(long now) {
        recruitAt = now;
    }

    public boolean errand() {
        return errandEnd != 0;
    }

    boolean offered() {
        return offerMap >= 0 && BotClock.now() - offerAt < OFFER_MS;
    }

    /** The one place a request becomes an action; the answer is said when it has started. */
    void apply(Req r, Character by, BotBrain.Chat chat, String text) {
        Character me = b.bot;
        if (me == null) {
            return;
        }
        Order o = r.order();
        int map = r.map();
        if (o == Order.YES) {
            o = Order.GO;
            map = offerMap;
        }
        offerMap = -1;
        synchronized (Bot.class) {
            Character lead = b.leader() != null ? b.leader() : by;
            askedBy = by;
            askedIn = chat;
            switch (o) {
                case FARM -> farm(by, lead, chat);
                case FOLLOW -> follow(by, lead, chat);
                case STAY -> {
                    b.stay = true;
                    b.farmSpot = null;
                    b.travel.cancel();
                    errandEnd = 0;
                    say(by, chat, "k staying", o, 0, "started");
                }
                case GO -> go(by, chat, map >= 0 ? map : BotBrainLlm.mapNamed(text, me.getMapId()));
                case BUFF -> {
                    boolean ok = BotAlly.ask(b, by, text);
                    if (ok || text.toLowerCase().contains(me.getName().toLowerCase())) { // the party's other bots stay quiet
                        say(by, chat, ok ? "k" : "cant buff that", o, 0, ok ? "queued" : "cant");
                    }
                }
                case ERRAND -> errand(by, chat);
                case LEAVE -> {
                    if (me.getEventInstance() != null) { // owner: never out of a party quest
                        say(by, chat, "after the pq", o, 0, "in a pq");
                        return;
                    }
                    say(by, chat, "cya", o, 0, "left party");
                    Party p = me.getParty();
                    if (p != null) {
                        BotEvents.emit(me, BotEvents.Kind.PARTY, 0, p.getLeaderId(), 0, 0);
                        BotTalk.why("asked to leave by " + by.getName());
                        Party.leaveParty(p, me.getClient());
                    }
                    b.stay = false;
                    b.farmSpot = null;
                    b.lead(null);
                }
                case GIVE -> {
                    if (BotKpq.runItems(me) > 0 && by.getMap() == me.getMap()) {
                        b.kpq.giveTo = by;
                        say(by, chat, "here", o, 0, "started");
                    } else if (text.toLowerCase().contains(me.getName().toLowerCase())) { // the party's other bots stay quiet
                        say(by, chat, BotKpq.runItems(me) > 0 ? "come to my map" : "i got none", o, 0, "none");
                    }
                }
                case UNFOLLOW -> {
                    b.stay = false;
                    b.circuit.follow = false;
                    b.travel.cancel();
                    say(by, chat, "k", o, 0, "started");
                }
                case WHERE -> say(by, chat, me.getMap() == by.getMap() ? "right here" : "in " + me.getMap().getMapName(), o, 0, "answered");
                case LEVEL -> say(by, chat, "lvl " + me.getLevel() + " " + server.bot.JobFamily.display(me.getJob()).toLowerCase().replace('_', ' '), o, 0, "answered");
                default -> {
                }
            }
        }
    }

    private void farm(Character by, Character lead, BotBrain.Chat chat) {
        b.stay = false;
        b.farmSpot = null;
        b.circuit.follow = false;
        b.farm = true;
        errandEnd = 0;
        if (by.getMap() != b.bot.getMap()) {
            send(by.getMapId());
            b.follow.queue.clear();
            pend(Order.FARM, by, chat);
            return;
        }
        if (by.getMap().isTown() || by.getMap().getAllMonsters().isEmpty()) {
            offer(by, chat, "no mobs here", Order.FARM);
            return;
        }
        pend(Order.FARM, by, chat);
    }

    private void follow(Character by, Character lead, BotBrain.Chat chat) {
        b.stay = false;
        b.farmSpot = null;
        b.circuit.follow = true;
        errandEnd = 0;
        if (b.leader() == null) {
            b.lead(by);
        }
        b.follow.queue.clear();
        if (by.getMap() != b.bot.getMap() && (b.follow.mate(by) || b.bot.getEventInstance() != null) && by.getEventInstance() == b.bot.getEventInstance()) {
            b.follow.followMapChange(by); // his player's party, or a map of their run (no walking route leads in): he is warped
        } else if (by.getMap() != b.bot.getMap()) {
            if (!trip(by.getMapId())) {
                say(by, chat, "cant get there", Order.FOLLOW, by.getMapId(), "no route");
                return;
            }
        } else {
            b.engage.returning = true;
        }
        say(by, chat, "omw", Order.FOLLOW, by.getMapId(), "started");
    }

    private void go(Character by, BotBrain.Chat chat, int map) {
        if (map < 0 && b.bot.getEventInstance() != null) { // "go do the pq" in a run: back to his part of the stage
            b.stay = false;
            b.farmSpot = null;
            b.circuit.follow = false;
            b.travel.cancel();
            errandEnd = 0;
            say(by, chat, "k", Order.GO, -1, "back to the run");
            return;
        }
        if (map < 0) {
            say(by, chat, "which map?", Order.GO, -1, "no map");
            return;
        }
        if (b.bot.getEventInstance() != null && map != b.bot.getMapId()) {
            say(by, chat, "after the pq", Order.GO, map, "in a pq");
            return;
        }
        b.stay = false;
        b.farmSpot = null;
        errandEnd = 0;
        if (map == b.bot.getMapId() || !trip(map)) {
            say(by, chat, map == b.bot.getMapId() ? "im here already" : "cant get there", Order.GO, map, "not started");
            return;
        }
        say(by, chat, "ok going", Order.GO, map, "started");
    }

    private void errand(Character by, BotBrain.Chat chat) {
        if (b.inPq()) { // owner: no shop run from there, the potion shop command serves him where he stands
            b.shopper.restock(b.bot);
            say(by, chat, "k", Order.ERRAND, b.bot.getMapId(), "buys in place");
            return;
        }
        int town = b.bot.getMap().isTown() ? b.bot.getMapId() : b.bot.getMap().getReturnMapId();
        if (town != b.bot.getMapId() && !trip(town)) {
            say(by, chat, "cant get to town", Order.ERRAND, town, "no route");
            return;
        }
        errandEnd = BotClock.now() + ERRAND_MS;
        b.shopper.restock(b.bot);
        say(by, chat, "k brb", Order.ERRAND, town, "started");
    }

    private boolean trip(int map) {
        if (BotTravelMap.route(b.bot.getMapId(), map, true) == null) {
            return false;
        }
        send(map);
        return true;
    }

    private int sent = -1; // the map a player last sent him to

    public void send(int map) {
        sent = map;
        b.travel.to(map);
    }

    public boolean sentTo(int map) {
        return sent == map;
    }

    private void pend(Order o, Character by, BotBrain.Chat chat) {
        pending = o;
        pendingAt = BotClock.now();
        killsAtAsk = b.stats.killsEver;
    }

    /** Tick thread: answers an order once it started, ends an errand, judges the leader's map. */
    public void tick(long now) {
        Character me = b.bot;
        if (me == null || me.getParty() == null) {
            pending = null;
            errandEnd = 0;
            recruitAt = 0;
            return;
        }
        if (recruitAt != 0 && me.getParty().getMembers().size() > 1) {
            recruitAt = 0;
        } else if (BotRecruit.abandoned(me.getParty(), recruitAt, now)) {
            recruitAt = 0;
            Party.leaveParty(me.getParty(), me.getClient());
            return;
        }
        if (pending == Order.FARM && askedBy != null) {
            if (b.engage.fighting || b.stats.killsEver > killsAtAsk) {
                pending = null;
                say(askedBy, askedIn, "k", Order.FARM, me.getMapId(), "started");
            } else if (now - pendingAt > FARM_ACK_MS && !b.travel.active()) {
                pending = null;
                say(askedBy, askedIn, "nothing to hit here rn", Order.FARM, me.getMapId(), "no mobs");
            }
        }
        if (errandEnd != 0 && now >= errandEnd && !b.travel.active()) {
            errandEnd = 0;
            Character lead = b.leader();
            if (lead != null && lead.getMapId() != me.getMapId()) {
                trip(lead.getMapId());
            }
        }
        judge(me, now);
    }

    /** He is on the leader's map: once per map he says when it is too strong, or too easy, and offers a better one. */
    private void judge(Character me, long now) {
        Character lead = b.leader();
        if (lead == null || lead.getMap() != me.getMap() || me.getMapId() == judgedMap || me.getMap().isTown() || errandEnd != 0 || b.travel.active()) {
            return;
        }
        judgedMap = me.getMapId();
        int mapId = judgedMap;
        int partyId = me.getParty().getId();
        pool.execute(() -> {
            try {
                BotTravel.Fighter f = BotTravel.Fighter.of(me);
                BotTravel.Node n = BotTravelMap.node(mapId);
                if (n.mobs().isEmpty()) {
                    return;
                }
                boolean tough = BotTravelMap.score(n, f, BotTravelMap::mob) <= 0;
                boolean weak = !tough && n.mobs().stream().allMatch(id -> BotTravelMap.mob(id).level() < me.getLevel() - WEAK_GAP);
                if ((tough || weak) && OFFERED.computeIfAbsent(partyId, k -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(mapId)) {
                    offer(lead, BotBrain.Chat.PARTY, tough ? "too strong for me here" : "too easy for me here", null);
                }
            } catch (RuntimeException e) {
                // a map he cannot judge: he stays
            }
        });
    }

    private void offer(Character to, BotBrain.Chat chat, String why, Order o) {
        Character me = b.bot;
        int here = me.getMapId();
        java.util.List<Integer> alt = BotTravelMap.trainingMaps(here, BotTravel.Fighter.of(me), false, m -> m == here, 1);
        String line = why;
        if (!alt.isEmpty()) {
            offerMap = alt.get(0);
            offerAt = BotClock.now();
            line += ", " + me.getClient().getChannelServer().getMapFactory().getMap(alt.get(0)).getMapName() + "?";
        }
        say(to, chat, line, o == null ? Order.GO : o, alt.isEmpty() ? -1 : alt.get(0), "offer");
    }

    /** One line in the chat he was asked in, with the order and what came of it in bot_talk. */
    private void say(Character to, BotBrain.Chat chat, String text, Order o, int map, String outcome) {
        Character me = b.bot;
        if (me == null || to == null) {
            return;
        }
        long now = BotClock.now();
        if (SAID.size() > 10_000) {
            SAID.clear(); // ponytail: crude bound, entries only matter for 5 s
        }
        if (chat == BotBrain.Chat.PARTY && me.getParty() != null && SAID.merge(me.getParty().getId() + ":" + text, now, (was, t) -> t - was < SAME_LINE_MS ? was : t) != now) {
            return; // a mate already said it: the party answers an order once, not in a chorus
        }
        BotEvents.emit(me, BotEvents.Kind.CHAT_OUT, chat.ordinal(), 0, 0, 0, text);
        BotTalk.how("party " + o.name().toLowerCase() + ": " + outcome);
        BotVoice.deliver(me.getId(), text, 0, s -> {
            BotTalk.emit(me, to, BotTalk.Kind.SAY, BotTalk.Chan.valueOf(chat.name()), o.ordinal(), map, 0, s, "party " + o.name().toLowerCase() + ": " + outcome);
            switch (chat) {
                case PARTY -> {
                    if (to.getParty() != null && to.getWorldServer() != null) {
                        to.getWorldServer().partyChat(to.getParty(), s, me.getName());
                    }
                }
                case WHISPER -> {
                    if (BotVoice.mayWhisper(me, to)) {
                        to.sendPacket(PacketCreator.getWhisperReceive(me.getName(), me.getClient().getChannel() - 1, false, s));
                    }
                }
                default -> me.getMap().broadcastMessage(PacketCreator.getChatText(me.getId(), s, false, 0));
            }
        });
    }
}
