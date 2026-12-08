package server.bot;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import com.esotericsoftware.yamlbeans.YamlReader;
import net.server.Server;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.life.Monster;
import server.ItemInformationProvider;
import tools.PacketCreator;

import java.awt.Point;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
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
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotBrain.class);
    static final String URL = "http://localhost:1234/v1/chat/completions";
    static final String MODEL = "qwen3-8b";
    static final Set<String> ACTIONS = Set.of("follow", "stay", "farm_here", "farm_map", "go", "go_platform", "go_to_map", "leave", "free", "give_item", "restock", "remember", "say");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-brain");
        t.setDaemon(true);
        return t;
    });

    private static final int CHAT_LINES = 10;
    private static final int NOTES_MAX_CHARS = 8000; // about 2k tokens
    private final AtomicReference<Message> pending = new AtomicReference<>();
    private final Bot self;
    List<Integer> labels = List.of(); // platform ids behind P1, P2, ... of the last prompt
    Chat via = Chat.PARTY; // where the bot answers; only touched on the bot-brain thread
    Character speaker; // who he answers; only touched on the bot-brain thread
    final Deque<String> chat = new ArrayDeque<>(); // only touched on the single bot-brain thread
    static final long ORDER_MS = 180_000; // an order from a stranger holds this long after his last chat
    private volatile Character orderBy; // the stranger whose order holds (null: none, or the order is a party member's or buddy's)
    private volatile long orderAt;

    /** The kind of chat spoken in; the bot answers in the same one. */
    public enum Chat { MAP, PARTY, BUDDY, GUILD, WHISPER }

    private record Message(String text, Chat via, Character speaker) {
    }

    /** arg: map id / item name or id / note / spoken text; say: what the bot answers. */
    record Action(String action, String arg, int qty, String say) {
    }

    BotBrain(Bot self) {
        this.self = self;
    }

    void onChat(Character from, String text, Chat chat) {
        spoke(from);
        pending.set(new Message(text, chat, from)); // a message still waiting while the LLM is busy is replaced by the newer one
        POOL.execute(() -> {
            Message latest = pending.getAndSet(null);
            if (latest == null) {
                return;
            }
            via = latest.via();
            speaker = latest.speaker();
            Character me = self.bot();
            org.slf4j.MDC.put("bot", me == null ? "" : me.getName());
            try {
                BotEvents.emit(me, BotEvents.Kind.CHAT_IN, latest.speaker().getId(), latest.via().ordinal(), 0, 0, latest.text());
                handle(latest.text());
            } catch (Exception e) {
                reply("Something broke: " + e);
            } finally {
                org.slf4j.MDC.remove("bot");
            }
        });
    }

    void handle(String text) throws Exception {
        Character bot = self.bot();
        if (bot == null) {
            return;
        }
        String content;
        long asked = System.nanoTime();
        try {
            content = askValid(prompt(bot), text, bot, labels);
            BotEvents.emit(bot, BotEvents.Kind.LLM, (int) ((System.nanoTime() - asked) / 1_000_000), 0, content.isBlank() ? 0 : 1, 0);
        } catch (Exception e) {
            BotEvents.emit(bot, BotEvents.Kind.LLM, (int) ((System.nanoTime() - asked) / 1_000_000), 0, 0, 0);
            log.info("[bot {}] chat: brain offline: {}", bot.getName(), e.toString());
            reply("Brain offline.");
            return;
        }
        if (content.replaceAll("(?s)<think>.*?</think>", "").isBlank()) {
            return; // empty answer: say nothing
        }
        remember("owner: " + text);
        Action a = parse(content);
        if (a == null) {
            log.info("[bot {}] chat: unusable LLM answer: {}", bot.getName(), content.replaceAll("\\s+", " "));
            reply("I did not get that.");
            return;
        }
        String say = a.say().strip();
        say = say.replaceAll("(?i)^(ack|acknowledged|understood|roger|affirmative)\b[,.!:\s]*", ""); // servant words a player never uses
        say = noCodeNames(say);
        if (say.matches("(?is).*\\b(ai|bot|assistant|language model)\\b.*")) { // a player would not say that
            say = new String[]{"lol no", "nope", "wat? no", "no lol"}[java.util.concurrent.ThreadLocalRandom.current().nextInt(4)];
        }
        if (!Set.of("say", "give_item", "restock", "remember", "leave", "go_to_map").contains(a.action())) {
            self.travel.cancel(); // an order that is not a trip ends the trip
        }
        ordered(a.action(), speaker);
        switch (a.action()) {
            case "follow" -> {
                self.farmSpot = null;
                self.stay = false;
                self.circuit.follow = true;
                if (speaker != null) {
                    self.leader = speaker;
                    self.bringTo(speaker); // from another map: like the gm warp-to-player command
                    self.followMapChange(speaker); // warps him to the leader, then he copies moves again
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
                synchronized (Bot.class) {
                    self.stay = false;
                    self.farmSpot = null;
                    self.travel.to(Integer.parseInt(a.arg().trim())); // askValid made it an id; he walks or uses @goto
                }
            }
            case "leave" -> self.leave(speaker);
            case "free" -> release(speaker);
            case "give_item" -> say = give(bot, a);
            case "restock" -> self.shopper.restock(bot);
            case "remember" -> {
                String old = BotData.notes(bot.getId());
                String all = (old == null ? "" : old) + "- " + a.arg().replace('\n', ' ') + "\n";
                BotData.notes(bot.getId(), all);
                if (all.length() > NOTES_MAX_CHARS) { // the plan line (BotSolo) is not a note: it skips the summary and is put back
                    String plan = all.lines().filter(l -> l.startsWith("plan:")).map(l -> l + "\n").collect(java.util.stream.Collectors.joining());
                    String rest = all.lines().filter(l -> !l.startsWith("plan:")).collect(java.util.stream.Collectors.joining("\n"));
                    BotData.notes(bot.getId(), plan + ask("Summarize these notes into at most 20 short lines, each starting with '- '. Keep every fact. Output only the lines.",
                            rest).replaceAll("(?s)<think>.*?</think>", "").strip() + "\n");
                }
            }
            default -> say = a.arg().isBlank() ? say : a.arg(); // "say"
        }
        log.info("[bot {}] chat: \"{}\" -> {} {} -> {}", bot.getName(), text, a.action(), a.arg(), say);
        reply(say);
    }

    void spoke(Character from) {
        if (from == orderBy) {
            orderAt = BotClock.now();
        }
    }

    /** An action of `who`: a lasting order of a stranger starts the ORDER_MS clock, any other order (or `say`-less change) forgets it. */
    void ordered(String action, Character who) {
        if (Set.of("say", "give_item", "restock", "remember").contains(action)) {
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
            if (who != null && self.leader == who) {
                self.leader = null;
            }
        }
    }

    /** Neither in his party nor on his buddy list, and not the owner he already leads. */
    private boolean stranger(Character bot, Character who) {
        if (self.leader == who && orderBy != who) {
            return false;
        }
        boolean party = bot.getParty() != null && who.getParty() != null && bot.getParty().getId() == who.getParty().getId();
        return !party && !bot.getBuddylist().containsVisible(who.getId());
    }

    /** Tick thread: an order a stranger gave ends when he leaves the map (a follow order goes with him) or after ORDER_MS without chat from him. */
    void expire(long now) {
        Character who = orderBy;
        if (who != null && (now - orderAt > ORDER_MS || self.leader != who && who.getMap() != self.bot().getMap())) {
            orderBy = null;
            release(who);
        }
    }

    /** Walks to a platform (a Pn label or a direction) and farms it. */
    String goTo(Character bot, Action a, String say) {
        BotNav nav = BotNav.of(bot.getMap());
        Point pos = bot.getPosition();
        int here = nav == null ? -1 : nav.platformAt(pos);
        if (here < 0) {
            return "cant path around here (no platform under me)";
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
            return "cant get there from here (no route to " + a.arg().trim() + ")";
        }
        self.stay = false;
        self.farmSpot = null; // a one-off move: after it he goes on round the map
        self.circuit.goTo(bot.getMapId(), to.id());
        self.settleOn(bot.getMapId(), to.id());
        return say;
    }

    /** The highest (top) or lowest reachable platform wide enough to fight on, other than `here`; null when he is already there. */
    static BotNav.Plat extreme(BotNav nav, int here, boolean top) {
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
            return "I am not on your map.";
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (InventoryType type : List.of(InventoryType.USE, InventoryType.ETC, InventoryType.SETUP, InventoryType.EQUIP)) {
            Inventory inv = bot.getInventory(type);
            for (short s = 1; s <= inv.getSlotLimit(); s++) {
                Item it = inv.getItem(s);
                if (it != null && (a.arg().equals(String.valueOf(it.getItemId()))
                        || ii.getName(it.getItemId()).equalsIgnoreCase(a.arg()))) {
                    InventoryManipulator.drop(bot.getClient(), type, s, (short) Math.max(1, Math.min(a.qty(), it.getQuantity())));
                    return a.say().isBlank() ? "dropped " + ii.getName(it.getItemId()) : a.say();
                }
            }
        }
        return "I do not have " + a.arg() + ".";
    }

    private void remember(String line) {
        chat.add(line);
        while (chat.size() > CHAT_LINES) {
            chat.poll();
        }
    }

    private void reply(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        remember("me: " + text);
        BotEvents.emit(self.bot(), BotEvents.Kind.CHAT_OUT, via == null ? 0 : via.ordinal(), 0, 0, 0, text);
        Character to = speaker;
        Character bot = self.bot();
        if (to == null || bot == null) {
            return;
        }
        switch (via) {
            case MAP -> bot.getMap().broadcastMessage(PacketCreator.getChatText(bot.getId(), text, false, 0));
            case PARTY -> {
                if (to.getParty() != null) {
                    to.getWorldServer().partyChat(to.getParty(), text, bot.getName());
                }
            }
            case BUDDY -> to.getWorldServer().buddyChat(new int[]{to.getId()}, bot.getId(), bot.getName(), text);
            case GUILD -> Server.getInstance().guildChat(to.getGuildId(), bot.getName(), bot.getId(), text);
            case WHISPER -> to.sendPacket(PacketCreator.getWhisperReceive(bot.getName(), bot.getClient().getChannel() - 1, false, text));
        }
    }

    private String prompt(Character bot) throws Exception {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        StringBuilder inv = new StringBuilder();
        for (InventoryType type : List.of(InventoryType.USE, InventoryType.ETC, InventoryType.EQUIP)) {
            Inventory i = bot.getInventory(type);
            for (short s = 1; s <= i.getSlotLimit() && inv.length() < 400; s++) {
                Item it = i.getItem(s);
                if (it != null) {
                    inv.append(ii.getName(it.getItemId())).append(" x").append(it.getQuantity()).append(", ");
                }
            }
        }
        String notes = BotData.notes(bot.getId());
        Character from = speaker;
        boolean stranger = from != null && from != self.leader() && !bot.isPartyMember(from);
        String world = world(bot);
        int train = self.solo.map();
        if (stranger && !self.mode().isEmpty()) {
            world += "Right now (overrides Doing above): " + self.mode() + ".\n";
        }
        if (stranger && train >= 0) {
            world += "You train at " + bot.getClient().getChannelServer().getMapFactory().getMap(train).getMapName() + ".\n";
        }
        return system(bot.getName() + ", a level " + bot.getLevel() + " " + bot.getJob().name(), world, inv.toString(),
                notes == null ? "(none)" : notes, chat, stranger);
    }

    static String system(String who, String world, String inv, String notes, Deque<String> chat) {
        return system(who, world, inv, notes, chat, false);
    }

    /** `stranger`: the speaker is not his leader or party (a resident met in the world): a player persona, not a companion. */
    static String system(String who, String world, String inv, String notes, Deque<String> chat, boolean stranger) {
        String head = stranger
                ? "You are " + who + ", a regular MapleStory player playing on your own. Another player (called the owner below) talks to you; you may not know him. Talk like a real player in map chat: lowercase, casual, "
                + "usually 2-10 words, with your own mood. Greetings get a greeting back, often with a small question or remark. Questions about you get a real answer from FACTS (your class, level, map, what you are doing, where you train). "
                + "Insults or rudeness (fu, noob, stfu, ugly) get a player's reaction in your own words (offended, teasing back, or asking what his problem is), never a greeting and never politeness. Never answer chit-chat with a bare k or ok; k / ok only to accept an order. "
                + "Orders still use the actions below (come to my map = follow, go away = leave). "
                : "You are " + who + ", a regular MapleStory player in a party with your friend (the owner). You are equals: he is not your boss. Talk like a real player in party chat: lowercase, terse, "
                + "usually 1-6 words, often just a word (k, omw, sure, lol, np, nah, gg), may joke or disagree lightly. ";
        return head + "Never say boss, sir, master, chief, ack, understood, on it or roger, never narrate what you are doing, "
                + "no assistant or servant phrasing, no emoji. Mention a concrete detail (HP, potions, mobs, map) only when asked, never recite stats, answer what he actually asked, and if you stand still do not say you are farming. Vary your wording. Never mention being an AI or bot. "
                + "State ONLY facts from the FACTS block, the inventory or the notes: never invent a level, HP, MP, exp, time spent, kill count, item, boss, place or mob count; name no boss, spot or number that FACTS does not list (no boss, no action spot, no big mobs unless FACTS says so); if asked something not there, say you do not know or dodge casually.\n"
                + world + "Inventory: " + inv + "\n"
                + "Answer with ONE JSON object only: {\"action\": ..., \"arg\": ..., \"qty\": 1, \"say\": \"your chat line\"}.\n"
                + "Actions: follow (come to the owner), stay (stand still), farm_here (camp: fight on this platform only, until told otherwise), "
                + "farm_map (farm the whole map: loop over all its platforms; this is also what you do by default), "
                + "go (arg = up|down|left|right|top|bottom: walk to the nearest platform that way, or the highest / lowest one, then carry on farming the map), "
                + "go_platform (arg = P number from Platforms, walk there then carry on farming the map), go_to_map (arg = map name or number the owner said), "
                + "leave (told to go away / leave / get lost / not here: you leave this map and anyone's party and play on your own), "
                + "free (released: you're free / free to go / you can go now / do your thing / go play / that's all / dismissed: you stop following or waiting and go back to your own plans), "
                + "give_item (arg = item name or id, qty), restock (owner asks anything about your potions or being stocked / ready for something big: answer from FACTS, and go buy if restock needed is yes), remember (arg = lesson to save), say (just chat).\n"
                + "Rules: farm / farm the map / farm everywhere / clear the map / roam / use all the map / use all platforms / hunt around / keep farming = farm_map (NOT go_to_map, NOT farm_here); "
                + "farm here / camp here / stay on this platform / stay here and fight / this spot = farm_here (stay is only for standing still, never for fighting on a platform); "
                + "come / come here / come to my map / come back / come over / back to me / help me / lets go / follow me = follow. hold on / hold up / wait / stai (typo of stay) = stay. you're free / free to go / you can go / do your own thing / go play / dismissed = free (not leave, not say). Any question about your potions or being stocked/ready is restock, not say; stay ONLY when told to stand still / wait / stop; chit-chat (brb, afk, ty, gg, thanks, questions) is say. "
                + "go_to_map when the owner names a map (arg = the name or number exactly as the owner said it; the game looks the id up, never guess an id). "
                + "give_item only when asked to hand over an item you have. Things with no action are say, never a fake action: "
                + "looting (you pick up drops yourself while fighting), "
                + "casting a named skill (you choose your own skills), trading. Say that truthfully in your own words, never as if you are doing it now. The action name must be exactly one from the list.\n"
                + "Examples show the action only; the <...> parts describe the say, write your own fresh words and never reuse example wording:\n"
                + "owner: go up and take the upper platform -> {\"action\":\"go\",\"arg\":\"up\",\"say\":\"<one or two words like k, no narrating>\"}\n"
                + "owner: go to the busiest platform -> {\"action\":\"go_platform\",\"arg\":\"P3\",\"say\":\"<one or two words like sure; no mob counts unless asked>\"}\n"
                + "owner: come here -> {\"action\":\"follow\",\"arg\":\"\",\"say\":\"<omw-style, one or two words>\"}\n"
                + "owner: farm this spot -> {\"action\":\"farm_here\",\"arg\":\"\",\"say\":\"<one or two words, no narrating>\"}\n"
                + "owner: you can use all the platforms -> {\"action\":\"farm_map\",\"arg\":\"\",\"say\":\"<one or two words, no narrating>\"}\n"
                + "owner: go to the top platform -> {\"action\":\"go\",\"arg\":\"top\",\"say\":\"<one or two words like k>\"}\n"
                + "owner: go away -> {\"action\":\"leave\",\"arg\":\"\",\"say\":\"<one or two words like ok, sorry>\"}\n"
                + "owner: how's it going? -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<real HP, potions, what you are doing>\"}\n"
                + "owner: yo -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<greet back in a different way each time>\"}\n"
                + "owner: restocked before we go? -> {\"action\":\"restock\",\"arg\":\"\",\"say\":\"<real potion counts; say you are going to buy more if restock needed is yes, else say you are stocked>\"}\n"
                + "owner: use <a skill name> -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<I pick my own skills while fighting, I will not cast it on command; no skill numbers>\"}\n"
                + "owner: brb -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<ok, keep going>\"}\n"
                + "owner: where r u -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<the real map from FACTS>\"}\n"
                + "owner: go to <a map name> -> {\"action\":\"go_to_map\",\"arg\":\"<the name as said>\",\"say\":\"<k / sure / ok style, one or two words>\"}\n"
                + "Recent chat:\n" + (chat.isEmpty() ? "(none)" : String.join("\n", chat)) + "\n"
                + "Notes the owner taught you:\n" + notes;
    }

    /** Position, leader, mode, potions and the platforms around him, compact; sets `labels`. */
    String world(Character bot) {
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
        StringBuilder b = new StringBuilder("FACTS (the only true things about you): level " + bot.getLevel() + " " + bot.getJob().name()
                + ". Map " + bot.getMap().getMapName() + ". HP " + bot.getHp() + "/" + bot.getCurrentMaxHp()
                + ", MP " + bot.getMp() + "/" + bot.getCurrentMaxMp() + ", mesos " + bot.getMeso() + ", potions HP x" + BotShop.count(BotShop.uses(bot), BotShop.Kind.HP)
                + " MP x" + BotShop.count(BotShop.uses(bot), BotShop.Kind.MP) + ", restock needed (under a full stack): " + (BotShop.worth(bot) ? "yes" : "no") + ". Mobs on the map: " + bot.getMap().getAllMonsters().stream().filter(Monster::isAlive).count() + ", bosses: " + bot.getMap().getAllMonsters().stream().filter(m -> m.isAlive() && m.isBoss()).count() + ". Doing: "
                + (self.stay ? "standing still" : self.farmSpot != null ? "camping one spot" : self.circuit.follow ? "following the owner and fighting what is near" : "farming the whole map, platform to platform") + ".\n");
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

    /** The 8B model sometimes answers blank or off-list: one retry before giving up. */
    static String askValid(String system, String user, Character bot, List<Integer> labels) throws Exception {
        String content = ask(system, user);
        if (parse(content) == null) {
            String again = ask(system, user);
            if (parse(again) != null || content.replaceAll("(?s)<think>.*?</think>", "").isBlank()) {
                content = again;
            }
        }
        Action a = parse(content);
        if (a != null && a.action().equals("go_to_map")) {
            String named = a.arg().trim();
            int id = named.matches("\\d{1,9}") && user.contains(named) ? Integer.parseInt(named) : mapNamed(user, bot == null ? 0 : bot.getMapId());
            if (id < 0 && user.matches("(?is).*\\b(all|whole|entire|every)\\b.*")) { // "use all the map" is not a map
                return forced("farm_map", "", a.say());
            }
            return id < 0 ? "{\"action\":\"say\",\"arg\":\"\",\"say\":\"which map? give me its name or number\"}"
                    : "{\"action\":\"go_to_map\",\"arg\":\"" + id + "\",\"say\":" + q(a.say()) + "}";
        }
        if (a != null && !a.action().equals("leave") && user.matches("(?is)^\\W*(?:(?:please|pls|just|you)\\s+)*(?:go away|leave|get lost|not here|scram)\\b.{0,20}$")) {
            return forced("leave", "", a.say());
        }
        if (a != null && a.action().equals("stay") && user.matches("(?is).*\\b(stay|camp)\\b.*\\b(this|the|that)\\s+(platform|spot)\\b.*")) { // camping, not standing still
            return forced("farm_here", "", a.say());
        }
        java.util.regex.Matcher note = java.util.regex.Pattern.compile("(?is)^\\s*(?:note|remember)\\s*(?:that|:|,)?\\s*(.+)$").matcher(user);
        if (note.find()) { // the lesson is the owner's own words, never an older note the model saw
            return forced("remember", note.group(1).strip(), a == null || a.say().isBlank() ? "k" : a.say());
        }
        if (a != null && !a.action().equals("say") && user.toLowerCase().replaceAll("[^a-z' ]", " ").strip().matches("ok|okay|k|kk|np|ty|thx|thanks|gg|lol|sorry|sry|nice|wow")) {
            return forced("say", "", a.say()); // an acknowledgement changes nothing
        }
        if (a != null && !a.action().equals("say") && user.matches("(?is).*\\b(busiest|most (mobs|monsters)|most crowded)\\b.*")) {
            int best = busiest(bot, labels);
            if (best > 0) {
                return forced("go_platform", "P" + best, a.say());
            }
        }
        java.util.regex.Matcher id = java.util.regex.Pattern.compile("(?i)\\bmap\\s*(\\d{6,9})\\b").matcher(user);
        if (a != null && !a.action().equals("go_to_map") && id.find()) { // the owner gave a map number: that is the whole order
            return forced("go_to_map", id.group(1), a.say());
        }
        return content;
    }

    /** Number (P1 = 1) of the listed platform other than his own with the most live mobs, 0 when none has any. */
    private static int busiest(Character bot, List<Integer> labels) {
        BotNav nav = bot == null ? null : BotNav.of(bot.getMap());
        int best = 0;
        long most = 0;
        for (int i = 1; nav != null && i < labels.size(); i++) {
            int id = labels.get(i);
            long n = bot.getMap().getAllMonsters().stream().filter(m -> m.isAlive() && nav.platformAt(m.getPosition()) == id).count();
            if (n > most) {
                most = n;
                best = i + 1;
            }
        }
        return best;
    }

    private static String plain(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ").strip();
    }

    /** The map the owner named: String.wz Map.img mapName (else streetName) as whole words in his text; a town (id a multiple of 1,000,000) wins, then the longest name, then the id nearest `from`. -1 when none. */
    static int mapNamed(String text, int from) {
        String t = " " + plain(text) + " ";
        Data names = DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img");
        for (String key : new String[]{"mapName", "streetName"}) {
            int best = -1;
            int bestLen = 0;
            for (Data region : names.getChildren()) {
                for (Data m : region.getChildren()) {
                    String n = plain(DataTool.getString(key, m, ""));
                    if (n.length() < 4 || !t.contains(" " + n + " ") || !m.getName().matches("\\d{1,9}")) {
                        continue;
                    }
                    int id = Integer.parseInt(m.getName());
                    boolean town = id % 1_000_000 == 0;
                    boolean bestTown = best >= 0 && best % 1_000_000 == 0;
                    if (best < 0 || town && !bestTown || town == bestTown && (n.length() > bestLen
                            || n.length() == bestLen && Math.abs(id - from) < Math.abs(best - from))) {
                        best = id;
                        bestLen = n.length();
                    }
                }
            }
            if (best >= 0) {
                return best;
            }
        }
        return -1;
    }

    private static String forced(String action, String arg, String say) {
        return "{\"action\":\"" + action + "\",\"arg\":\"" + arg + "\",\"say\":\"" + say.replace("\"", "'").replace("\n", " ") + "\"}";
    }

    static String ask(String system, String user) throws Exception {
        String body = "{\"model\":" + q(MODEL) + ",\"temperature\":0.6,\"max_tokens\":1000,\"messages\":["
                + "{\"role\":\"system\",\"content\":" + q(system) + "},"
                + "{\"role\":\"user\",\"content\":" + q(user + " /no_think") + "}]}";
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(URL)).timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + r.statusCode());
        }
        // JSON is valid YAML flow syntax, and yamlbeans is already a dependency
        Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(r.body())).read();
        Map<?, ?> msg = (Map<?, ?>) ((Map<?, ?>) ((List<?>) m.get("choices")).get(0)).get("message");
        return String.valueOf(msg.get("content"));
    }

    private static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> b.append(c < 0x20 ? " " : String.valueOf(c));
            }
        }
        return b.append('"').toString();
    }

    /** A player's line has no code names in it (farm_map, go_platform ...): they are cut out with the comma after them, and a line that was only that becomes "k". */
    static String noCodeNames(String say) {
        String out = say.replaceAll("\\b[A-Za-z]+(?:_[A-Za-z0-9]+)+\\b[,:;]?\\s*", "").strip();
        return out.isEmpty() && !say.isBlank() ? "k" : out;
    }

    /** The LLM's reply -> a validated Action, or null when unusable. */
    static Action parse(String content) {
        try {
            String s = content.replaceAll("(?s)<think>.*?</think>", "");
            Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1))).read();
            String action = String.valueOf(m.get("action"));
            String arg = m.get("arg") == null ? "" : String.valueOf(m.get("arg"));
            if (action.matches("go_(up|down|left|right|top|bottom)")) { // the model's usual slip: direction glued to the action
                arg = action.substring(3);
                action = "go";
            }
            String say = m.get("say") == null ? "" : String.valueOf(m.get("say"));
            int qty = m.get("qty") == null ? 1 : Integer.parseInt(String.valueOf(m.get("qty")).trim());
            if (!ACTIONS.contains(action)
                    || (action.equals("go_to_map") && arg.isBlank())
                    || (action.equals("go") && !arg.trim().toLowerCase().matches("up|down|left|right|top|bottom"))
                    || (action.equals("go_platform") && !arg.trim().matches("(?i)p?\\d{1,2}"))
                    || ((action.equals("give_item") || action.equals("remember")) && arg.isBlank())) {
                return null;
            }
            return new Action(action, arg, qty, say);
        } catch (Exception e) {
            return null;
        }
    }
}
