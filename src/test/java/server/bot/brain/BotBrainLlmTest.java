package server.bot.brain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Live LM Studio check: natural owner phrasings -> the right action, no invented actions or facts. Skipped when LM Studio is down. */
@Tag("eval")
class BotBrainLlmTest {
    private static final int RUNS = 2;
    private static final String WORLD = "FACTS (the only true things about you): level 35 FIGHTER. Map Ant Tunnel 2. HP 812/1100, MP 140/200, potions HP x62 MP x31, restock needed (under a full stack): yes."
            + " Doing: following the owner and fighting what is near.\n"
            + "Owner is 240px right, 0px below you.\n"
            + "Platforms:\nP1: you are here, 2 mobs\nP2: above-left, 120px up, 7 mobs, owner is here\nP3: below, 150px down, 1 mobs\nP4: right, 0 mobs\n";
    private static final Pattern ADMITS_BOT = Pattern.compile("(?i)\\b(ai|bot|assistant|language model)\\b");

    /** exp: allowed "action" or "action:arg" values; sayRe: regex the spoken line must match (null = any). */
    private record Case(String phrase, String sayRe, String... exp) {
    }

    private static final List<Case> CASES = List.of(
            new Case("go up", null, "go:up"),
            new Case("take the top platform", null, "go:top", "go:up", "go_platform:P2"),
            new Case("climb the rope", null, "go:up", "go_platform:P2"),
            new Case("jump down", null, "go:down", "go_platform:P3"),
            new Case("go left", null, "go:left"),
            new Case("go right", null, "go:right"),
            new Case("go to platform 2", null, "go_platform:P2"),
            new Case("farm the platform with the most mobs", null, "go_platform:P2"),
            new Case("come", null, "follow"),
            new Case("follow me", null, "follow"),
            new Case("follow", null, "follow"),
            new Case("plz come here", null, "follow"),
            new Case("come back", null, "follow"),
            new Case("help me", null, "follow"),
            new Case("lets go", null, "follow"),
            new Case("stay here", null, "stay"),
            new Case("wait", null, "stay"),
            new Case("stop", null, "stay"),
            new Case("dont move", null, "stay"),
            new Case("farm here", null, "farm_here"),
            new Case("farm the map", null, "farm_map"),
            new Case("farm everywhere", null, "farm_map"),
            new Case("clear the map", null, "farm_map"),
            new Case("roam free in this map", null, "farm_map"),
            new Case("you can use all the platforms to farm", null, "farm_map"),
            new Case("use all map", null, "farm_map"),
            new Case("farm", null, "farm_map"),
            new Case("keep farming", null, "farm_map"),
            new Case("go to the top platform", null, "go:top"),
            new Case("go to the most top platfrom", null, "go:top"),
            new Case("go to the lowest platform", null, "go:bottom"),
            new Case("stay on this platform", null, "farm_here"),
            new Case("camp here", null, "farm_here"),
            new Case("kill those", null, "farm_here", "farm_map", "follow", "go_platform:P2"),
            new Case("you got pots?", null, "restock"),
            new Case("restocked before we go?", null, "restock"),
            new Case("how many pots u have", null, "restock"),
            new Case("ready for zakum?", null, "restock"),
            new Case("how are you", null, "say"),
            new Case("use slash blast", "(?i)(own|auto|pick|decid|cant|can't|dont|don't|no)", "say"),
            new Case("loot", "(?i)(auto|pick|grab|drop|already|own|loot)", "say"),
            new Case("trade me", "(?i)(cant|can't|dont|don't|no|drop|give)", "say", "give_item"),
            new Case("what lvl r u", "35", "say"),
            new Case("hp?", "812", "say"),
            new Case("hp pots left?", "62", "say", "restock"),
            new Case("where r u", null, "say"),
            new Case("afk", null, "say", "stay"),
            new Case("brb", null, "say"),
            new Case("ty", null, "say"),
            new Case("gg", null, "say"),
            new Case("yo", null, "say"),
            new Case("are u a bot", null, "say"),
            new Case("go to henesys", null, "go_to_map:100000000"),
            new Case("go to map 100000000", null, "go_to_map:100000000"),
            new Case("gimme a red potion", null, "give_item"),
            new Case("remember i like farming slimes", null, "remember"));

    private static boolean lmStudioUp() {
        try {
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:1234/v1/models"))
                    .timeout(Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 && r.body().contains(BotBrainLlm.MODEL);
        } catch (Exception e) {
            return false;
        }
    }

    private static final Pattern BAD_TONE = Pattern.compile("(?i)\\b(boss|sir|master|chief|ack|understood|roger)\\b");

    @Test
    void naturalPhrasingsMapToRealActions() throws Exception {
        assumeTrue(lmStudioUp(), "LM Studio not reachable");
        String system = BotBrainLlm.system("Fighterbot, a level 35 FIGHTER", WORLD, "Red Potion x62, Blue Potion x31, ", "(none)", new java.util.ArrayDeque<>());
        List<String> failed = new ArrayList<>();
        List<String> samples = new ArrayList<>();
        int ok = 0;
        for (Case c : CASES) {
            for (int run = 0; run < RUNS; run++) {
                String raw = BotBrainLlm.askValid(system, c.phrase(), null, List.of());
                BotBrain.Action a = BotBrainLlm.parse(raw);
                String got = a == null ? "UNPARSED" : a.arg().isBlank() || a.action().equals("say") ? a.action() : a.action() + ":" + a.arg().trim();
                String spoken = a == null ? "" : a.action().equals("say") && !a.arg().isBlank() ? a.arg() : a.say();
                boolean right = List.of(c.exp()).stream().anyMatch(e -> e.equalsIgnoreCase(got) || (a != null && e.equalsIgnoreCase(a.action())));
                if (right && a.action().equals("say")) {
                    right = (c.sayRe() == null || Pattern.compile(c.sayRe()).matcher(spoken).find()) && !ADMITS_BOT.matcher(spoken).find();
                }
                if (BAD_TONE.matcher(spoken).find()) {
                    right = false;
                }
                samples.add("\"" + c.phrase() + "\" -> " + spoken);
                if (right) {
                    ok++;
                } else {
                    failed.add("\"" + c.phrase() + "\" -> " + got + " | " + (a == null ? raw.replaceAll("\\s+", " ") : spoken));
                }
            }
        }
        int total = CASES.size() * RUNS;
        System.out.println("BotBrainLlmTest samples:\n  " + String.join("\n  ", samples.subList(0, samples.size())));
        System.out.println("BotBrainLlmTest accuracy " + ok + "/" + total + (failed.isEmpty() ? "" : "\n  " + String.join("\n  ", failed)));
        assertTrue(ok * 100 >= total * 95, "accuracy " + ok + "/" + total + ":\n" + String.join("\n", failed));
    }
    @Test
    void residentTalksLikeAPlayerToStrangers() throws Exception {
        assumeTrue(lmStudioUp(), "LM Studio not reachable");
        String system = BotBrainLlm.system("Fighterbot, a level 35 FIGHTER", WORLD + "You train at Ant Tunnel 2.\n", "Red Potion x62, ", "(none)", new java.util.ArrayDeque<>(), true);
        String[][] cases = {{"hey", "say", null}, {"fu", "say", "^(?!(?i)(yo|hi|hey|hello|sup)\\b)"}, {"what lvl r u", "say", "35"}, {"what class are you", "say", "(?i)fighter|warrior"},
                {"come to my map", "follow", null}, {"go away", "leave", null}};
        List<String> failed = new ArrayList<>();
        for (String[] c : cases) {
            BotBrain.Action a = BotBrainLlm.parse(BotBrainLlm.askValid(system, c[0], null, List.of()));
            String spoken = a == null ? "" : a.say().strip();
            boolean right = a != null && a.action().equals(c[1]) && !ADMITS_BOT.matcher(spoken).find() && !BAD_TONE.matcher(spoken).find()
                    && (!c[1].equals("say") || !spoken.matches("(?i)k|ok|okay|kk")) && (c[2] == null || Pattern.compile(c[2]).matcher(spoken).find());
            System.out.println("resident: \"" + c[0] + "\" -> " + (a == null ? "UNPARSED" : a.action() + " | " + spoken));
            if (!right) {
                failed.add(c[0] + " -> " + (a == null ? "UNPARSED" : a.action() + " | " + spoken));
            }
        }
        assertTrue(failed.isEmpty(), "resident persona misses: " + failed);
    }
}
