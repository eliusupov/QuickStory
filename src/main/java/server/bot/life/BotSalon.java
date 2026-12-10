package server.bot.life;

import client.Character;
import client.Client;
import scripting.npc.NPCConversationManager;
import scripting.npc.NPCScriptManager;
import server.CashShop;
import server.bot.BotEvents;
import server.life.NPC;
import server.maps.MapleMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A bot with a look goes to the town's salon NPCs: buys the VIP coupon in the Cash Shop and drives the NPC's own script to his theme's hair colour, lens colour, skin, and (all-out bots) one haircut and one face. */
final class BotSalon {
    enum Change { DYE, LENS, SKIN, CUT, FACE }

    /** A salon NPC: its map, what it does, the VIP coupon and the script's menu line for it. */
    record Stop(int npc, int map, Change change, int coupon, int menu) {
    }

    // v84 town salons (VIP / choose-from-list lines only): Henesys, Kerning, Orbis, Ludibrium
    static final List<Stop> STOPS = List.of(
            new Stop(1012103, 100000104, Change.CUT, 5150001, 1), new Stop(1012103, 100000104, Change.DYE, 5151001, 2),
            new Stop(1052004, 100000103, Change.FACE, 5152001, 2), new Stop(9200100, 100000103, Change.LENS, 5152013, 2),
            new Stop(1012105, 100000105, Change.SKIN, 5153000, 1),
            new Stop(1052100, 103000005, Change.CUT, 5150003, 1), new Stop(1052100, 103000005, Change.DYE, 5151003, 2),
            new Stop(2010001, 200000202, Change.CUT, 5150005, 1), new Stop(2010001, 200000202, Change.DYE, 5151005, 2),
            new Stop(2010002, 200000201, Change.FACE, 5152005, 2), new Stop(9200101, 200000201, Change.LENS, 5152014, 2),
            new Stop(2041007, 220000004, Change.CUT, 5150007, 1), new Stop(2041007, 220000004, Change.DYE, 5151007, 2),
            new Stop(2041010, 220000003, Change.FACE, 5152007, 2), new Stop(9200102, 220000003, Change.LENS, 5152015, 2),
            new Stop(2041013, 220000005, Change.SKIN, 5153002, 2));

    // behaviour, not game data: the all-out bots that already had their haircut / face
    private static final Set<Integer> CUT_DONE = ConcurrentHashMap.newKeySet();
    private static final Set<Integer> FACE_DONE = ConcurrentHashMap.newKeySet();

    private BotSalon() {
    }

    /** At most one change at the town's salon NPCs; true when his look changed. */
    static boolean visit(Character c) {
        BotStyle.Theme theme = BotStyle.theme(c.getId());
        if (theme == null) {
            return false;
        }
        for (Change want : wants(theme, BotStyle.zeal(c.getId()), c.getHair(), c.getFace(), c.getSkinColor().getId(), c.getId(),
                CUT_DONE.contains(c.getId()), FACE_DONE.contains(c.getId()))) {
            Stop stop = stop(c, want);
            if (stop != null) {
                return change(c, theme, stop);
            }
        }
        return false;
    }

    /** What he still wants changed, in order: hair colour, lens, then (zeal 2) skin, a haircut and a face; the first one his town offers is done. */
    static List<Change> wants(BotStyle.Theme t, int zeal, int hair, int face, int skin, long seed, boolean cut, boolean faced) {
        List<Change> l = new ArrayList<>();
        if (hair % 10 != BotStyle.pick(t.hair, seed)) {
            l.add(Change.DYE);
        }
        if (face / 100 % 10 != BotStyle.pick(t.lens, seed)) {
            l.add(Change.LENS);
        }
        if (zeal == 2 && skin != BotStyle.pick(t.skin, seed)) { // only the all-out few restyle their skin: the creation mix stays
            l.add(Change.SKIN);
        }
        if (zeal == 2 && !cut) {
            l.add(Change.CUT);
        }
        if (zeal == 2 && !faced) {
            l.add(Change.FACE);
        }
        return l;
    }

    /** The id he wants for a fixed target (colour, lens, skin), else a seeded pick of the offered ones; -1 when it is not offered. */
    static int choose(Change change, BotStyle.Theme t, int[] offered, int hair, int face, long seed) {
        int want = switch (change) {
            case DYE -> hair / 10 * 10 + BotStyle.pick(t.hair, seed);
            case LENS -> face / 1000 * 1000 + BotStyle.pick(t.lens, seed) * 100 + face % 100;
            case SKIN -> BotStyle.pick(t.skin, seed);
            case CUT, FACE -> offered.length == 0 ? -1 : offered[new Random(seed * 31 + change.ordinal()).nextInt(offered.length)];
        };
        for (int id : offered) {
            if (id == want) {
                return id;
            }
        }
        return -1;
    }

    private static Stop stop(Character c, Change change) {
        for (Stop s : STOPS) {
            if (s.change() == change && s.map() / 1000 == c.getMapId() / 1000 && npc(c, s) != null) {
                return s;
            }
        }
        return null;
    }

    private static NPC npc(Character c, Stop s) {
        MapleMap m = c.getClient().getChannelServer().getMapFactory().getMap(s.map());
        return m == null ? null : m.getNPCById(s.npc());
    }

    private static boolean change(Character c, BotStyle.Theme theme, Stop s) {
        if (c.getItemQuantity(s.coupon(), false) == 0 && !buy(c, s.coupon())) {
            return false;
        }
        int[] offered = talk(c, s);
        int id = choose(s.change(), theme, offered, c.getHair(), c.getFace(), c.getId());
        if (id < 0) {
            NPCScriptManager.getInstance().dispose(c.getClient());
            return false;
        }
        return apply(c, s, id);
    }

    private static boolean buy(Character c, int coupon) {
        int sn = BotLook.snFor(coupon, c.getCashShop().getCash(CashShop.NX_CREDIT));
        return sn >= 0 && BotLook.buy(c, sn) != null;
    }

    /** Clicks the NPC and picks the menu line; what the script then offers. The conversation stays open. */
    private static int[] talk(Character c, Stop s) {
        Client cl = c.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        NPC n = npc(c, s);
        if (!nsm.start(cl, n.getId(), n.getObjectId(), null, c)) {
            return new int[0];
        }
        nsm.action(cl, (byte) 1, (byte) 0, s.menu());
        NPCConversationManager cm = cl.getCM();
        return cm == null ? new int[0] : cm.getLastStyles();
    }

    /** Answers the list with the wanted entry, ends the conversation, and reports whether the look changed. */
    private static boolean apply(Character c, Stop s, int id) {
        Client cl = c.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        int[] offered = cl.getCM().getLastStyles();
        for (int i = 0; i < offered.length; i++) {
            if (offered[i] == id) {
                nsm.action(cl, (byte) 1, (byte) 0, i);
                break;
            }
        }
        nsm.dispose(cl);
        c.setMapTransitionComplete();
        int now = switch (s.change()) {
            case DYE, CUT -> c.getHair();
            case LENS, FACE -> c.getFace();
            case SKIN -> c.getSkinColor().getId();
        };
        if (now != id) {
            return false;
        }
        if (s.change() == Change.CUT) {
            CUT_DONE.add(c.getId());
        } else if (s.change() == Change.FACE) {
            FACE_DONE.add(c.getId());
        }
        BotEvents.emit(c, BotEvents.Kind.ERRAND, 3, s.coupon(), id, s.npc());
        return true;
    }
}
