package server.bot.shop;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotVoice;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Intent accuracy, latency, tokens and cache hit of the hosted model on 30 real player lines from bot_talk (2026-12-11, owner LongBoi): 24 lines said in a trade window (the move read, 20 tokens)
 * and 6 said to a bot in map chat (the brain's JSON). Expected intents are the author's reading of each line. One run is about 36 calls. LLM_EVAL_EFFORT = minimal|low|medium (unset: what production uses).
 */
@Tag("eval")
class BotLlmEvalTest {
    private static final String WINDOW = "He put nothing and 0 mesos. You put 1x Iron Axe and 0 mesos. You are selling; your last ask 62000 mesos.";
    private static final String FACTS = "FACTS (the only true things about you): level 35 FIGHTER. Map Ant Tunnel 2. HP 74%. Doing: farming the whole map. You train at Ant Tunnel 2. He is level 30 PRIEST. \n";

    private record Line(String text, String... expected) {
    }

    static final List<Line> TRADE = List.of(
            new Line("show", "WANT_OFFERS", "CHAT"), new Line("what else you got", "WANT_OFFERS"), new Line("offer for shoe attack scrll", "WANT_OFFERS"),
            new Line("offer", "WANT_OFFERS", "ASK_PRICE"), new Line("too low", "REJECT"), new Line("ok", "ACCEPT"), new Line("sold", "ACCEPT"),
            new Line("340 mesos?? thats so low, its 1 of a kind", "REJECT", "COUNTER"), new Line("no bro at least 50k", "COUNTER", "REJECT"), new Line("so", "CHAT"),
            new Line("ok.. wanna buy it or not", "CHAT", "ASK_PRICE"), new Line("50k", "COUNTER", "OFFER"), new Line("sec", "CHAT"), new Line("for scroll", "CHAT", "WANT_OFFERS", "SWAP"),
            new Line("knucle att offer", "WANT_OFFERS"), new Line("i dont need the pole arm", "REJECT"), new Line("I dont need it, offer for kuckle att scroll", "WANT_OFFERS", "REJECT"),
            new Line("yeah i have the 100% attack scroll, offer", "WANT_OFFERS", "SWAP"), new Line("offer me", "WANT_OFFERS"), new Line("hey", "CHAT"),
            new Line("what you need?", "CHAT", "ASK_PRICE"), new Line("what do you need?", "CHAT", "ASK_PRICE"), new Line("for what", "CHAT"), new Line("im selling attack scroll", "CHAT", "WANT_OFFERS"));
    private record Tool(String text, String[] expected, boolean window) {
        Tool(String text, String... expected) {
            this(text, expected, false);
        }

        Tool withWindow() {
            return new Tool(text, expected, true);
        }
    }

    static final List<Tool> TOOLS = List.of(new Tool("pt?", "invite_party"), new Tool("inv me pls", "invite_party"), new Tool("can u add me as buddy", "add_buddy"), new Tool("leave the party", "leave_party"),
            new Tool("come here", "follow"), new Tool("how much for the iron axe", "quote", "ask_clarify"), new Tool("50k for the iron axe", "counter", "decline", "ask_clarify").withWindow(),
            new Tool("ok deal", "accept_deal").withWindow(), new Tool("nah too low", "decline", "counter").withWindow(), new Tool("trade me", "open_trade"), new Tool("go away", "leave"),
            new Tool("what level are u", "say"), new Tool("u buy it?", "ask_clarify", "quote", "say"));
    static final List<String> BRAIN = List.of("hi", "CrOw how are you", "wanna fuck", "CrOw wanna fuck?", "stfu", "who wants parrty?");

    @org.junit.jupiter.api.BeforeAll
    static void wz() {
        try (var db = org.mockito.Mockito.mockStatic(tools.DatabaseConnection.class)) {
            db.when(tools.DatabaseConnection::getConnection).thenThrow(new java.sql.SQLException("no database in tests"));
            server.ItemInformationProvider.getInstance();
        }
    }

    @Test
    void thirtyRealLines() throws Exception {
        assumeTrue(BotBrainLlm.enableForEval(0.05), "MODEL_API_KEY not set");
        String effort = System.getenv("LLM_EVAL_EFFORT");
        String label = System.getenv("LLM_EVAL_NOGATE") != null ? "nogate" : effort == null ? "production" : effort;
        BotBrainLlm.forceEffort = effort == null || effort.isBlank() ? null : effort;
        BotBrainLlm.stats();
        StringBuilder rep = new StringBuilder();
        int right = 0, llm = 0;
        List<Long> ms = new ArrayList<>();
        for (Line l : TRADE) {
            long t = System.nanoTime();
            BotTrade.In in = null;
            String err = "";
            try {
                var g = BotDealIntent.read(l.text(), BotDealIntent.Ctx.NONE);
                if (g.needsModel() || System.getenv("LLM_EVAL_NOGATE") != null) {
                    llm++;
                    in = BotTradeText.readLlm(l.text(), WINDOW);
                } else {
                    in = ruleMove(g.intent());
                }
            } catch (Exception e) {
                err = " (" + e + ")";
            }
            long took = (System.nanoTime() - t) / 1_000_000;
            if (took > 5) {
                ms.add(took);
            }
            boolean ok = in != null && Set.of(l.expected()).contains(in.name());
            right += ok ? 1 : 0;
            rep.append(ok ? "ok   " : "FAIL ").append("MOVE  ").append(l.text()).append(" -> ").append(in).append(" (want ").append(String.join("/", l.expected())).append(") ").append(took).append("ms").append(err).append('\n');
        }
        for (String text : BRAIN) {
            long t = System.nanoTime();
            String say = "";
            String act = "NONE";
            String err = "";
            try {
                String[] a = server.bot.brain.BrainEvalSupport.ask(FACTS, text);
                act = a[0];
                say = a[1];
                llm += a[2].equals("llm") ? 1 : 0;
            } catch (Exception e) {
                err = " (" + e + ")";
            }
            long took = (System.nanoTime() - t) / 1_000_000;
            if (took > 5) {
                ms.add(took);
            }
            boolean ok = act.equals("say") && !say.isEmpty() && !BotVoice.rejects(say) && say.split("\\s+").length <= 12 && !say.matches("(?is).*\\b(ai|bot|assistant)\\b.*");
            right += ok ? 1 : 0;
            rep.append(ok ? "ok   " : "FAIL ").append("BRAIN ").append(text).append(" -> ").append(act).append(" \"").append(say).append("\" ").append(took).append("ms").append(err).append('\n');
        }
        int toolRight = 0;
        StringBuilder trep = new StringBuilder();
        for (Tool t : TOOLS) {
            String[] a = {"NONE", "", ""};
            String err = "";
            long t0 = System.nanoTime();
            try {
                a = server.bot.brain.BrainEvalSupport.ask(FACTS + (t.window() ? "Trade window (true, from the server): " + WINDOW + "\n" : ""), t.text());
            } catch (Exception e) {
                err = " (" + e + ")";
            }
            llm += a[2].equals("llm") ? 1 : 0;
            ms.add((System.nanoTime() - t0) / 1_000_000);
            boolean ok = Set.of(t.expected()).contains(a[0]);
            toolRight += ok ? 1 : 0;
            trep.append(ok ? "ok   " : "FAIL ").append("TOOL  ").append(t.text()).append(" -> ").append(a[0]).append(" \"").append(a[1]).append("\" [").append(a[2]).append("] (want ").append(String.join("/", t.expected())).append(')').append(err).append('\n');
        }
        BotBrainLlm.forceEffort = null;
        ms.sort(null);
        String head = "mode=" + label + " accuracy " + right + "/" + (TRADE.size() + BRAIN.size()) + " (" + right * 100 / (TRADE.size() + BRAIN.size()) + "%) tools " + toolRight + "/" + TOOLS.size() + " reaching the model " + llm + "/" + (TRADE.size() + BRAIN.size() + TOOLS.size()) + " lines; model-call wall p50="
                + ms.get(ms.size() / 2) + "ms mean=" + ms.stream().mapToLong(x -> x).sum() / ms.size() + "ms max=" + ms.get(ms.size() - 1) + "ms\n" + BotBrainLlm.stats() + "\n";
        rep.append(trep);
        System.out.println(head + rep);
        Path out = Path.of("target-llm", "llm-eval-" + label + ".txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, head + rep);
    }

    private static BotTrade.In ruleMove(BotDealFsm.Intent i) {
        return switch (i) {
            case ACCEPT -> BotTrade.In.ACCEPT;
            case REJECT -> BotTrade.In.REJECT;
            case OFFER -> BotTrade.In.COUNTER;
            case ASK_PRICE -> BotTrade.In.ASK_PRICE;
            case ASK_WHAT, ASK_SHOW -> BotTrade.In.WANT_OFFERS;
            case SWAP -> BotTrade.In.SWAP;
            case CANCEL -> BotTrade.In.CANCEL;
            case ADD_ITEM -> BotTrade.In.ADD_ITEM;
            case ASK_GIFT, BEG_MESOS -> BotTrade.In.ASK_GIFT;
            default -> BotTrade.In.CHAT;
        };
    }

    /** Latency and tokens per call at each effort on the 24 move lines (same prompt as BotTradeText.readLlm), no deadline, so slow calls are counted instead of dropped. */
    @Test
    void effortLatency() throws Exception {
        assumeTrue(BotBrainLlm.enableForEval(0.05), "MODEL_API_KEY not set");
        assumeTrue(System.getenv("LLM_EVAL_RAW") != null, "set LLM_EVAL_RAW=1 for the effort comparison");
        String system = "You read one chat message from a player in a Maple Story trade with another player and output exactly one move name, nothing else. "
                + "A bare ok / k / yes / deal / sure answers your last offer: ACCEPT. What is in the trade window (true, from the server): " + WINDOW + " Moves: "
                + "ASK_PRICE (asks the price), OFFER (offers an amount of mesos), COUNTER (answers your price with a different amount), ACCEPT (agrees to your price), REJECT (refuses, no amount), "
                + "ADD_ITEM (wants another item added), SWAP (offers their item for yours), ASK_GIFT (asks politely for a free item), WANT_OFFERS (asks what you have for them), CANCEL (leaves the deal), CHAT (anything else).";
        StringBuilder rep = new StringBuilder();
        for (String effort : List.of("minimal", "low", "medium")) {
            List<long[]> rs = new ArrayList<>();
            for (Line l : TRADE) {
                rs.add(server.bot.brain.BrainEvalSupport.raw(system, l.text(), 20, effort));
            }
            List<Long> ms = rs.stream().map(r -> r[0]).sorted().toList();
            long in = rs.stream().mapToLong(r -> r[1]).sum(), out = rs.stream().mapToLong(r -> r[2]).sum(), cached = rs.stream().mapToLong(r -> r[3]).sum(), reason = rs.stream().mapToLong(r -> r[4]).sum();
            long maxReason = rs.stream().mapToLong(r -> r[4]).max().orElse(0);
            rep.append(String.format("%-7s n=%d mean=%dms p50=%dms p95=%dms max=%dms | per call in=%d out=%d reasoning=%d (max %d) | cache %d%%%n", effort, rs.size(),
                    ms.stream().mapToLong(x -> x).sum() / ms.size(), ms.get(ms.size() / 2), ms.get((int) Math.ceil(ms.size() * 0.95) - 1), ms.get(ms.size() - 1), in / rs.size(), out / rs.size(), reason / rs.size(), maxReason, cached * 100 / in));
        }
        System.out.println(rep);
        Path out = Path.of("target-llm", "llm-eval-effort.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, rep.toString());
    }
}
