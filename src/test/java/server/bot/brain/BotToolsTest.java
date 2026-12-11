package server.bot.brain;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotBrain.Action;
import server.bot.brain.BotTools.Result;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every tool against a stubbed game: a valid call acts, an invalid one becomes a short rule line or a question and changes nothing. No network. */
class BotToolsTest {
    private final List<String> did = new ArrayList<>();
    private boolean sameMap = true, busy, speakerParty, botParty, room = true, pending, driver = true, tradeOk = true;

    private final BotTools.Trade trade = new BotTools.Trade() {
        private Result r(String what) {
            did.add(what);
            return tradeOk ? new Result(true, "", "") : new Result(false, "over band", "");
        }

        public Result openTrade() {
            return r("open");
        }

        public Result quote(int item, String variant) {
            did.add("quote " + item + " " + variant);
            return new Result(true, "", "iron axe 62k");
        }

        public Result offer(int item, long mesos) {
            return r("offer " + item + " " + mesos);
        }

        public Result counter(long mesos) {
            return r("counter " + mesos);
        }

        public Result acceptDeal() {
            return r("accept");
        }

        public Result decline(String reason) {
            return r("decline " + reason);
        }

        public Result putItem(int item, int qty) {
            return r("put " + item + "x" + qty);
        }

        public Result putMesos(long mesos) {
            return r("mesos " + mesos);
        }

        public Result askClarify(String slot) {
            did.add("clarify " + slot);
            return new Result(true, "", "which one?");
        }
    };

    private final BotTools.Hands hands = new BotTools.Hands() {
        public boolean sameMap() {
            return sameMap;
        }

        public boolean busy() {
            return busy;
        }

        public boolean speakerInParty() {
            return speakerParty;
        }

        public boolean botInParty() {
            return botParty;
        }

        public boolean partyRoom() {
            return room;
        }

        public boolean pendingInvite() {
            return pending;
        }

        public boolean invite() {
            did.add("invite");
            return true;
        }

        public boolean acceptInvite() {
            did.add("accept invite");
            return true;
        }

        public boolean leaveParty() {
            did.add("leave pt");
            return true;
        }

        public boolean addBuddy() {
            did.add("buddy");
            return true;
        }

        public int bagItem(String n) {
            return n.equalsIgnoreCase("iron axe") ? 1302000 : -1;
        }

        public int have(int id) {
            return 3;
        }

        public int catalogItem(String n) {
            return n.equalsIgnoreCase("iron axe") ? 1302000 : n.equalsIgnoreCase("machete") ? 1332000 : -1;
        }

        public BotTools.Trade trade() {
            return driver ? trade : null;
        }
    };

    private BotTools.Out run(String tool, String say, String... kv) {
        Map<String, String> args = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put(kv[i], kv[i + 1]);
        }
        String arg = args.getOrDefault(BotBrainLlm.ARG_KEY.getOrDefault(tool, ""), "");
        return BotTools.run(hands, new Action(tool, arg, Integer.parseInt(args.getOrDefault("qty", "1")), say, args, ""), say);
    }

    @Test
    void inviteParty() {
        assertEquals("inv sent", run("invite_party", "").say());
        assertEquals(List.of("invite"), did);
        did.clear();
        sameMap = false;
        BotTools.Out far = run("invite_party", "sure");
        assertEquals("where r u", far.say());
        assertFalse(far.spoken(), "a rule line is still to be said by the brain");
        sameMap = true;
        busy = true;
        assertEquals("busy rn, sry", run("invite_party", "sure").say());
        busy = false;
        speakerParty = true;
        assertEquals("u r already in a pt", run("invite_party", "sure").say());
        speakerParty = false;
        room = false;
        assertEquals("my pt is full", run("invite_party", "sure").say());
        assertEquals(List.of(), did, "a refused call changes nothing");
    }

    @Test
    void acceptAndLeaveParty() {
        assertEquals("inv me and ill join", run("accept_party", "ok").say());
        pending = true;
        assertEquals("ok", run("accept_party", "ok").say());
        assertEquals("im not in a pt", run("leave_party", "ok").say());
        botParty = true;
        assertEquals("ok bye", run("leave_party", "").say());
        assertEquals(List.of("accept invite", "leave pt"), did);
    }

    @Test
    void addBuddy() {
        assertEquals("added u", run("add_buddy", "").say());
        assertEquals(List.of("buddy"), did);
    }

    @Test
    void quoteUsesTheDriversLineNotTheModels() {
        BotTools.Out o = run("quote", "its 5 mesos", "item", "iron axe", "variant", "clean");
        assertEquals("iron axe 62k", o.say());
        assertEquals("llm tool=quote", o.how());
        assertTrue(o.spoken(), "the driver said it already: the brain must not say it again");
        assertEquals(List.of("quote 1302000 clean"), did);
        assertEquals("which item?", run("quote", "", "item", "gold bar").say());
    }

    @Test
    void offerCounterPutAccept() {
        run("offer", "ok", "item", "machete", "price", "9.5k");
        run("counter", "", "price", "50k");
        run("put_item", "", "item", "iron axe", "qty", "9");
        run("put_mesos", "", "amount", "1.2m");
        run("accept_deal", "");
        run("decline", "", "reason", "too low");
        assertEquals(List.of("offer 1332000 9500", "counter 50000", "put 1302000x3", "mesos 1200000", "accept", "decline too low"), did);
    }

    @Test
    void badInputsBecomeQuestionsAndTouchNothing() {
        assertEquals("how much?", run("offer", "", "item", "machete", "price", "lots").say());
        assertEquals("which item?", run("offer", "", "item", "gold bar", "price", "5k").say());
        assertEquals("which one? dont have that", run("put_item", "", "item", "machete").say());
        assertEquals("how much?", run("counter", "", "price", "-5").say());
        assertEquals(List.of(), did);
    }

    @Test
    void driverRefusalBecomesAQuestionNeverSilence() {
        tradeOk = false;
        BotTools.Out o = run("offer", "", "item", "machete", "price", "500m");
        assertEquals("which one?", o.say());
        assertTrue(o.how().contains("invalid: over band"), o.how());
        assertNotNull(o.say());
    }

    @Test
    void noDriverMeansARuleLine() {
        driver = false;
        assertEquals("trade me and ill look", run("accept_deal", "").say());
        assertEquals("which one? hm", run("ask_clarify", "which one? hm", "question", "which one? hm").say());
    }

    @Test
    void askClarifyUsesTheQuestion() {
        assertEquals("which one?", run("ask_clarify", "", "question", "62k for which one?").say());
    }

    @Test
    void mesosParsing() {
        assertEquals(58_000, BotTools.mesos("58k"));
        assertEquals(1_200_000, BotTools.mesos("1.2m"));
        assertEquals(1_500_000, BotTools.mesos("1,500,000"));
        assertEquals(500_000, BotTools.mesos("half a mil"));
        assertEquals(-1, BotTools.mesos("lots"));
        assertEquals(-1, BotTools.mesos("0"));
    }

    @Test
    void parseReadsToolsAndTheOlderShape() {
        Action a = BotBrainLlm.parse("{\"tool\":\"offer\",\"args\":{\"item\":\"iron axe\",\"price\":\"50k\"},\"say\":\"\",\"mem\":\"he lowballs\"}");
        assertEquals("offer", a.action());
        assertEquals("iron axe", a.arg());
        assertEquals("50k", a.arg("price"));
        assertEquals("he lowballs", a.mem());
        assertNull(BotBrainLlm.parse("{\"tool\":\"offer\",\"args\":{\"item\":\"iron axe\"},\"say\":\"\"}"), "an offer without a price is not a call");
        assertNull(BotBrainLlm.parse("{\"tool\":\"hack\",\"args\":{},\"say\":\"x\"}"));
        assertEquals(new Action("give_item", "Red Potion", 5, "here"), BotBrainLlm.parse("{\"action\":\"give_item\",\"arg\":\"Red Potion\",\"qty\":5,\"say\":\"here\"}"));
        assertEquals("go", BotBrainLlm.parse("{\"tool\":\"go\",\"args\":{\"dir\":\"up\"},\"say\":\"k\"}").action());
        assertEquals("invite_party", BotBrainLlm.parse("noise {\"tool\":\"invite_party\",\"args\":{},\"say\":\"inv sent\"} noise").action());
    }
}
