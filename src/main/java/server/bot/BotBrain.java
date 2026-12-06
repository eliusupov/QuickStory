package server.bot;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import com.esotericsoftware.yamlbeans.YamlReader;
import net.server.Server;
import server.ItemInformationProvider;
import tools.PacketCreator;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owner's chat (map, party, buddy, guild, whisper) -> local LLM (LM Studio) -> one action from a fixed list -> reply in the same chat. */
public final class BotBrain {
    static final String URL = "http://localhost:1234/v1/chat/completions";
    static final String MODEL = "qwen3-8b";
    static final Set<String> ACTIONS = Set.of("follow", "stay", "farm_here", "go_to_map", "give_item", "remember", "say");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-brain");
        t.setDaemon(true);
        return t;
    });

    private static final int CHAT_LINES = 10;
    private static final int NOTES_MAX_CHARS = 8000; // about 2k tokens
    private static final AtomicReference<Message> pending = new AtomicReference<>();
    private static Chat via = Chat.PARTY; // where the bot answers; only touched on the bot-brain thread

    /** The kind of chat the owner spoke in; the bot answers in the same one. */
    public enum Chat { MAP, PARTY, BUDDY, GUILD, WHISPER }

    private record Message(String text, Chat via) {
    }
    private static final Deque<String> chat = new ArrayDeque<>(); // only touched on the single bot-brain thread

    /** arg: map id / item name or id / note / spoken text; say: what the bot answers. */
    record Action(String action, String arg, int qty, String say) {
    }

    private BotBrain() {
    }

    public static void onOwnerChat(String text, Chat chat) {
        pending.set(new Message(text, chat)); // a message still waiting while the LLM is busy is replaced by the newer one
        POOL.execute(() -> {
            Message latest = pending.getAndSet(null);
            if (latest == null) {
                return;
            }
            via = latest.via();
            try {
                handle(latest.text());
            } catch (Exception e) {
                reply("Something broke: " + e);
            }
        });
    }

    private static void handle(String text) throws Exception {
        Character bot = Bot.bot();
        if (bot == null) {
            return;
        }
        String content;
        try {
            content = ask(prompt(bot), text);
        } catch (Exception e) {
            reply("Brain offline.");
            return;
        }
        remember("owner: " + text);
        Action a = parse(content);
        if (a == null) {
            reply("I did not get that.");
            return;
        }
        String say = a.say().isBlank() ? "ok" : a.say();
        switch (a.action()) {
            case "follow" -> {
                Bot.farmSpot = null;
                Bot.stay = false;
                Bot.onMapChange(Bot.owner()); // warps him to the owner, then he copies moves again
            }
            case "stay" -> {
                Bot.farmSpot = null;
                Bot.stay = true;
            }
            case "farm_here" -> {
                Bot.stay = false;
                Bot.farmSpot = new java.awt.Point(bot.getPosition());
            }
            case "go_to_map" -> {
                synchronized (Bot.class) {
                    bot.changeMap(Integer.parseInt(a.arg().trim()));
                    if (Bot.farmSpot != null) {
                        Bot.farmSpot = new java.awt.Point(bot.getPosition());
                    }
                }
            }
            case "give_item" -> say = give(bot, a);
            case "remember" -> {
                Path f = notes(bot);
                Files.createDirectories(f.getParent());
                Files.writeString(f, "- " + a.arg().replace('\n', ' ') + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                String all = Files.readString(f, StandardCharsets.UTF_8);
                if (all.length() > NOTES_MAX_CHARS) {
                    Files.writeString(f, ask("Summarize these notes into at most 20 short lines, each starting with '- '. Keep every fact. Output only the lines.",
                            all).replaceAll("(?s)<think>.*?</think>", "").strip() + "\n", StandardCharsets.UTF_8);
                }
            }
            default -> say = a.arg().isBlank() ? say : a.arg(); // "say"
        }
        reply(say);
    }

    private static String give(Character bot, Action a) {
        Character owner = Bot.owner();
        if (owner == null || owner.getMap() != bot.getMap()) {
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

    private static void remember(String line) {
        chat.add(line);
        while (chat.size() > CHAT_LINES) {
            chat.poll();
        }
    }

    private static void reply(String text) {
        remember("me: " + text);
        Character owner = Bot.owner();
        Character bot = Bot.bot();
        if (owner == null || bot == null) {
            return;
        }
        switch (via) {
            case MAP -> bot.getMap().broadcastMessage(PacketCreator.getChatText(bot.getId(), text, false, 0));
            case PARTY -> {
                if (owner.getParty() != null) {
                    owner.getWorldServer().partyChat(owner.getParty(), text, bot.getName());
                }
            }
            case BUDDY -> owner.getWorldServer().buddyChat(new int[]{owner.getId()}, bot.getId(), bot.getName(), text);
            case GUILD -> Server.getInstance().guildChat(owner.getGuildId(), bot.getName(), bot.getId(), text);
            case WHISPER -> owner.sendPacket(PacketCreator.getWhisperReceive(bot.getName(), bot.getClient().getChannel() - 1, false, text));
        }
    }

    private static Path notes(Character bot) {
        return Path.of("bots", bot.getName() + ".md");
    }

    private static String prompt(Character bot) throws Exception {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        StringBuilder inv = new StringBuilder();
        for (InventoryType type : List.of(InventoryType.USE, InventoryType.ETC, InventoryType.EQUIP)) {
            Inventory i = bot.getInventory(type);
            for (short s = 1; s <= i.getSlotLimit() && inv.length() < 600; s++) {
                Item it = i.getItem(s);
                if (it != null) {
                    inv.append(ii.getName(it.getItemId())).append(" x").append(it.getQuantity()).append(", ");
                }
            }
        }
        Path f = notes(bot);
        return "You are " + bot.getName() + ", a " + bot.getJob().name() + " level " + bot.getLevel()
                + " in a MapleStory party with your owner. Map " + bot.getMapId() + " (" + bot.getMap().getMapName()
                + "), HP " + bot.getHp() + "/" + bot.getCurrentMaxHp() + ", MP " + bot.getMp() + "/" + bot.getCurrentMaxMp()
                + ". Inventory: " + inv + "\n"
                + "Answer with ONE JSON object only: {\"action\": ..., \"arg\": ..., \"qty\": 1, \"say\": \"short party chat reply\"}.\n"
                + "Actions: follow (come to the owner and follow), stay, farm_here (fight around the current spot), "
                + "go_to_map (arg = map id number), give_item (arg = item name or id, qty = amount), "
                + "remember (arg = a lesson to save), say (arg = text to say, for questions or chat).\n"
                + "Recent chat:\n" + (chat.isEmpty() ? "(none)" : String.join("\n", chat)) + "\n"
                + "Notes the owner taught you:\n" + (Files.exists(f) ? Files.readString(f, StandardCharsets.UTF_8) : "(none)");
    }

    private static String ask(String system, String user) throws Exception {
        String body = "{\"model\":" + q(MODEL) + ",\"temperature\":0,\"max_tokens\":1000,\"messages\":["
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

    /** The LLM's reply -> a validated Action, or null when unusable. */
    static Action parse(String content) {
        try {
            String s = content.replaceAll("(?s)<think>.*?</think>", "");
            Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1))).read();
            String action = String.valueOf(m.get("action"));
            String arg = m.get("arg") == null ? "" : String.valueOf(m.get("arg"));
            String say = m.get("say") == null ? "" : String.valueOf(m.get("say"));
            int qty = m.get("qty") == null ? 1 : Integer.parseInt(String.valueOf(m.get("qty")).trim());
            if (!ACTIONS.contains(action)
                    || (action.equals("go_to_map") && !arg.trim().matches("\\d{1,9}"))
                    || ((action.equals("give_item") || action.equals("remember")) && arg.isBlank())) {
                return null;
            }
            return new Action(action, arg, qty, say);
        } catch (Exception e) {
            return null;
        }
    }
}
