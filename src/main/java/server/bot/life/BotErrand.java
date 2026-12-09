package server.bot.life;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.Pet;
import constants.id.NpcId;
import net.server.channel.handlers.SpawnPetHandler;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.CashShop;
import server.life.NPC;
import server.maps.MapleMap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Town errands at the start of a TOWN/AFK activity, through the real NPC scripts and handlers: a Gachapon ticket, a Regular Cab ride, the pet out of the cash inventory. */
final class BotErrand {
    // behaviour, not game data
    static final int GACHA_PCT = 12, TAXI_PCT = 8, PET_PCT = 20; // per activity start, each alone
    static final int TAXI_SPARE = 3; // the fare is at most 1/3 of his mesos

    enum Kind { GACHA, TAXI, PET }

    private static final int[] CABS = {1012000, 1022001, 1032000, 1052016};
    private static final int LAST_VICTORIA_TOWN = 104000000;
    private static final Pattern MAPS = Pattern.compile("var maps = \\[([^\\]]*)\\]");
    private static final Pattern COST = Pattern.compile("var cost = \\[([^\\]]*)\\]");
    private static final Map<Integer, Kind> PENDING = new ConcurrentHashMap<>();
    private static final SpawnPetHandler SPAWN_PET = new SpawnPetHandler();

    private BotErrand() {
    }

    /** Rolls at the start of an activity: at most one errand, done on his first tick in the town. */
    static void begin(Character c, BotLife.Activity a) {
        PENDING.remove(c.getId());
        if (a == BotLife.Activity.FMSHOP) {
            return;
        }
        int roll = Bot.rng().nextInt(100);
        Kind k = roll < GACHA_PCT ? Kind.GACHA : roll < GACHA_PCT + TAXI_PCT ? Kind.TAXI : roll < GACHA_PCT + TAXI_PCT + PET_PCT ? Kind.PET : null;
        if (k != null) {
            PENDING.put(c.getId(), k);
        }
    }

    /** Does the pending errand if the town has what it needs; returns the town he now lives in. */
    static int run(Bot b, Character c, MapleMap map, int town) {
        Kind k = PENDING.remove(c.getId());
        if (k == null) {
            return town;
        }
        switch (k) {
            case GACHA -> gacha(c);
            case PET -> pet(c);
            case TAXI -> {
                int to = taxi(c, Bot.rng());
                return to > 0 ? to : town;
            }
        }
        return town;
    }

    /** One ticket (his own, else bought with NX in the Cash Shop) into the town's Gachapon NPC; true when he got something. */
    static boolean gacha(Character c) {
        NPC n = null;
        for (int id = NpcId.GACHAPON_MIN; id <= NpcId.GACHAPON_MAX && n == null; id++) {
            n = BotTravel.npc(c, id);
        }
        if (n == null || !free(c)) {
            return false;
        }
        if (c.getItemQuantity(BotLook.TICKET, false) == 0) {
            int sn = BotLook.ticket(c.getCashShop().getCash(CashShop.NX_CREDIT));
            if (sn < 0 || BotLook.buy(c, sn) == null) {
                return false;
            }
        }
        Map<Integer, Integer> before = held(c);
        if (!talk(c, n, "gachapon", 0)) {
            return false;
        }
        for (Map.Entry<Integer, Integer> e : held(c).entrySet()) {
            int gained = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (gained > 0) {
                BotEvents.emit(c, BotEvents.Kind.ERRAND, Kind.GACHA.ordinal(), e.getKey(), gained, n.getId());
                return true;
            }
        }
        return false;
    }

    /** The cab to another Victoria town whose fare is a small part of his mesos; the destination, or 0. The fare and warp are the script's. */
    static int taxi(Character c, Random rnd) {
        NPC n = null;
        for (int i = 0; i < CABS.length && n == null; i++) {
            n = BotTravel.npc(c, CABS[i]);
        }
        if (n == null) {
            return 0;
        }
        List<int[]> ways = new ArrayList<>(); // script index, map, fare
        try {
            String src = Files.readString(Path.of("scripts", "npc", n.getId() + ".js"));
            int[] maps = nums(MAPS, src);
            int[] cost = nums(COST, src);
            for (int i = 0; i < maps.length; i++) {
                int fare = c.getJob().getId() == 0 ? cost[i] / 10 : cost[i];
                if (maps[i] != c.getMapId() && maps[i] <= LAST_VICTORIA_TOWN && (long) fare * TAXI_SPARE <= c.getMeso()) {
                    ways.add(new int[]{i, maps[i], fare});
                }
            }
        } catch (IOException | RuntimeException e) {
            return 0;
        }
        if (ways.isEmpty()) {
            return 0;
        }
        int[] w = ways.get(rnd.nextInt(ways.size()));
        int meso = c.getMeso();
        if (!talk(c, n, null, -1, w[0], -1) || c.getMapId() != w[1]) {
            return 0;
        }
        BotEvents.emit(c, BotEvents.Kind.ERRAND, Kind.TAXI.ordinal(), w[1], meso - c.getMeso(), n.getId());
        return w[1];
    }

    /** A pet from the cash inventory, when none is out and it is fed: the client's spawn-pet packet. */
    static boolean pet(Character c) {
        for (Pet p : c.getPets()) {
            if (p != null) {
                return false;
            }
        }
        for (Item it : c.getInventory(InventoryType.CASH).list()) {
            Pet p = it.getPet();
            if (p != null && !BotPet.hungry(p)) {
                SPAWN_PET.handlePacket(BotPackets.in(BotActs.spawnPet(0, it.getPosition(), false)), c.getClient());
                if (c.getPetIndex(p) >= 0) {
                    BotEvents.emit(c, BotEvents.Kind.ERRAND, Kind.PET.ordinal(), it.getItemId(), 0, 0);
                    return true;
                }
            }
        }
        return false;
    }

    /** Click the NPC (a script of its own name, as NPCTalkHandler picks for the Gachapons), then answer each step with Next/Yes and the selection. */
    private static boolean talk(Character c, NPC n, String script, int... steps) {
        Client cl = c.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        if (!nsm.start(cl, n.getId(), n.getObjectId(), script, c)) {
            return false;
        }
        for (int s : steps) {
            if (cl.getCM() != null) {
                nsm.action(cl, (byte) 1, (byte) 0, s);
            }
        }
        nsm.dispose(cl);
        c.setMapTransitionComplete();
        return true;
    }

    private static boolean free(Character c) {
        for (InventoryType t : BAGS) {
            if (c.getInventory(t).getNextFreeSlot() < 0) {
                return false;
            }
        }
        return true;
    }

    private static final InventoryType[] BAGS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};

    private static Map<Integer, Integer> held(Character c) {
        Map<Integer, Integer> m = new HashMap<>();
        for (InventoryType t : BAGS) {
            for (Item it : c.getInventory(t).list()) {
                m.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
            }
        }
        return m;
    }

    private static int[] nums(Pattern p, String src) {
        Matcher m = p.matcher(src);
        if (!m.find()) {
            throw new IllegalStateException("no table");
        }
        return Arrays.stream(m.group(1).split(",")).mapToInt(x -> Integer.parseInt(x.trim())).toArray();
    }
}
