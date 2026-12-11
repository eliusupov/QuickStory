package server.bot.brain;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The cached prefix and the persona never change with memory; memory sits in the volatile tail. The scripted gate answers only exact commands. */
class BotPromptShapeTest {
    @Test
    void memoryOnlyChangesTheTail() {
        String mem = "What you remember about him (true, from your own past):\n- 3d ago: deal 1 with him: 58000 mesos\n";
        String a = BotLlmShared.with(BotBrainLlm.systemShort("Axebot, a level 35 FIGHTER", "FACTS: Map Henesys.\n", new ArrayDeque<>(), ""));
        String b = BotLlmShared.with(BotBrainLlm.systemShort("Axebot, a level 35 FIGHTER", "FACTS: Map Henesys.\n", new ArrayDeque<>(), mem));
        assertTrue(a.startsWith(BotLlmShared.TEXT) && b.startsWith(BotLlmShared.TEXT));
        int tail = a.indexOf("Recent chat:");
        assertEquals(a.substring(0, tail), b.substring(0, tail), "everything before the tail is byte-identical with and without memory");
        assertTrue(b.indexOf(mem) > b.indexOf("You are Axebot") && b.indexOf(mem) < b.indexOf("Recent chat:"));
        String l = BotBrainLlm.system("Axebot, a level 35 FIGHTER", "w", "inv", "(none)", new ArrayDeque<>(), true, mem);
        assertEquals(BotBrainLlm.system("Axebot, a level 35 FIGHTER", "w", "inv", "(none)", new ArrayDeque<>(), true, "").substring(0, l.indexOf("You are Axebot")), l.substring(0, l.indexOf("You are Axebot")));
    }

    @Test
    void prefixCarriesTheToolsTheSlangAndTheBrief() {
        String p = BotLlmShared.TEXT;
        for (String t : new String[]{"invite_party", "accept_party", "leave_party", "add_buddy", "open_trade", "quote", "offer", "counter", "accept_deal", "decline", "put_item", "put_mesos", "ask_clarify", "give_item", "follow", "stay"}) {
            assertTrue(p.contains(t), t);
        }
        assertTrue(BotLlmShared.with("You read one chat message").startsWith(BotLlmShared.PLAIN) && !BotLlmShared.PLAIN.contains("invite_party"), "reader tasks get the slim prefix");
        assertTrue(p.contains("pc? = price check") && p.contains("b/o = buyout") && p.contains("2.8%"));
        assertEquals(BotLlmShared.build(), BotLlmShared.TEXT, "built once, the same bytes every call");
    }

    @Test
    void exactGreetingsAreScriptedEverythingElseNeedsTheModel() {
        Random r = new Random(1);
        assertFalse(BotGate.read("hi", false, r).needsModel());
        assertTrue(BotGate.read("yo again", true, r).needsModel() || BotGate.read("yo again", true, r).byRule());
        assertFalse(BotGate.read("ty!", true, r).needsModel());
        assertFalse(BotGate.read("brb", false, r).needsModel());
        assertTrue(BotGate.read("wanna fuck", false, r).needsModel());
        assertTrue(BotGate.read("CrOw how are you", false, r).needsModel());
        assertTrue(BotGate.read("pt?", false, r).needsModel());
        assertTrue(BotGate.read("hi can i have 1k", false, r).needsModel());
        assertTrue(BotGate.read("hi", true, r).reply().matches(".*(again|oh hey).*"));
    }

    @Test
    void effortIsMinimalOnTheFastPathAndMediumOnAChatTurn() {
        assertEquals("minimal", BotBrainLlm.effortFor(20));
        assertEquals("minimal", BotBrainLlm.effortFor(BotBrainLlm.FAST_TOKENS));
        assertEquals("medium", BotBrainLlm.effortFor(BotBrainLlm.SHORT_TOKENS));
        assertEquals("medium", BotBrainLlm.effortFor(BotBrainLlm.FULL_TOKENS));
    }

    @Test
    void theRequestAsksForReasoningRoomAndJson() throws Exception {
        String[] body = new String[1];
        BotLlmClient c = new BotLlmClient((u, k, b, ms) -> {
            body[0] = b;
            return new BotLlmClient.Resp(200, "{\"choices\":[{\"message\":{\"content\":\"{}\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":900,\"completion_tokens_details\":{\"reasoning_tokens\":845}}}", 0);
        }, "k", () -> 0L, ms -> {
        }, () -> 0);
        BotLlmClient.Reply r = c.chat("u", "m", "s", "u", 1000, 5000, "medium", true);
        assertTrue(body[0].contains("\"reasoning_effort\":\"medium\"") && body[0].contains("\"response_format\":{\"type\":\"json_object\"}") && body[0].contains("\"max_tokens\":3000"), body[0]);
        assertEquals(845, r.reasoning());
        c.chat("u", "m", "s", "u", 20, 5000, "low", false);
        assertTrue(body[0].contains("\"max_tokens\":1020") && !body[0].contains("response_format"), body[0]);
    }
}
