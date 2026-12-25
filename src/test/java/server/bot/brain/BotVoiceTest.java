package server.bot.brain;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotVoiceTest {
    @Test
    void tradeLaneRunsAtMinimalEffortWithAShortDeadline() {
        assertEquals(BotLlmClient.MINIMAL, BotBrainLlm.TRADE_EFFORT);
        assertEquals(3_000, BotBrainLlm.TRADE_MS);
    }

    @Test
    void personaIsStablePerBotAndDiffersAcrossBots() {
        Set<BotVoice.Persona> seen = new HashSet<>();
        for (int id = 1000; id < 1020; id++) {
            assertEquals(BotVoice.persona(id), BotVoice.persona(id));
            seen.add(BotVoice.persona(id));
        }
        assertTrue(seen.size() >= 8, "distinct personas in 20 bots: " + seen.size());
    }

    @Test
    void sameLineLooksDifferentThroughDifferentBots() {
        Set<String> surfaces = new HashSet<>();
        for (int id = 1000; id < 1020; id++) {
            surfaces.add(BotVoice.style(id, "Thanks, please come to the map", new Random(7)));
        }
        assertTrue(surfaces.size() >= 8, "distinct surfaces: " + surfaces);
    }

    @Test
    void aFixedBotKeepsItsCaps() {
        for (int id = 1000; id < 1040; id++) {
            BotVoice.Persona p = BotVoice.persona(id);
            for (int seed = 0; seed < 20; seed++) {
                String out = BotVoice.style(id, "Thanks, please come to the map", new Random(seed));
                switch (p.caps()) {
                    case LOWER, SHOUT -> assertTrue(Character.isLowerCase(out.charAt(0)), out); // a long line is never shouted
                    case SENTENCE -> assertTrue(Character.isUpperCase(out.charAt(0)), out);
                }
            }
        }
    }

    @Test
    void numbersSurviveTheStyle() {
        for (int id = 1000; id < 1100; id++) {
            for (int seed = 0; seed < 10; seed++) {
                String out = BotVoice.style(id, "deal, 1,250,000 mesos for the Iron Axe x2", new Random(seed));
                assertTrue(out.contains("1,250,000") && out.contains("x2"), out);
            }
        }
    }

    /** Every scripted line too: any string in the bots' code that the filter would star out fails here, except names and patterns that are never said. */
    @Test
    void neverSwearsAndNeverSaysCc() throws Exception {
        for (String bad : List.of("cc plz", "CC?", "this map is full lol cc", "cc3", "im ccing", "cc'd", "wtf", "oh damn", "bullshit", "f*** it", "dumbass", "what the hell", "ur a FAG")) {
            assertTrue(BotVoice.rejects(bad) && BotVoice.leaks(bad), bad);
        }
        for (String good : List.of("savage blow", "come ch3", "im on ch 12", "accept", "nice class", "pass me the glass", "hello", "grape juice", "2*3", "lmao ok", "success")) {
            assertFalse(BotVoice.swears(good), good);
        }
        java.util.regex.Pattern literal = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
        List<String> said = new java.util.ArrayList<>();
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main"))) {
            for (var f : files.filter(x -> x.toString().replace('\\', '/').contains("server/bot/") && x.toString().endsWith(".java") || x.toString().endsWith("-lines.tsv")).toList()) {
                for (String l : java.nio.file.Files.readAllLines(f)) {
                    if (l.contains("Pattern.compile(") || l.contains(".matches(")) {
                        continue;
                    }
                    if (f.toString().endsWith(".tsv")) {
                        said.add(l.substring(l.lastIndexOf('\t') + 1));
                    }
                    literal.matcher(l).results().forEach(m -> said.add(m.group(1)));
                }
            }
        }
        assertTrue(said.size() > 3000, "lines read: " + said.size());
        assertEquals(List.of(), said.stream().filter(x -> x.length() <= 90 && !x.matches(".*[\\\\|^].*") && !List.of("cc", "he lowballs").contains(x)) // patterns, prompts, parser words, a memory note
                .filter(BotVoice::swears).toList());
    }

    @Test
    void filterRejectsTheAssistantRegister() {
        for (String bad : List.of("Hey there! How's your day going?", "Need anything?", "I'd be happy to help", "Certainly, one moment", "sure thing - coming",
                "that is fine \u2014 come over", "let me know if you need more", "How can I assist you today", "i hope you are having a great time with the game right now ok")) {
            assertTrue(BotVoice.rejects(bad), bad);
        }
        for (String good : List.of("yo", "lol no", "im in ant tunnel 2", "kk omw", "cant rn, in pq", "wat u selling")) {
            assertFalse(BotVoice.rejects(good), good);
        }
    }

    @Test
    void machineTextNeverReachesChat() {
        AtomicInteger sent = new AtomicInteger();
        for (String leak : List.of("Brain offline.", "Something broke: java.net.ConnectException", "I did not get that.", "HTTP 500", "LM Studio timed out", "{\"action\":\"say\"}")) {
            BotVoice.deliver(1001, leak, 0, s -> sent.incrementAndGet());
            assertNullStyled(leak);
        }
        assertEquals(0, sent.get());
    }

    private static void assertNullStyled(String leak) {
        assertEquals(null, BotVoice.styled(1001, leak));
    }

    @Test
    void typingTimeGrowsWithLengthAndShrinksByTheModelTime() {
        long shortLine = BotVoice.delayMs(1001, "yo", 0, new Random(1));
        long longLine = BotVoice.delayMs(1001, "im training at ant tunnel 2 rn", 0, new Random(1));
        assertTrue(longLine > shortLine);
        assertTrue(BotVoice.delayMs(1001, "yo", 5_000, new Random(1)) < shortLine);
        assertEquals(0, BotVoice.delayMs(1001, "yo", 60_000, new Random(1)));
        assertTrue(shortLine >= BotVoice.THINK_MIN_MS);
    }

    @Test
    void noEmoteOnANumberLineAndNoAdPrefixInTalk() {
        for (int id = 1000; id < 1060; id++) {
            for (int seed = 0; seed < 30; seed++) {
                String out = BotVoice.style(id, "S> gfa 60 2.9k", new Random(seed), BotVoice.Register.TALK);
                assertFalse(out.matches("(?i).*(:p|xd|lol|:d|\\^\\^|haha|heh|:\\)).*"), out);
                assertFalse(out.toLowerCase().startsWith("s>"), out);
                assertFalse(out.equals(out.toUpperCase()), out);
            }
        }
    }
}
