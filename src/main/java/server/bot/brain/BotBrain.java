package server.bot.brain;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import net.server.Server;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotUptime;
import server.bot.BotEvents;
import server.bot.BotTalk;
import server.bot.shop.BotItems;
import server.bot.move.BotNav;
import server.bot.shop.BotShop;
import server.bot.shop.BotShopData;
import server.life.Monster;
import server.ItemInformationProvider;
import tools.PacketCreator;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owner's chat (map, party, buddy, guild, whisper) -> local LLM (LM Studio) -> one action from a fixed list -> reply in the same chat. */
public final class BotBrain {
    /** Where he is as a player reads it: the map with its area (Map.wz streetName) and the world, e.g. "Henesys Hunting Ground I (Victoria Road), world Scania". */
    public static String where(Character bot) {
        String street = bot.getMap().getStreetName();
        int w = bot.getWorld();
        return bot.getMap().getMapName() + (street == null || street.isBlank() ? "" : " (" + street + ")")
                + (w >= 0 && w < constants.game.GameConstants.WORLD_NAMES.length ? ", world " + constants.game.GameConstants.WORLD_NAMES[w] : "");
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotBrain.class);
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-brain");
        t.setDaemon(true);
        return t;
    });

    private static final int FULL_AFTER_LINES = 4; // a stranger 2 turns deep gets the full prompt
    private static final long REPLY_DEADLINE_MS = 8_000, WHISPER_DEADLINE_MS = 20_000; // an answer later than this is not sent
    private static final String[] UNSURE = {"?", "hm", "wat", "huh", "idk"};
    private static final int NOTES_MAX_CHARS = 8000; // about 2k tokens
    private final AtomicReference<Message> pending = new AtomicReference<>();
    private final Bot self;
    public List<Integer> labels = List.of(); // platform ids behind P1, P2, ... of the last prompt
    public Chat via = Chat.PARTY; // where the bot answers; only touched on the bot-brain thread
    public Character speaker; // who he answers; only touched on the bot-brain thread
    public static final long ORDER_MS = 180_000; // an order from a stranger holds this long after his last chat
    private volatile Character orderBy; // the stranger whose order holds (null: none, or the order is a party member's or buddy's)
    private volatile long orderAt;

    /** The kind of chat spoken in; the bot answers in the same one. */
    public enum Chat { MAP, PARTY, BUDDY, GUILD, WHISPER }

    private record Message(String text, Chat via, Character speaker, long at) {
    }

    /** arg: map id / item name or id / note / spoken text; say: what the bot answers. */
    public record Action(String action, String arg, int qty, String say, Map<String, String> args, String mem) {
        public Action(String action, String arg, int qty, String say) {
            this(action, arg, qty, say, Map.of(), "");
        }

        public String arg(String name) {
            return args.getOrDefault(name, "");
        }
    }

    public BotBrain(Bot self) {
        this.self = self;
    }

    public void onChat(Character from, String text, Chat chat) {
        if (from.getClient() instanceof BotClient) {
            return; // only real players reach the model; bots talk in templates
        }
        boolean why = self.bot() != null && BotWhy.answer(self.bot().getId(), from.getId(), text, false) != null; // he asks why the bot started this: the deal has no answer
        if (!why && self.bot() != null && server.bot.shop.BotDeal.hasSession(self.bot(), from) && !server.bot.shop.BotTradeChat.talk(self.bot(), from, text, chat)) {
            return; // a deal is open with him: the session has every trade line (talk goes on to the model)
        }
        answer(from, text, chat);
    }

    /**
     * The model answers this line whatever deal is open (the deal had no move for it). A player often types a thought over several lines: he reads
     * them together, 3-10 s after the last one, as one message.
     */
    public void answer(Character from, String text, Chat chat) {
        spoke(from);
        Message m = pending.updateAndGet(p -> new Message(p != null && p.speaker() == from ? p.text() + " " + text : text, chat, from, System.currentTimeMillis()));
        Runnable go = () -> {
            if (pending.compareAndSet(m, null)) { // no newer line came while he waited
                begin(new Message(m.text(), m.via(), m.speaker(), System.currentTimeMillis()));
            }
        };
        if (server.bot.BotClock.manual()) {
            POOL.execute(go);
        } else {
            GATHER.schedule(() -> POOL.execute(go), java.util.concurrent.ThreadLocalRandom.current().nextLong(GATHER_MIN_MS, GATHER_MAX_MS + 1), java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }

    private static final long GATHER_MIN_MS = 3_000, GATHER_MAX_MS = 10_000;
    private static final java.util.concurrent.ScheduledExecutorService GATHER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "bot-brain-gather");
        t.setDaemon(true);
        return t;
    });

    /** Sets who he answers and in which chat; the bot-brain thread only. */
    private void aim(Message m, List<Integer> labs) {
        via = m.via();
        speaker = m.speaker();
        labels = labs;
        org.slf4j.MDC.put("bot", self.bot() == null ? "" : self.bot().getName());
    }

    private static final long CLOSER_MS = 60_000;
    private int closerWho;
    private long closerAt;

    private void begin(Message m) {
        Character me = self.bot();
        aim(m, labels);
        try {
            BotEvents.emit(me, BotEvents.Kind.CHAT_IN, m.speaker().getId(), m.via().ordinal(), 0, 0, m.text());
            if (me == null) {
                return;
            }
            String coupons = server.bot.party.BotKpq.couponReply(me, m.text());
            if (coupons != null) {
                remember("him: " + m.text());
                reply(coupons, m.at(), "rules: coupon");
                return;
            }
            BotRelation.meet(me.getId(), m.speaker());
            BotMemory.seen(me.getId(), m.speaker().getId(), m.speaker().getName(), m.speaker().getLevel(), server.bot.JobFamily.display(m.speaker().getJob()), me.getMap().getMapName());
            BotMemory.heard(me.getId(), m.speaker().getId(), m.text());
            if (BotGate.closer(m.text())) {
                boolean again = closerWho == m.speaker().getId() && m.at() - closerAt < CLOSER_MS;
                closerWho = m.speaker().getId();
                closerAt = m.at();
                if (again) {
                    remember("him: " + m.text());
                    return;
                }
            } else {
                closerWho = 0;
            }
            String why = BotWhy.answer(me.getId(), m.speaker().getId(), m.text(), false);
            if (why != null) {
                remember("him: " + m.text());
                reply(why, m.at(), "rule: why");
                return;
            }
            BotGate.Reading gate = BotGate.read(m.text(), BotRelation.get(me.getId(), m.speaker().getId()).known(), java.util.concurrent.ThreadLocalRandom.current());
            if (!gate.needsModel()) { // an exact greeting, thanks or brb: scripted, no model
                remember("him: " + m.text());
                reply(gate.reply(), m.at(), "rule: " + gate.intent());
                return;
            }
            boolean shortPrompt = isStranger(me, m.speaker()) && BotConvo.lines(me.getId(), m.speaker().getId()).size() < FULL_AFTER_LINES;
            String system = prompt(me, m.text());
            List<Integer> labs = labels;
            BotLlmGateway.Prio prio = m.speaker().getTrade() != null || me.getTrade() != null ? BotLlmGateway.Prio.TRADE
                    : BotLlmGateway.Prio.DIRECT; // a real player's line reaches one bot only (BotHooks), so it is always worth an answer
            boolean trading = prio == BotLlmGateway.Prio.TRADE;
            long deadline = trading ? BotBrainLlm.TRADE_MS : m.via() == Chat.WHISPER ? WHISPER_DEADLINE_MS : REPLY_DEADLINE_MS;
            BotBrainLlm.gateway.submit(prio, me.getId() + "/" + m.speaker().getId(), deadline,
                    budget -> BotBrainLlm.withEffort(trading ? BotBrainLlm.TRADE_EFFORT : null,
                            () -> BotBrainLlm.askValid(system, m.text(), me, labs, budget, shortPrompt ? BotBrainLlm.SHORT_TOKENS : BotBrainLlm.FULL_TOKENS)))
                    .whenCompleteAsync((content, err) -> done(m, labs, prio, content, err), POOL);
        } catch (Exception e) {
            log.info("[bot {}] chat: failed: {}", me == null ? "" : me.getName(), e.toString());
            fallback(m);
        } finally {
            org.slf4j.MDC.remove("bot");
        }
    }

    private void done(Message m, List<Integer> labs, BotLlmGateway.Prio prio, String content, Throwable err) {
        Character me = self.bot();
        aim(m, labs);
        try {
            int took = (int) (System.currentTimeMillis() - m.at());
            BotEvents.emit(me, BotEvents.Kind.LLM, took, (int) BotBrainLlm.gateway.lastWaitMs(), content == null || content.isBlank() ? 0 : 1, prio.ordinal());
            if (err != null || content == null) {
                log.info("[bot {}] chat: no answer: {}", me == null ? "" : me.getName(), err == null ? "empty" : err.toString());
                if (!(err instanceof BotLlmGateway.Unavailable u && u.silent)) {
                    fallback(m); // a late or overtaken answer is dropped in silence; a model that is down uses the pool
                }
                return;
            }
            act(m.text(), content, m.at());
        } catch (Exception e) {
            log.info("[bot {}] chat: failed: {}", me == null ? "" : me.getName(), e.toString());
            fallback(m);
        } finally {
            org.slf4j.MDC.remove("bot");
        }
    }

    /** The model is down, slow or broken: a short pool line in a direct chat, silence in ambient map chat. Never an error text. */
    private void fallback(Message m) {
        Character me = self.bot();
        String why = me == null || m.speaker() == null ? null : BotWhy.answer(me.getId(), m.speaker().getId(), m.text(), true);
        if (why != null) {
            reply(why, m.at(), "rule: why");
            return;
        }
        if (m.via() != Chat.MAP || self.leader() == m.speaker()) {
            reply(UNSURE[java.util.concurrent.ThreadLocalRandom.current().nextInt(UNSURE.length)], m.at(), "pool: model down or unusable");
        }
    }

    /** Synchronous, for tests and evals. */
    public void handle(String text) throws Exception {
        Character bot = self.bot();
        if (bot == null) {
            return;
        }
        String coupons = server.bot.party.BotKpq.couponReply(bot, text);
        if (coupons != null) {
            remember("him: " + text);
            reply(coupons, 0, "rules: coupon");
            return;
        }
        long asked = System.nanoTime();
        String content = BotBrainLlm.askValid(prompt(bot, text), text, bot, labels);
        BotEvents.emit(bot, BotEvents.Kind.LLM, (int) ((System.nanoTime() - asked) / 1_000_000), 0, content.isBlank() ? 0 : 1, 0);
        act(text, content, 0);
    }

    private void act(String text, String content, long at) throws Exception {
        Character bot = self.bot();
        if (bot == null || content.replaceAll("(?s)<think>.*?</think>", "").isBlank()) {
            return; // empty answer: say nothing
        }
        remember("him: " + text);
        Action a = BotBrainLlm.parse(content);
        if (a == null) {
            log.info("[bot {}] chat: unusable LLM answer: {}", bot.getName(), content.replaceAll("\\s+", " "));
            fallback(new Message(text, via, speaker, at));
            return;
        }
        if (!a.mem().isBlank() && speaker != null) {
            BotMemory.learned(bot.getId(), speaker.getId(), a.mem());
        }
        String how = null;
        boolean spoken = false; // the trade driver already said the line
        String say = a.say().strip();
        say = say.replaceAll("(?i)^(ack|acknowledged|understood|roger|affirmative)\b[,.!:\s]*", ""); // servant words a player never uses
        say = BotBrainLlm.noCodeNames(say);
        if (say.matches("(?is).*\\b(ai|bot|assistant|language model)\\b.*")) { // a player would not say that
            say = new String[]{"lol no", "nope", "wat? no", "no lol"}[java.util.concurrent.ThreadLocalRandom.current().nextInt(4)];
        } else if (BotVoice.rejects(say)) { // assistant register, a dash, a long sentence: an order is still acknowledged, chit-chat gets silence
            say = a.action().equals("say") ? "" : "k";
        }
        if (!Set.of("say", "give_item", "restock", "remember", "leave", "go_to_map").contains(a.action()) && !BotTools.TOOLS.contains(a.action())) {
            self.travel.cancel(); // an order that is not a trip ends the trip
        }
        ordered(a.action(), speaker);
        switch (a.action()) {
            case "follow" -> {
                self.farmSpot = null;
                self.stay = false;
                self.circuit.follow = true;
                if (speaker != null) {
                    self.lead(speaker);
                    self.strangers.bringTo(speaker); // from another map: like the gm warp-to-player command
                    self.follow.followMapChange(speaker); // warps him to the leader, then he copies moves again
                }
            }
            case "stay" -> {
                self.farmSpot = null;
                self.stay = true;
            }
            case "farm_here" -> {
                self.stay = false;
                self.circuit.follow = false;
                self.farmSpot = new java.awt.Point(bot.getPosition());
            }
            case "farm_map" -> {
                self.stay = false;
                self.farmSpot = null;
                self.circuit.follow = false;
            }
            case "go", "go_platform" -> say = goTo(bot, a, say);
            case "go_to_map" -> {
                if (bot.getEventInstance() != null) { // owner: never out of a party quest
                    say = "after the pq";
                    break;
                }
                synchronized (Bot.class) {
                    self.stay = false;
                    self.farmSpot = null;
                    self.party.send(Integer.parseInt(a.arg().trim())); // askValid made it an id; he walks or uses @goto
                }
            }
            case "leave" -> self.strangers.leave(speaker);
            case "free" -> release(speaker);
            case "give_item" -> say = give(bot, a);
            case "invite_party", "accept_party", "leave_party", "add_buddy", "open_trade", "quote", "offer", "counter", "accept_deal", "decline", "put_item", "put_mesos", "ask_clarify" -> {
                server.bot.shop.BotDeal.MODEL_MS.set(at == 0 ? 0 : System.currentTimeMillis() - at); // the model's wait is part of his typing time
                BotTools.Out out;
                try {
                    out = BotTools.run(new BotToolHands(bot, speaker), a, say);
                } finally {
                    server.bot.shop.BotDeal.MODEL_MS.remove();
                }
                say = out.say();
                how = out.how();
                spoken = out.spoken();
            }
            case "restock" -> self.shopper.restock(bot);
            case "remember" -> {
                String old = BotData.notes(bot.getId());
                String all = (old == null ? "" : old) + "- " + a.arg().replace('\n', ' ') + "\n";
                BotData.notes(bot.getId(), all);
                if (all.length() > NOTES_MAX_CHARS) { // the plan line (BotSolo) is not a note: it is kept; of the notes the newest fit
                    String plan = all.lines().filter(l -> l.startsWith("plan:")).map(l -> l + "\n").collect(java.util.stream.Collectors.joining());
                    java.util.List<String> rest = all.lines().filter(l -> !l.startsWith("plan:")).toList();
                    int from = rest.size();
                    for (int len = plan.length(); from > 0 && len + rest.get(from - 1).length() + 1 <= NOTES_MAX_CHARS; from--) {
                        len += rest.get(from - 1).length() + 1;
                    }
                    BotData.notes(bot.getId(), plan + String.join("\n", rest.subList(from, rest.size())) + "\n");
                }
            }
            default -> say = a.arg().isBlank() ? say : a.arg(); // "say"
        }
        log.info("[bot {}] chat: \"{}\" -> {} {} -> {}", bot.getName(), text, a.action(), a.arg(), say);
        if (spoken) {
            remember("me: " + say);
            return;
        }
        reply(say, at, how != null ? how : "llm intent=" + a.action() + (a.arg().isBlank() || a.action().equals("say") ? "" : " " + a.arg()));
    }

    public void spoke(Character from) {
        if (from == orderBy) {
            orderAt = BotClock.now();
        }
    }

    /** An action of `who`: a lasting order of a stranger starts the ORDER_MS clock, any other order (or `say`-less change) forgets it. */
    public void ordered(String action, Character who) {
        if (Set.of("say", "give_item", "restock", "remember").contains(action) || BotTools.TOOLS.contains(action)) {
            return;
        }
        boolean lasting = Set.of("follow", "stay", "farm_here", "go", "go_platform", "go_to_map").contains(action);
        orderBy = lasting && who != null && stranger(self.bot(), who) ? who : null;
        orderAt = BotClock.now();
    }

    /** Released: back to his own life (training, town, shopping). */
    private void release(Character who) {
        synchronized (Bot.class) {
            self.stay = false;
            self.farmSpot = null;
            self.circuit.follow = false;
            if (who != null && self.ownLeader() == who) {
                self.lead(null);
            }
        }
    }

    /** Neither in his party nor on his buddy list, and not the owner he already leads. */
    private boolean stranger(Character bot, Character who) {
        if (self.ownLeader() == who && orderBy != who) {
            return false;
        }
        boolean party = bot.getParty() != null && who.getParty() != null && bot.getParty().getId() == who.getParty().getId();
        return !party && !bot.getBuddylist().containsVisible(who.getId());
    }

    /** Tick thread: an order a stranger gave ends when he leaves the map (a follow order goes with him) or after ORDER_MS without chat from him. */
    public void expire(long now) {
        Character who = orderBy;
        if (who != null && (now - orderAt > ORDER_MS || self.ownLeader() != who && who.getMap() != self.bot().getMap())) {
            orderBy = null;
            release(who);
        }
    }

    /** Walks to a platform (a Pn label or a direction) and farms it. */
    public String goTo(Character bot, Action a, String say) {
        BotNav nav = BotNav.of(bot.getMap());
        Point pos = bot.getPosition();
        int here = nav == null ? -1 : nav.platformAt(pos);
        if (here < 0) {
            return "cant get there rn";
        }
        List<BotNav.Plat> ps = nav.near(here, pos, 30);
        ps = ps.subList(1, ps.size());
        BotNav.Plat to;
        String dir = a.arg().trim().toLowerCase();
        if (dir.equals("top") || dir.equals("bottom")) { // highest / lowest platform he can reach, by height, not by the nearest-first list
            to = extreme(nav, here, dir.equals("top"));
        } else if (a.action().equals("go")) {
            to = BotNav.toward(ps, pos, dir);
        } else {
            int i = Integer.parseInt(a.arg().replaceAll("\\D", "")) - 1;
            to = i >= 0 && i < labels.size() ? nav.plats.get(labels.get(i)) : null;
            to = to != null && to.id() != here && nav.bfs(here).containsKey(to.id()) ? to : null;
        }
        if (to == null) {
            return "cant get there from here";
        }
        self.stay = false;
        self.farmSpot = null; // a one-off move: after it he goes on round the map
        self.circuit.goTo(bot.getMapId(), to.id());
        return say;
    }

    /** The highest (top) or lowest reachable platform wide enough to fight on, other than `here`; null when he is already there. */
    public static BotNav.Plat extreme(BotNav nav, int here, boolean top) {
        BotNav.Plat best = nav.plats.get(here);
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        for (BotNav.Plat p : nav.plats.values()) {
            if (reach.containsKey(p.id()) && p.x2() - p.x1() >= 60 && (top ? p.y() < best.y() : p.y() > best.y())) {
                best = p;
            }
        }
        return best.id() == here ? null : best;
    }

    private String give(Character bot, Action a) {
        if (speaker == null || speaker.getMap() != bot.getMap()) {
            return "where r u";
        }
        if (stranger(bot, speaker)) {
            return "nope";
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (InventoryType type : List.of(InventoryType.USE, InventoryType.ETC, InventoryType.SETUP, InventoryType.EQUIP)) {
            Inventory inv = bot.getInventory(type);
            for (short s = 1; s <= inv.getSlotLimit(); s++) {
                Item it = inv.getItem(s);
                if (it != null && (a.arg().equals(String.valueOf(it.getItemId()))
                        || ii.getName(it.getItemId()).equalsIgnoreCase(a.arg()))) {
                    short qty = (short) Math.max(1, Math.min(a.qty(), it.getQuantity()));
                    InventoryManipulator.drop(bot.getClient(), type, s, qty);
                    BotTalk.emit(bot, speaker, BotTalk.Kind.GIFT, BotTalk.Chan.WORLD, it.getItemId(), qty, 0, "dropped " + qty + "x " + ii.getName(it.getItemId()) + " (" + it.getItemId() + ")", "asked in chat");
                    return a.say().isBlank() ? "dropped " + ii.getName(it.getItemId()) : a.say();
                }
            }
        }
        return "dont have any";
    }

    private void remember(String line) {
        Character bot = self.bot();
        if (bot != null && speaker != null) {
            BotConvo.add(bot.getId(), speaker.getId(), line);
        }
    }

    /** at: when his line arrived (0 = now); the typing delay starts from there. */
    private void reply(String text, long at, String how) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (speaker != null && self.bot() != null) {
            text = server.bot.shop.BotReply.vet(self.bot(), speaker, text);
        }
        remember("me: " + text);
        BotEvents.emit(self.bot(), BotEvents.Kind.CHAT_OUT, via == null ? 0 : via.ordinal(), 0, 0, 0, text);
        Character to = speaker;
        Character bot = self.bot();
        Chat chat = via;
        if (to == null || bot == null) {
            return;
        }
        BotVoice.deliver(bot.getId(), text, at == 0 ? 0 : System.currentTimeMillis() - at, s -> {
            BotTalk.emit(bot, to, BotTalk.Kind.SAY, BotTalk.Chan.valueOf(chat.name()), 0, 0, 0, s, how);
            switch (chat) {
                case MAP -> bot.getMap().broadcastMessage(PacketCreator.getChatText(bot.getId(), s, false, 0));
                case PARTY -> {
                    if (to.getParty() != null) {
                        to.getWorldServer().partyChat(to.getParty(), s, bot.getName());
                    }
                }
                case BUDDY -> to.getWorldServer().buddyChat(new int[]{to.getId()}, bot.getId(), bot.getName(), s);
                case GUILD -> Server.getInstance().guildChat(to.getGuildId(), bot.getName(), bot.getId(), s);
                case WHISPER -> {
                    if (BotVoice.mayWhisper(bot, to)) {
                        to.sendPacket(PacketCreator.getWhisperReceive(bot.getName(), bot.getClient().getChannel() - 1, false, s));
                    }
                }
            }
        });
    }

    private boolean isStranger(Character bot, Character from) {
        return from != null && from != self.leader() && !bot.isPartyMember(from);
    }

    /** The persona block: name, level, job, and who he is and how he types (BotPersona via BotVoice). Static for a bot except the level; every voice trait comes from BotVoice so the line and the voice layer agree. */
    static String who(Character bot) {
        return bot.getName() + ", a level " + bot.getLevel() + " " + server.bot.JobFamily.display(bot.getJob()) + ". " + BotVoice.describe(bot.getId());
    }

    private String prompt(Character bot, String line) throws Exception {
        Character from = speaker;
        boolean stranger = isStranger(bot, from);
        Deque<String> history = new ArrayDeque<>(from == null ? List.of() : BotConvo.lines(bot.getId(), from.getId()));
        String trade = from == null ? "" : server.bot.shop.BotDeal.tradeFacts(bot, from);
        String deal = from == null || !trade.isEmpty() ? "" : server.bot.shop.BotDeal.chatFacts(bot, from);
        String known = from == null ? "" : "He is level " + from.getLevel() + " " + server.bot.JobFamily.display(from.getJob()) + ". " + BotRelation.get(bot.getId(), from.getId()).line(BotUptime.now()) + BotWhy.fact(bot.getId(), from.getId());
        int train = self.solo.map();
        String memory = from == null ? "" : BotMemory.recall(bot.getId(), from.getId(), line);
        String thread = from == null || from.getClient() instanceof BotClient ? "" : server.bot.shop.BotReply.context(bot, from);
        if (!thread.isEmpty() && thread.contains("SAID:")) {
            history.clear(); // the thread's lines, both channels, replace the brain's own
        }
        String who = who(bot);
        if (stranger && history.size() < FULL_AFTER_LINES) {
            labels = List.of();
            StringBuilder f = new StringBuilder("FACTS (the only true things about you): level " + bot.getLevel() + " " + server.bot.JobFamily.display(bot.getJob()) + ". Map " + where(bot) + ", channel " + bot.getClient().getChannel()
                    + ". HP " + bot.getHp() * 100 / Math.max(1, bot.getCurrentMaxHp()) + "%. Doing: " + (self.mode().isEmpty() ? "farming" : self.mode()) + ".");
            if (train >= 0) {
                f.append(" You train at ").append(bot.getClient().getChannelServer().getMapFactory().getMap(train).getMapName()).append('.');
            }
            f.append(' ').append(known);
            return BotBrainLlm.systemShort(who, f + (trade.isEmpty() ? "" : "\nTrade window (true, from the server): " + trade) + (deal.isEmpty() ? "" : "\nYour deal chat with him (true, from the server): " + deal) + (thread.isEmpty() ? "" : "\n" + thread) + "\n", history, memory);
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        StringBuilder inv = new StringBuilder();
        for (InventoryType type : List.of(InventoryType.USE, InventoryType.ETC, InventoryType.EQUIP)) {
            Inventory i = bot.getInventory(type);
            for (short s = 1; s <= i.getSlotLimit() && inv.length() < 400; s++) {
                Item it = i.getItem(s);
                if (it != null && BotItems.exists(it.getItemId())) {
                    inv.append(ii.getName(it.getItemId())).append(" x").append(it.getQuantity()).append(", ");
                }
            }
        }
        String notes = stranger ? null : BotData.notes(bot.getId()); // what the owner taught stays with the owner
        String world = world(bot);
        if (stranger && !self.mode().isEmpty()) {
            world += "Right now (overrides Doing above): " + self.mode() + ".\n";
        }
        if (stranger && train >= 0) {
            world += "You train at " + bot.getClient().getChannelServer().getMapFactory().getMap(train).getMapName() + ".\n";
        }
        if (!known.isEmpty()) {
            world += known + "\n";
        }
        if (!trade.isEmpty()) {
            world += "Trade window (true, from the server): " + trade + "\n";
        }
        if (!deal.isEmpty()) {
            world += "Your deal chat with him (true, from the server): " + deal + "\n";
        }
        world += thread;
        return BotBrainLlm.system(who, world, inv.toString(), notes == null ? "(none)" : notes, history, stranger, memory);
    }

    /** Position, leader, mode, potions and the platforms around him, compact; sets `labels`. */
    public String world(Character bot) {
        Point pos = bot.getPosition();
        Character owner = self.leader();
        BotNav nav = BotNav.of(bot.getMap());
        int here = nav == null ? -1 : nav.platformAt(pos);
        boolean together = owner != null && owner.getMap() == bot.getMap();
        int ownerAt = together && here >= 0 ? nav.platformAt(owner.getPosition()) : -1;
        List<BotNav.Plat> ps = here < 0 ? new ArrayList<>() : new ArrayList<>(nav.near(here, pos, 5));
        if (ownerAt >= 0 && ps.stream().noneMatch(p -> p.id() == ownerAt) && nav.plats.containsKey(ownerAt)) {
            ps.add(nav.plats.get(ownerAt));
        }
        labels = ps.stream().map(BotNav.Plat::id).toList();
        Map<Integer, Integer> mobs = new HashMap<>();
        if (here >= 0) {
            for (Monster m : bot.getMap().getAllMonsters()) {
                if (m.isAlive()) {
                    mobs.merge(nav.platformAt(m.getPosition()), 1, Integer::sum);
                }
            }
        }
        StringBuilder b = new StringBuilder("FACTS (the only true things about you): level " + bot.getLevel() + " " + server.bot.JobFamily.display(bot.getJob())
                + ". Map " + where(bot) + ", channel " + bot.getClient().getChannel() + ". HP " + bot.getHp() + "/" + bot.getCurrentMaxHp()
                + ", MP " + bot.getMp() + "/" + bot.getCurrentMaxMp() + ", mesos " + bot.getMeso() + ", potions HP x" + BotShopData.count(BotShopData.uses(bot), BotShopData.Kind.HP)
                + " MP x" + BotShopData.count(BotShopData.uses(bot), BotShopData.Kind.MP) + ", restock needed (under a full stack): " + (BotShop.worth(bot) ? "yes" : "no") + ". Mobs on the map: " + bot.getMap().getAllMonsters().stream().filter(Monster::isAlive).count() + ", bosses: " + bot.getMap().getAllMonsters().stream().filter(m -> m.isAlive() && m.isBoss()).count() + ". Doing: "
                + (self.stay ? "standing still" : bot.getEventInstance() != null && !self.mode().isEmpty() ? self.mode() : self.farmSpot != null ? "camping one spot" : self.circuit.follow ? "following the owner and fighting what is near" : "farming the whole map, platform to platform") + ".\n");
        if (bot.getEventInstance() != null) {
            b.append("You are in a party quest (").append(bot.getEventInstance().getName()).append(") with your party: you clear its stages together and bring the passes/coupons to the party leader. You hold ")
                    .append(server.bot.party.BotKpq.runItems(bot)).append(" of the quest's items.\n");
        }
        if (owner == null) {
            b.append("Nobody is leading you.\n");
        } else if (!together) {
            b.append("Owner is on another map.\n");
        } else {
            Point o = owner.getPosition();
            b.append("Owner is ").append(Math.abs(o.x - pos.x)).append("px ").append(o.x < pos.x ? "left" : "right").append(", ")
                    .append(Math.abs(o.y - pos.y)).append("px ").append(o.y < pos.y ? "above" : "below").append(" you.\n");
        }
        if (!ps.isEmpty()) {
            b.append("Platforms:\n");
            for (int i = 0; i < ps.size(); i++) {
                BotNav.Plat p = ps.get(i);
                b.append("P").append(i + 1).append(": ").append(p.id() == here ? "you are here" : BotNav.relative(p, pos))
                        .append(", ").append(mobs.getOrDefault(p.id(), 0)).append(" mobs").append(p.id() == ownerAt ? ", owner is here" : "").append("\n");
            }
        }
        return b.toString();
    }
}
