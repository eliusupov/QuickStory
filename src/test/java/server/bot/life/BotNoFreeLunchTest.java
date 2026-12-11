package server.bot.life;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Every place bot code can put an item, mesos, NX or a pet into a character from nothing. Anything new must be an earn or a purchase, or be listed here on purpose. */
class BotNoFreeLunchTest {
    private static final List<String> GRANTS = List.of("gainMeso(", "setMeso(", "addById(", "addFromDrop(", "createPet(", "gainCash(", "UPDATE characters SET meso", "UPDATE accounts SET nx", "gainItem(");

    // BotCreate: only gainMeso(-gift) (the main pays an alt) and the alt's meso column holding that gift
    // BotChair: the Relaxer, a starter of every veteran creator (CharacterFactory recipes), worth nothing (BotValue)
    // BotLook: the cash shop purchase, debiting NX the way CashOperationHandler does, and its refund when the bag is full
    // BotSeed: test-only seeding of a character (BotSim); production only cleans (BotSeed.clean)
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "BotCreate.java", Set.of("gainMeso(", "UPDATE characters SET meso"),
            "BotChair.java", Set.of("addById("),
            "BotLook.java", Set.of("gainCash("),
            "BotSeed.java", Set.of("gainMeso(", "addById("));

    @Test
    void botCodeGrantsNothingOutOfThinAir() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/server/bot"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String name = f.getFileName().toString();
                String text = Files.readString(f);
                for (String g : GRANTS) {
                    if (text.contains(g) && !ALLOWED.getOrDefault(name, Set.of()).contains(g)) {
                        found.add(name + ": " + g);
                    }
                }
            }
        }
        assertEquals(List.of(), found);
    }

    @Test
    void creationGivesNoMesosAndSeedingHasNoCaller() throws IOException {
        String create = Files.readString(Path.of("src/main/java/server/bot/life/BotCreate.java"));
        assertEquals(List.of("main.gainMeso(-gift, false);"), create.lines().map(String::strip).filter(l -> l.contains("gainMeso(")).toList(), "a new bot starts with no mesos");
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<String> callers = new ArrayList<>();
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (!f.getFileName().toString().equals("BotSeed.java") && Files.readString(f).contains("BotSeed.seed(")) {
                    callers.add(f.getFileName().toString());
                }
            }
            assertEquals(List.of(), callers, "BotSeed.seed gives gear, potions and mesos: tests only");
        }
    }
}
