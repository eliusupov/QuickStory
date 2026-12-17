package server.bot.brain;

import client.Character;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotTalk;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * A bot hunting on the same map as a real player opens a conversation: one line the model writes from his persona, job, level, the map and what he is doing, so the player learns who he is.
 * The scheduling (how often, which bot) is BotSocialLife's; the player's answer goes to this bot (recent) and the line is in their shared history (BotVoice.map).
 */
public final class BotChatter {
    private static final long ANSWER_MS = 120_000;
    private static final long DEADLINE_MS = 8_000;
    private static final Pattern BAD = Pattern.compile("(?i)\\b(ai|bot|assistant|language model)\\b|\\d");
    private static final Map<Integer, long[]> OPENED = new ConcurrentHashMap<>(); // player -> {bot id, at}

    private BotChatter() {
    }

    /** The model is on and DIRECT has budget; a starter is optional, so nothing else says it when this is false. */
    public static boolean usable() {
        return BotBrainLlm.usable(BotLlmGateway.Prio.DIRECT);
    }

    /** The bot that opened with him in the last two minutes and is still on his map, else null: his answer goes to that bot. */
    public static Bot recent(Character player, List<Bot> all) {
        long[] o = OPENED.get(player.getId());
        if (o == null || BotClock.now() - o[1] > ANSWER_MS) {
            return null;
        }
        for (Bot b : all) {
            if (b.bot != null && b.bot.getId() == o[0] && b.bot.getMap() == player.getMap()) {
                return b;
            }
        }
        return null;
    }

    /** Asks the model for the opening line and says it on the map, to him. Silent when the model is down, late or writes something a player would not. */
    public static void open(Bot b, Character player) {
        Character me = b.bot;
        if (me == null) {
            return;
        }
        String system = "You are a regular player on a v84-era MapleStory server (classic pre-Big Bang GMS) hunting on a map. Another player is hunting near you and you start a casual chat with him. "
                + "Write ONE short line (3-10 words) in map chat, lowercase, no emoji, no exclamation fuss: a remark or a question that shows who you are, about your job, your level, what you are doing here or this map, or about him. "
                + "Use only the facts below, no numbers, never offer help, never ask how his day is, never mention being an AI or bot. Output only the line.\n"
                + "You are " + BotBrain.who(me) + "\nFACTS: Map " + me.getMap().getMapName() + ", channel " + me.getClient().getChannel() + ". Doing: " + (b.mode().isEmpty() ? "hunting the mobs here" : b.mode())
                + (b.solo.map() >= 0 ? ". You train at " + me.getClient().getChannelServer().getMapFactory().getMap(b.solo.map()).getMapName() : "")
                + ". He is level " + player.getLevel() + " " + server.bot.JobFamily.display(player.getJob()) + ".\n";
        String key = me.getId() + "/" + player.getId();
        BotBrainLlm.gateway.submit(BotLlmGateway.Prio.DIRECT, key, DEADLINE_MS,
                budget -> BotBrainLlm.withEffort(BotBrainLlm.TRADE_EFFORT, () -> BotBrainLlm.ask(system, "Say your line.", BotBrainLlm.FAST_TOKENS, budget)))
                .whenComplete((out, err) -> {
                    String line = err != null || out == null ? "" : out.replaceAll("(?s)<think>.*?</think>", "").replaceAll("^[\"'\\s]+|[\"'\\s]+$", "").lines().findFirst().orElse("");
                    if (line.isBlank() || line.length() > 80 || BAD.matcher(line).find() || BotVoice.rejects(line) || me.getMap() != player.getMap()) {
                        return;
                    }
                    OPENED.put(player.getId(), new long[]{me.getId(), BotClock.now()});
                    BotTalk.how("llm opener");
                    BotVoice.map(me, player, BotBrainLlm.noCodeNames(line));
                });
    }
}
