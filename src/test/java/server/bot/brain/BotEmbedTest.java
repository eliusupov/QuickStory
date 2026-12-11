package server.bot.brain;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The local MiniLM model (models/, not in git): skipped when the files are absent; nothing here touches the network. */
class BotEmbedTest {
    @Test
    void withoutWarmTheModelIsOffAndMemoryUsesHashedVectors() {
        assertNull(BotEmbed.of("hello"));
        assertEquals(256, BotMemory.Embed.of("hello").length);
    }

    @Test
    void tokenizerAndMeaningWithTheRealModel() throws Exception {
        assumeTrue(Files.exists(BotEmbed.MODEL) && Files.exists(BotEmbed.VOCAB), "model files not downloaded");
        BotEmbed e = BotEmbed.load(BotEmbed.MODEL, BotEmbed.VOCAB);
        assertArrayEquals(new int[]{101, 7592, 2088, 1010, 102}, e.tokens("Hello World,"), "bert-base-uncased ids");
        byte[] axe = e.embed("he paid 58k for the iron axe");
        assertEquals(BotEmbed.DIM, axe.length);
        byte[] same = e.embed("how much did the iron axe cost");
        byte[] other = e.embed("where do i train at level 30");
        assertTrue(BotMemory.Embed.cos(axe, same) > BotMemory.Embed.cos(axe, other) + 0.1);
        long t0 = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            e.embed("he paid 58k for the iron axe, said he would send the rest later");
        }
        System.out.printf("embed: %.1f ms each, heap used %d MB%n", (System.nanoTime() - t0) / 50e6, (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20);
    }
}
