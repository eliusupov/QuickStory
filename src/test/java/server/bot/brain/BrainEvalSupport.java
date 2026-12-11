package server.bot.brain;

import java.util.ArrayDeque;
import java.util.List;

/** Package bridge for the live eval in server.bot.shop: one stranger line through the production prompt and parse. */
public final class BrainEvalSupport {
    private BrainEvalSupport() {
    }

    /** {action, say, path}: path "rule" when the scripted gate answered (no model call), else "llm". */
    public static String[] ask(String facts, String text) throws Exception {
        BotGate.Reading g = BotGate.read(text, false, new java.util.Random(7));
        if (!g.needsModel()) {
            return new String[]{"say", g.reply(), "rule"};
        }
        String system = BotBrainLlm.systemShort("Fighterbot, a level 35 FIGHTER", facts, new ArrayDeque<>());
        BotBrain.Action a = BotBrainLlm.parse(BotBrainLlm.askValid(system, text, null, List.of()));
        return new String[]{a == null ? "UNPARSED" : a.action(), a == null ? "" : a.say().strip(), "llm"};
    }

    /** One raw call at a given effort, no gateway deadline: wall ms, tokens, reasoning tokens. */
    public static long[] raw(String system, String user, int maxTokens, String effort) throws Exception {
        long t = System.nanoTime();
        BotLlmClient.Reply r = BotBrainLlm.client.chat(BotBrainLlm.URL, BotBrainLlm.MODEL, BotLlmShared.with(system), user, maxTokens, 30_000, effort, false);
        return new long[]{(System.nanoTime() - t) / 1_000_000, r.in(), r.out(), r.cached(), r.reasoning()};
    }
}
