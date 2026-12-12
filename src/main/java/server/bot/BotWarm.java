package server.bot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.ItemInformationProvider;
import server.bot.life.BotQuest;
import server.bot.life.BotTravelMap;
import server.bot.move.BotNav;

/** Reads what the ticks would otherwise parse the first time they need it, on low-priority threads at server start. */
public final class BotWarm {
    private static final Logger log = LoggerFactory.getLogger(BotWarm.class);

    private BotWarm() {
    }

    public static void start() {
        Thread t = new Thread(() -> {
            try {
                BotNav.warm(BotTravelMap.visitable());
                ItemInformationProvider.getInstance().warm();
                BotQuest.warm();
            } catch (RuntimeException e) {
                log.warn("Bot warm-up failed: {}", e.toString());
            }
        }, "bot-warm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }
}
