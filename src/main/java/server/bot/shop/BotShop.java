package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.Server;
import net.server.channel.handlers.InventoryMergeHandler;
import net.server.channel.handlers.ItemMoveHandler;
import net.server.channel.handlers.NPCShopHandler;
import net.server.channel.handlers.ScrollHandler;
import net.server.channel.handlers.SkillBookHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotTalk;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.fight.BotAmmo;
import server.bot.fight.BotAttack;
import server.bot.fight.BotRanged;
import server.bot.life.BotCashUse;
import server.bot.life.BotLife;
import server.bot.life.BotTravel;
import server.bot.move.BotNav;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.StatEffect;
import server.life.Monster;
import server.life.NPC;

import static server.bot.shop.BotShopData.*;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Potion run: when HP or MP potions run low, walk to a monster-free platform, stand there a few seconds, then do the shop visit through the real handlers: sell junk, buy potions / ammo / gear, wear upgrades, scroll. A shop outside his own town is a real trip: travel there, walk to the NPC, shop, go back. */
public final class BotShop {
    static final int LOW = 20; // 5 minutes at the 4 HP potions a minute a trainer of these levels drinks
    private static final int BURN_WINDOW_MS = 120_000;
    private static final int RESERVE_MIN = 5; // minutes of his own burn he keeps in the bag: the way to the shop, the buying, the way back
    private static final int FAIL_HOLD = 5; // failed starts after which a low bag no longer keeps him from training
    private static final int COOLDOWN_MS = 300_000;
    private static final int WEAPON_CHECK_MS = 60_000;
    private static final int RETRY_MS = 60_000;
    private static final int WALK_MS = 60_000;
    private static final int TRIP_MS = 600_000;
    private static final int SHOP_MIN_MS = 3000;
    private static final int SHOP_MAX_MS = 5000;
    private static final int ACT_MS = 400; // ItemMoveHandler drops moves closer than 300 ms
    private static final int[] SCROLL_SHOPS = {1052104, 9000069}; // Tulcus, Inkwell
    private static final NPCShopHandler SHOP_PACKETS = new NPCShopHandler();
    private static final ItemMoveHandler MOVE = new ItemMoveHandler();
    private static final ScrollHandler SCROLL = new ScrollHandler();
    private static final SkillBookHandler BOOK = new SkillBookHandler();
    private static final int SUMMONING_ROCK = 4006001; // Silver Hawk, Golden Eagle, Summon Dragon and Shadow Partner use one per cast (Skill.wz itemCon)
    private static final int BOOK_SHOP = 2080001; // Sly, the mastery book shop (@masteryshop)
    private static final InventoryMergeHandler MERGE = new InventoryMergeHandler();


    private final Bot b;
    private Character runner;
    private int phase; // 0 idle, 1 walking to the spot, 2 standing there, 3 doing the visit one step at a time, 4 travelling to the shop's town
    private final Deque<Runnable> acts = new ArrayDeque<>();
    private long nextAt;
    private int[] fought = {};
    private long cooldownUntil;
    private long brokeUntil;
    private long weaponCheckAt;
    private Point spot;
    private volatile boolean asked; // the owner asked: the next tick starts a run, cooldown or not
    private volatile boolean visit; // chill time in town: the next tick starts a gear visit (trade, wear, scroll), potions or not
    private boolean scrolls; // this run is a gear visit: only then does he scroll, never between kills
    private static final long PRIZE_HOLD_MS = 2000;
    private boolean sale; // this run only sells: a prize in reach comes first
    private long prizeUntil; // he walks to the prize for a moment past the last look, so a hop or fall does not turn him back
    private Shop shop;
    private int tripMap; // the shop's map while on a trip
    private int home; // the map he left for the trip, 0 when not on one
    private Shop errand; // a scroll shop the visit still has to go to
    private boolean errandDone;
    private final Map<Integer, Long> visited = new HashMap<>(); // shop map -> no trip there again until
    private int hpDrunk;
    private int mpDrunk;
    private final Deque<Long> hpDrinks = new ArrayDeque<>();
    private final Deque<Long> mpDrinks = new ArrayDeque<>();
    private int startFails;

    public BotShop(Bot b) {
        this.b = b;
    }

    static boolean needed(List<Use> uses) {
        return needed(uses, LOW);
    }

    static boolean needed(List<Use> uses, int hpReserve) {
        return count(uses, Kind.HP) < hpReserve || count(uses, Kind.MP) < LOW;
    }

    /** A run is worth it: a kind he is low on, and his mesos pay for at least one of the shop's best potion of it. */
    public static boolean affordable(int heldHp, int heldMp, long mesos, Option hp, Option mp) {
        return affordable(heldHp, LOW, heldMp, mesos, hp, mp);
    }

    static boolean affordable(int heldHp, int hpReserve, int heldMp, long mesos, Option hp, Option mp) {
        return heldHp < hpReserve && hp != null && mesos >= hp.price() || heldMp < LOW && mp != null && mesos * BUDGET >= mp.price(); // the visit spends BUDGET of the mesos on MP, HP alone may take all
    }

    public static boolean affordable(Character bot) {
        return affordable(bot, LOW);
    }

    static boolean affordable(Character bot, int hpReserve) {
        Shop s = townShop(bot);
        List<Use> uses = uses(bot);
        return s != null && affordable(count(uses, Kind.HP), hpReserve, count(uses, Kind.MP), bot.getMeso(), BotShopData.best(bot, s, Kind.HP), BotShopData.best(bot, s, Kind.MP));
    }

    /** A shop run he needs: low on a potion kind he can pay for, or on ammo with a meso to spend. */
    public static boolean lowOnSupplies(Character bot) {
        return affordable(bot) || lowAmmo(bot) && bot.getMeso() > 0;
    }

    /** As the static one, with the HP potions his own burn needs for the trip, not a flat count. */
    public boolean lowOnSupplies() {
        return affordable(b.bot, reserve()) || lowAmmo(b.bot) && b.bot.getMeso() > 0;
    }

    /** Potions per minute he drank over the last two minutes. */
    private static double burn(Deque<Long> drinks) {
        long now = BotClock.now();
        while (!drinks.isEmpty() && now - drinks.peekFirst() > BURN_WINDOW_MS) {
            drinks.pollFirst();
        }
        return drinks.size() * 60_000.0 / BURN_WINDOW_MS;
    }

    private double burn() {
        return burn(hpDrinks);
    }

    /** The HP potions he must hold to train: the flat low mark, or RESERVE_MIN minutes of what he drinks when that is more, never over half of what he carries (a run refills to the carry, so more would send him back a minute later). */
    int reserve() {
        return Math.max(LOW, Math.min((int) Math.ceil(burn() * RESERVE_MIN), BotShopData.carry(b.bot) / 2));
    }

    /** The MP potions he must hold, as reserve() for HP. */
    int mpReserve() {
        return Math.max(LOW, (int) Math.ceil(burn(mpDrinks) * RESERVE_MIN));
    }

    /** Out of HP potions (or a minute from it at his burn) with mesos to buy: he leaves the fight for the shop at once. */
    public boolean dire() {
        int held = count(uses(b.bot), Kind.HP);
        return held <= Math.ceil(burn()) && affordable(b.bot, held + 1);
    }

    /** A low bag keeps him from heading out to train, unless the shop keeps failing him. */
    public boolean holdsTraining() {
        try {
            return startFails < FAIL_HOLD && BotClock.now() >= cooldownUntil && lowOnSupplies(); // a run he cannot start yet holds nothing: he trains till then
        } catch (RuntimeException e) {
            return false; // no channel or inventory (headless sim): no shop data
        }
    }

    /** Slots to sell for room, in order: other use items, then scrolls. Anything that restores HP or MP is never sold. */
    static List<Short> sellOrder(List<Use> uses) {
        List<Short> out = new ArrayList<>();
        for (Kind k : new Kind[]{Kind.OTHER, Kind.SCROLL}) {
            uses.stream().filter(u -> u.kind() == k).forEach(u -> out.add(u.slot()));
        }
        return out;
    }

    static final int POTION_SHOP = 9000070; // the @potionshop command's shop (PotionShopCommand)
    private boolean inPlace; // this run buys from the potion shop command where he stands

    /** The spot the bot should be at while on a run, or null when not on one. */
    public Point tick(Character bot, Character leader, long now) {
        if (runner != bot) {
            runner = bot;
            phase = 0;
            home = 0;
            errand = null;
            acts.clear();
        }
        int at = bot.getMapId();
        boolean lobbyParty = leader != null && !(leader.getClient() instanceof server.bot.BotClient)
                && (at == server.bot.party.BotKpq.kerning() || at == server.bot.party.BotHpq.LOBBY.town() || at == server.bot.party.BotLpq.LOBBY.town() || at == server.bot.party.BotOpq.LOBBY.town());
        boolean fallen = leader != null && !(leader.getClient() instanceof server.bot.BotClient) && leader.getEventInstance() != null; // died out of the player's run: he waits at the exit for the party
        if (bot.getEventInstance() != null || lobbyParty || fallen) { // owner: in a party quest, or in its lobby in a player's party, he never leaves for a shop; out of potions he buys from the potion shop command where he stands
            asked = false;
            visit = false;
            if (phase != 0 && !inPlace) {
                finish();
            }
            if (phase == 0) {
                inPlace = false;
                Shop potions = now < cooldownUntil || bot.getMeso() <= 0 ? null : ShopFactory.getInstance().getShop(POTION_SHOP);
                List<Use> held = potions == null ? null : uses(bot);
                if (potions == null || !affordable(hpHeld(bot), reserve(), count(held, Kind.MP), bot.getMeso(), BotShopData.best(bot, potions, Kind.HP), BotShopData.best(bot, potions, Kind.MP))) {
                    return null;
                }
                cooldownUntil = now + COOLDOWN_MS;
                inPlace = true;
                if (!start(bot, leader, now, potions, new Point(bot.getPosition()), false)) {
                    inPlace = false;
                    return null;
                }
            }
        } else {
            inPlace = false;
        }
        if (phase == 0 && visit && bot.getMap().isTown()) {
            visit = false;
            scrolls = start(bot, leader, now, visitShop(bot), safeSpot(bot), false);
            if (!scrolls) {
                return null;
            }
        } else if (phase == 0) {
            scrolls = false;
            boolean ask = asked;
            asked = false;
            Shop gear = null;
            boolean sellTrip = false;
            if (!ask && now >= weaponCheckAt) {
                weaponCheckAt = now + WEAPON_CHECK_MS;
                boolean jam = bot.getInventory(InventoryType.EQUIP).isFull() && !BotSupply.sellList(bot).isEmpty(); // the piece a swap takes off needs a free slot: sell first
                if (!jam && !BotGear.best(bot, mobs(bot), Map.of()).isEmpty()) { // an upgrade already in his bag: put it on where he stands
                    acts.clear();
                    acts.add(() -> wear(bot, -1));
                    spot = null;
                    phase = 3;
                    nextAt = now;
                    return null;
                }
                BotGear.Shed shed = jam || !bot.getMap().isTown() || bot.getInventory(InventoryType.EQUIP).isFull() ? null : BotGear.shed(bot, mobs(bot));
                if (shed != null) { // worth far more than it does for him: off, for his stall
                    acts.clear();
                    acts.add(() -> takeOff(bot, shed));
                    spot = null;
                    phase = 3;
                    nextAt = now;
                    return null;
                }
                if ((now >= cooldownUntil || jam) && (weaponId(bot) == 0 || !affordable(bot))) { // potions come before gear, a weapon before potions
                    gear = gearShop(bot);
                    sellTrip = gear == null && BotSupply.sellDue(bot);
                    gear = sellTrip ? townShop(bot) : gear;
                }
            }
            if (ask && gear == null && !lowOnSupplies(bot) && BotSupply.sellDue(bot)) { // asked to sell with potions in order
                sellTrip = true;
                gear = townShop(bot);
            }
            if (sellTrip && prizeNear(bot)) {
                gear = null;
                sellTrip = false;
            }
            List<Use> held = uses(bot);
            if (gear == null) {
                if (!ask && (now < cooldownUntil && !outOfMp(bot, held) && !outOfHp(held, now) || now < brokeUntil || !needed(held, reserve()) && !lowAmmo(bot))) {
                    return null;
                }
                if (!lowOnSupplies()) { // nothing to buy yet: keep farming for mesos, look again in a second
                    brokeUntil = now + 1000;
                    return null;
                }
            }
            sale = sellTrip;
            cooldownUntil = gear != null && !sellTrip ? now : now + COOLDOWN_MS; // a new bow still wants its arrows
            if (!start(bot, leader, now, gear != null ? gear : lowAmmo(bot) ? ammoShop(bot) : townShop(bot), safeSpot(bot), !ask && gear == null, held)) {
                brokeUntil = now + 1000;
                startFails++;
                return null;
            }
            startFails = 0;
        } else if (phase == 1 && now >= nextAt) {
            finish();
            return null;
        } else if (phase == 1 && sale && holdForPrize(bot, now)) {
            return null;
        } else if (phase == 4) {
            if (b.travel.active() && b.travel.dest() != tripMap) { // another controller took b.travel: the trip is no longer his to end or send home
                phase = 0;
                home = 0;
                return null;
            }
            if (bot.getMapId() == tripMap) {
                NPC npc = BotTravel.npc(bot, shop.getNpcId());
                spot = npc == null ? bot.getPosition() : floorAt(bot, npc.getPosition());
                phase = 1;
                nextAt = now + WALK_MS;
            } else if (!b.travel.active() || now >= nextAt) {
                visited.put(tripMap, BotClock.now() + COOLDOWN_MS);
                finish();
                return null;
            }
        } else if (phase == 2 && now >= nextAt) {
            acts.clear();
            for (Step st : steps(scrolls)) {
                acts.add(st == Step.TRADE ? () -> trade(bot) : st == Step.WEAR ? () -> wear(bot, -1) : () -> scroll(bot, -1));
            }
            acts.add(() -> starsFirst(bot));
            if (scrolls) {
                acts.add(() -> karma(bot));
                acts.add(() -> book(bot));
                acts.add(() -> rocks(bot));
            }
            if (scrolls) {
                acts.add(() -> craft(bot));
            }
            phase = 3;
            nextAt = now;
        } else if (phase == 3 && now >= nextAt) {
            Runnable act = acts.poll();
            if (act == null) {
                if (!scrolls && spot != null) {
                    say(bot, leader, "Back with potions.");
                }
                Shop far = errand;
                errand = null;
                errandDone |= far != null;
                if (far == null || !start(bot, leader, now, far, safeSpot(bot), false)) {
                    finish();
                }
                return null;
            }
            act.run();
            nextAt = now + ACT_MS;
        }
        return spot;
    }

    private boolean prizeNear(Character bot) {
        return b.loot.prizeNear(bot.getMap(), bot.getPosition());
    }

    private boolean holdForPrize(Character bot, long now) {
        if (prizeNear(bot)) {
            prizeUntil = now + PRIZE_HOLD_MS;
        }
        return now < prizeUntil;
    }

    /** HP potions under his reserve: the cooldown ends a minute after the last run, so a bot that burns through them does not wait out all of it. */
    private boolean outOfHp(List<Use> held, long now) {
        return count(held, Kind.HP) < reserve() && now >= cooldownUntil - COOLDOWN_MS + RETRY_MS;
    }

    /** Owner rule "out means go refill": no MP potion left and MP under the cheapest attack skill he knows, so the run cooldown does not hold him. */
    static boolean outOfMp(Character bot, List<Use> held) {
        if (count(held, Kind.MP) > 0) {
            return false;
        }
        int cheapest = Integer.MAX_VALUE;
        for (client.Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
            int lv = bot.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            if (e != null && e.getDamage() > 0 && e.getAttackCount() > 0 && e.getMpCon() > 0) {
                cheapest = Math.min(cheapest, e.getMpCon());
            }
        }
        return bot.getMp() < cheapest && cheapest != Integer.MAX_VALUE;
    }

    /** Begins a run to the spot; false when there is no shop or no safe spot. The owner's own question is answered in chat, so no announcement then. */
    boolean start(Character bot, Character leader, long now, Shop town, Point at, boolean announce) {
        return start(bot, leader, now, town, at, announce, null);
    }

    private boolean start(Character bot, Character leader, long now, Shop town, Point at, boolean announce, List<Use> held) {
        shop = town;
        spot = at;
        if (shop == null) {
            return false;
        }
        int to = tripTo(bot);
        if (to < 0 || to == 0 && spot == null) {
            return false;
        }
        runner = bot;
        mobs(bot);
        if (to > 0) {
            tripMap = to;
            home = home == 0 ? bot.getMapId() : home;
            spot = null;
            if (!needed(held != null ? held : uses(bot), reserve())) { // potions have their own cooldown; a gear trip must not repeat when it bought nothing
                visited.put(to, BotClock.now() + COOLDOWN_MS);
            }
            if (b.solo.off) {
                b.travel.to(to);
            } else {
                b.solo.toTown(to);
            }
            phase = 4;
            nextAt = now + TRIP_MS; // gives up the trip after this
            return true;
        }
        if (announce) {
            say(bot, leader, "Low on potions, going to buy some.");
        }
        phase = 1;
        nextAt = now + WALK_MS; // gives up walking after this
        return true;
    }

    /** A bot on his own walks to the shop NPC; one with a leader or on stay keeps to the quiet spot. */
    private boolean walksToNpc() {
        return b != null && b.leader() == null && !b.stay;
    }

    /** The map to travel to for the shop: 0 when he shops where he is (the NPC on his map, he walks to it; a leader's company; an unlocated shop), -1 when he was there lately. */
    private int tripTo(Character bot) {
        if (inPlace || !walksToNpc()) {
            return 0;
        }
        NPC npc = BotTravel.npc(bot, shop.getNpcId());
        if (npc != null) {
            spot = floorAt(bot, npc.getPosition());
            return 0;
        }
        int to = BotShopData.shopMap(shop);
        return to <= 0 ? 0 : visited.getOrDefault(to, 0L) > BotClock.now() && !dire() ? -1 : to;
    }

    /** Where the NPC can be reached on foot: its own floor may be an island. */
    private static Point floorAt(Character bot, Point npc) {
        BotNav nav = BotNav.of(bot.getMap());
        return nav == null ? npc : nav.reachable(nav.platformAt(bot.getPosition()), npc);
    }

    /** The visit is over: a bot that travelled goes back (a training bot walks to his map by himself). */
    private void finish() {
        phase = 0;
        errandDone = false;
        if (home != 0 && b.solo.off) {
            b.travel.to(home);
        }
        home = 0;
    }

    public boolean running() {
        return phase != 0;
    }

    /** The leader asked about restocking: the normal run starts on the next tick when he holds less than a full stack of a potion kind. True when he is on it (or already was). */
    public boolean restock(Character bot) {
        asked = phase == 0 && (worth(bot) || lowAmmo(bot) || BotSupply.sellDue(bot));
        return asked || phase != 0;
    }

    /** A run was asked for and the next tick has not looked at it yet. */
    public boolean pending() {
        return asked;
    }

    /** Chill time in town: a gear visit once he stands in a town; off when the activity ends. */
    public void gearVisit(boolean on) {
        visit = on;
    }

    enum Step {TRADE, WEAR, SCROLL}

    static List<Step> steps(boolean gearVisit) {
        return gearVisit ? List.of(Step.TRADE, Step.WEAR, Step.SCROLL) : List.of(Step.TRADE, Step.WEAR);
    }

    /** Holding less than one full stack of either potion kind (a stack of 0: he does not use that kind). */
    public static boolean worth(int heldHp, int hpStack, int heldMp, int mpStack) {
        return heldHp < hpStack || heldMp < mpStack;
    }

    /** True when he holds less than a full stack of his best shop HP potion, or of his best shop MP potion. */
    public static boolean worth(Character bot) {
        Shop s = townShop(bot);
        if (s == null) {
            return false;
        }
        Option hp = BotShopData.best(bot, s, Kind.HP);
        Option mp = BotShopData.best(bot, s, Kind.MP);
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Use> uses = uses(bot);
        return worth(hpHeld(bot), hp == null ? 0 : ii.getSlotMax(bot.getClient(), hp.itemId()),
                count(uses, Kind.MP), mp == null ? 0 : ii.getSlotMax(bot.getClient(), mp.itemId()));
    }

    /** The bot reached the spot: stand there a few seconds as if shopping. */
    public void arrived(long now) {
        if (phase == 1) {
            phase = 2;
            nextAt = now + SHOP_MIN_MS + (long) (Bot.rng().nextDouble() * (SHOP_MAX_MS - SHOP_MIN_MS));
        }
    }

    /** Centre of the nearest reachable platform with no monsters on it (the bot's own first), or null. */
    private static Point safeSpot(Character bot) {
        BotNav nav = BotNav.of(bot.getMap());
        int here = nav == null ? -1 : nav.platformAt(bot.getPosition());
        if (here < 0) {
            return null;
        }
        Set<Integer> busy = new HashSet<>();
        for (Monster m : bot.getMap().getAllMonsters()) {
            busy.add(nav.platformAt(m.getPosition()));
        }
        for (BotNav.Plat p : nav.near(here, bot.getPosition(), Integer.MAX_VALUE)) {
            if (!busy.contains(p.id())) {
                return p.centre();
            }
        }
        return null;
    }

    private static void say(Character bot, Character leader, String text) {
        if (bot.getParty() != null) {
            bot.getWorldServer().partyChat(bot.getParty(), text, bot.getName());
            BotTalk.emit(bot, leader, BotTalk.Kind.SAY, BotTalk.Chan.PARTY, 0, 0, 0, text, "template");
        } else if (leader != null) {
            leader.dropMessage(5, text);
        }
    }


    /** The equips a shop sells that his spendable mesos pay (all of them for a bare-handed bot): item id -> price. */
    private static Map<Integer, Long> equips(Character bot, Shop shop) {
        Map<Integer, Long> out = new HashMap<>();
        long budget = weaponId(bot) == 0 ? bot.getMeso() : BotPlan.of(bot).spendable();
        shop.getItems().stream().filter(i -> i.getPrice() > 1 && i.getPrice() <= budget && ItemConstants.getInventoryType(i.getItemId()) == InventoryType.EQUIP)
                .forEach(i -> out.put(i.getItemId(), (long) i.getPrice()));
        return out;
    }

    /** The shop (his town's first, then the other towns') where BotGear buys him the most gear, a weapon after a class change included. */
    private Shop gearShop(Character bot) {
        List<Shop> shops;
        try {
            shops = BotShopData.equipShops(bot);
        } catch (RuntimeException e) {
            return null; // no channel (headless sim): no shop data
        }
        List<BotGear.Mob> mobs = mobs(bot);
        Shop pick = null;
        long spend = 0;
        for (Shop s : shops) {
            Map<Integer, Long> equips = equips(bot, s);
            long cost = equips.isEmpty() ? 0 : BotGear.best(bot, mobs, equips).values().stream().mapToLong(BotGear.Piece::price).sum();
            if (cost > spend && !visitedLately(bot, s)) { // the next best one then
                pick = s;
                spend = cost;
            }
        }
        return pick;
    }

    private boolean visitedLately(Character bot, Shop s) {
        return BotTravel.npc(bot, s.getNpcId()) == null && visited.getOrDefault(BotShopData.shopMap(s), 0L) > BotClock.now();
    }

    /** A gear visit goes where the ammo he lacks is sold, else where his gear is, else to the potion shop. */
    private Shop visitShop(Character bot) {
        Shop s = lowAmmo(bot) ? ammoShop(bot) : null;
        s = s != null ? s : gearShop(bot);
        return s != null ? s : townShop(bot);
    }




    /** Counts a potion he drank, to split the next purchase by what he really uses. */
    public void drank(int hp, int mp) {
        hpDrunk += hp > 0 ? 1 : 0;
        if (hp > 0) {
            hpDrinks.addLast(BotClock.now());
        }
        mpDrunk += mp > 0 ? 1 : 0;
        if (mp > 0) {
            mpDrinks.addLast(BotClock.now());
        }
    }




    private Option best(Character bot, Kind kind) {
        return BotShopData.best(bot, shop, kind);
    }


    /** The index of the equip on sale (a stall's items and prices) that is a real upgrade within his spendable mesos, else -1. */
    public int upgrade(Character bot, List<Item> items, List<Long> prices) {
        return BotGear.upgrade(bot, mobs(bot), items, prices, BotPlan.of(bot).spendable());
    }

    /** Gear is scored against the mobs he trains on: the ones of the last map that had any (towns have none). */
    List<BotGear.Mob> mobs(Character bot) {
        int[] here = bot.getMap() == null ? new int[0] : bot.getMap().getAllMonsters().stream().mapToInt(Monster::getId).distinct().toArray();
        if (here.length > 0 && home == 0) { // a shop town's field is not where he trains
            fought = here;
        }
        return BotGear.mobs(fought);
    }

    private static int tick() {
        return Server.getInstance().getCurrentTimestamp();
    }

    private static int indexOf(Shop s, int itemId) {
        for (int i = 0; i < s.getItems().size(); i++) {
            if (s.getItems().get(i).getItemId() == itemId) {
                return i;
            }
        }
        return -1;
    }


    public static boolean lowAmmo(Character bot) {
        int wid = weaponId(bot);
        if (BotAttack.family(bot.getJob().getId(), wid) != BotRanged.INSTANCE) {
            return false;
        }
        int restockAt = BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo();
        return BotAmmo.low(BotShopData.ammoCount(bot, wid, bot.getLevel()), restockAt) || underBand(bot, wid);
    }

    static boolean lowAmmoUncached(Character bot) {
        int wid = BotShopData.weaponIdUncached(bot);
        return BotAttack.family(bot.getJob().getId(), wid) == BotRanged.INSTANCE
                && (BotAmmo.low(BotAmmo.count(wid, bot.getLevel(), BotAmmo.bag(bot)), BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo()) || underBand(bot, wid));
    }

    private record Aimed(long at, int level, int wid, BotAmmo.Aim aim) {
    }

    private static final Map<Integer, Aimed> AIMS = new java.util.concurrent.ConcurrentHashMap<>();

    /** A claw user holds fewer stacks of stars than his money makes his floor (BotAmmo.aim) and has a slot for one more. */
    private static boolean underBand(Character bot, int wid) {
        if (wid / 10000 != 147) {
            return false;
        }
        BotAmmo.Aim a = aim(bot, wid);
        return a != null && bot.getInventory(InventoryType.USE).getNumFreeSlot() > 0 && BotShopData.ammoSets(bot, wid, bot.getLevel()) < a.low();
    }

    /** His star target, decided from his money at most once per plan rebuild (a new level or weapon decides again). Null: nothing he can pay. */
    static BotAmmo.Aim aim(Character bot, int wid) {
        long now = BotClock.now();
        Aimed a = AIMS.get(bot.getId());
        if (a == null || now - a.at() > BotPlan.REBUILD_MS || a.level() != bot.getLevel() || a.wid() != wid) {
            a = new Aimed(now, bot.getLevel(), wid, BotAmmo.aim(BotPlan.allowanceNow(bot), BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo(), starCands(bot, wid), BotAmmo.info(bot.getClient()), BotAmmo.sets(bot.getId())));
            AIMS.put(bot.getId(), a);
        }
        return a.aim();
    }

    /** Every star his claw and level take, at the shop's price per stack, else the market's. */
    static List<BotAmmo.Cand> starCands(Character bot, int wid) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<BotAmmo.Cand> out = new ArrayList<>();
        for (int id = 2070000; id < 2070100; id++) { // Item.wz throwing stars
            if (BotAmmo.fits(wid, id, bot.getLevel()) && ii.getEquipStats(id) != null && ii.getWatkForProjectile(id) > 0 && ii.getEquipLevelReq(id) <= bot.getLevel()) {
                long shop = BotValue.shopPrice(id);
                out.add(new BotAmmo.Cand(id, ii.getWatkForProjectile(id), shop > 0 ? shop : BotPrices.fair(new Item(id, (short) 0, (short) 1))));
            }
        }
        return out;
    }

    /** Sells the junk (never an upgrade he is about to wear), then buys what BotSupply.plan says for this shop (potions, ammo, shop gear). */
    private void trade(Character bot) {
        List<BotGear.Mob> mobs = mobs(bot);
        Set<Short> upgrades = new HashSet<>();
        BotGear.best(bot, mobs, Map.of()).values().forEach(p -> upgrades.add(p.ref().getPosition()));
        bot.setShop(shop);
        for (InventoryType t : new InventoryType[]{InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            MERGE.handlePacket(BotPackets.in(BotActs.merge(tick(), t.getType())), bot.getClient());
        }
        for (BotSupply.Sale s : inPlace ? List.<BotSupply.Sale>of() : BotSupply.sellList(bot)) { // a potion buy inside a run sells nothing: the run's own items stay
            Item it = bot.getInventory(s.type()).getItem(s.slot());
            if (it != null && !(s.type() == InventoryType.EQUIP && upgrades.contains(s.slot()))) {
                long before = bot.getMeso();
                SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopSell(s.slot(), it.getItemId(), s.qty())), bot.getClient());
                BotEvents.emit(bot, BotEvents.Kind.SELL, it.getItemId(), s.qty(), (int) (bot.getMeso() - before), 0);
            }
        }
        Option hp = best(bot, Kind.HP);
        Option mp = best(bot, Kind.MP);
        long mesos = (long) (bot.getMeso() * BUDGET); // a player keeps most of his meso for gear and scrolls
        long hpMesos = hp == null || hpHeld(bot) >= 2 * reserve() ? 0 : Math.max((long) (mesos * hpShare(hpDrunk, mpDrunk, true, mp != null, hpShare(bot.getJob().getId()))), // potions come before the rest of the meso: up to twice his reserve (ten minutes of his burn), all the meso if need be
                Math.min(bot.getMeso(), (long) Math.max(0, 2 * reserve() - hpHeld(bot)) * hp.price()));
        int hpQty = hp == null ? 0 : Math.min(room(bot, hp.itemId()), quantity(hp, hpMesos, capacity(bot, hp.itemId())));
        long left = bot.getMeso() - (hp == null ? 0 : (long) hpQty * hp.price());
        long mpMesos = mp == null ? 0 : Math.max(mesos - (hp == null ? 0 : (long) hpQty * hp.price()), // HP stocked, the budget is the MP's; as for HP, all the meso if his MP reserve needs it
                Math.min(left, (long) Math.max(0, 2 * mpReserve() - count(uses(bot), Kind.MP)) * mp.price()));
        int mpQty = mp == null ? 0 : Math.min(room(bot, mp.itemId()), quantity(mp, mpMesos, capacity(bot, mp.itemId())));
        List<BotSupply.Want> potions = new ArrayList<>();
        if (hp != null) {
            potions.add(new BotSupply.Want(shop.getId(), hp.index(), hp.itemId(), hp.price(), hpQty));
        }
        if (mp != null) {
            potions.add(new BotSupply.Want(shop.getId(), mp.index(), mp.itemId(), mp.price(), mpQty));
        }
        hpDrunk = 0;
        mpDrunk = 0;
        List<BotSupply.Want> gear = new ArrayList<>();
        Map<Integer, Long> equips = equips(bot, shop);
        List<Use> held = uses(bot);
        boolean bare = weaponId(bot) == 0;
        boolean stocked = bare || (hp == null || hpHeld(bot) + hpQty >= LOW) && (mp == null || count(held, Kind.MP) + mpQty >= LOW); // potions before gear, a weapon before potions
        if (!equips.isEmpty() && stocked) {
            BotGear.best(bot, mobs, equips).values().stream().filter(p -> p.price() > 0)
                    .forEach(p -> gear.add(new BotSupply.Want(shop.getId(), indexOf(shop, p.id()), p.id(), (int) p.price(), 1)));
        }
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            int want = Math.max(BotSupply.ROOM, t == InventoryType.EQUIP ? gear.size() : 0); // a full bag takes no loot and no purchase
            while (bot.getInventory(t).getNumFreeSlot() < want && sellLeast(bot, t, t == InventoryType.EQUIP ? upgrades : Set.of())) {
            }
        }
        BotStorage.withdraw(bot);
        if (BotAttack.family(bot.getJob().getId(), weaponId(bot)) == BotRanged.INSTANCE) {
            BotAmmo.run(bot, shop, BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo(), (long) (bot.getMeso() * (1 - BUDGET)), aim(bot, weaponId(bot)));
            AIMS.remove(bot.getId());
        }
        BotSupply.Needs needs = new BotSupply.Needs(bare ? List.of() : potions, ammo(bot, shop), gear, List.of(), List.of());
        for (BotSupply.Want w : BotSupply.plan(bot.getMeso(), needs).values().stream().flatMap(List::stream).toList()) {
            purchase(bot, w);
        }
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
    }

    /** Sells the item of the tab that is worth least and not an upgrade he is about to wear; false when there is none. */
    private boolean sellLeast(Character bot, InventoryType t, Set<Short> keep) {
        Item least = BotSupply.least(bot, t, keep);
        if ((least == null || BotValue.fate(bot, least) == BotValue.Fate.KEEP) && BotStorage.stash(bot, t, keep)) {
            return true; // a valuable waits in storage; only junk goes to the NPC
        }
        if (least != null && bot.getInventory(t).getNumFreeSlot() > 0 && BotAsk.prized(BotPlan.resale(bot, least), ItemInformationProvider.getInstance().getPrice(least.getItemId(), least.getQuantity()))) {
            return false; // no storage: even the cheapest left is worth a stall, so it waits for one; only a bag with no slot at all gives one up
        }
        if (least != null) {
            long before = bot.getMeso();
            short qty = least.getQuantity(); // the sale empties the item
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopSell(least.getPosition(), least.getItemId(), qty)), bot.getClient());
            BotEvents.emit(bot, BotEvents.Kind.SELL, least.getItemId(), qty, (int) (bot.getMeso() - before), 0);
        }
        return least != null && bot.getInventory(t).getItem(least.getPosition()) != least; // a refused sale ends the loop
    }

    /** Restock of the ammo he holds that this shop sells. */
    static List<BotSupply.Want> ammo(Character bot, Shop shop) {
        List<BotSupply.Want> out = new ArrayList<>();
        int group = BotSupply.ammoGroup(bot);
        Set<Integer> ids = new LinkedHashSet<>();
        for (Item it : bot.getInventory(InventoryType.USE)) {
            if (group > 0 && it.getItemId() / 1000 == group) {
                ids.add(it.getItemId());
            }
        }
        if (ids.isEmpty()) { // none left (a new gun, the last bullet shot): the cheapest kind this shop sells that his weapon takes
            int wid = weaponId(bot);
            shop.getItems().stream().filter(i -> i.getPrice() > 0 && i.getItemId() / 1000 == group && BotAmmo.fits(wid, i.getItemId(), bot.getLevel()))
                    .min(java.util.Comparator.comparingInt(ShopItem::getPrice)).ifPresent(i -> ids.add(i.getItemId()));
        }
        for (int id : ids) {
            int index = indexOf(shop, id);
            if (index >= 0 && shop.getItems().get(index).getPrice() > 0) {
                out.add(BotSupply.ammo(shop.getId(), index, id, shop.getItems().get(index).getPrice(),
                        bot.getInventory(InventoryType.USE).countById(id), ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), id)));
            }
        }
        return out;
    }

    private void purchase(Character bot, BotSupply.Want w) {
        if (ItemConstants.isRechargeable(w.itemId())) { // stars and bullets: the client's recharge button
            Item held = bot.getInventory(InventoryType.USE).findById(w.itemId());
            if (held != null) {
                SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopRecharge(held.getPosition())), bot.getClient());
                return;
            }
        }
        List<Short> sell = sellOrder(uses(bot));
        while (ItemConstants.getInventoryType(w.itemId()) == InventoryType.USE && !InventoryManipulator.checkSpace(bot.getClient(), w.itemId(), w.qty(), "") && !sell.isEmpty()) {
            short slot = sell.remove(0);
            Item it = bot.getInventory(InventoryType.USE).getItem(slot);
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopSell(slot, it.getItemId(), it.getQuantity())), bot.getClient());
        }
        long before = bot.getMeso();
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) w.index(), w.itemId(), (short) w.qty())), bot.getClient());
        BotEvents.emit(bot, BotEvents.Kind.BUY, w.itemId(), w.qty(), (int) (before - bot.getMeso()), 0);
        if (before == bot.getMeso()) {
            BotEvents.emit(bot, BotEvents.Kind.REJECT, 2, 1, 0, 0);
            BotEvents.emit(bot, BotEvents.Kind.WANT, w.itemId(), w.price(), (int) bot.getMeso(), 0);
        }
    }

    /** His best stars to the front of the bag, one move per step. */
    private void starsFirst(Character bot) {
        short[] m = BotAmmo.bestFirst(weaponId(bot), bot.getLevel(), BotAmmo.bag(bot), BotAmmo.info(bot.getClient()));
        if (m == null) {
            return;
        }
        int id = bot.getInventory(InventoryType.USE).getItem(m[0]).getItemId();
        MOVE.handlePacket(BotPackets.in(BotActs.move(tick(), InventoryType.USE, m[0], m[1])), bot.getClient());
        if (bot.getInventory(InventoryType.USE).getItem(m[1]).getItemId() == id) { // refused: at the next visit
            acts.addFirst(() -> starsFirst(bot));
        }
    }

    /** Wears the best of his EQUIP tab per slot, one move per step (left = moves still to do; -1 = count them now). */
    private void wear(Character bot, int left) {
        Map<Integer, BotGear.Piece> pick = BotGear.best(bot, mobs(bot), Map.of());
        int n = left < 0 ? pick.size() : left;
        if (n == 0 || pick.isEmpty()) {
            return;
        }
        Map.Entry<Integer, BotGear.Piece> e = pick.entrySet().iterator().next();
        int id = e.getValue().id();
        MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), e.getValue().ref().getPosition(), e.getKey().shortValue(), false)), bot.getClient());
        Item on = bot.getInventory(InventoryType.EQUIPPED).getItem(e.getKey().shortValue());
        if (on == null || on.getItemId() != id) { // refused (a full bag cannot take the piece it displaces): the next sale makes room
            return;
        }
        BotEvents.emit(bot, BotEvents.Kind.EQUIP, id, 0, e.getKey(), 0);
        if (e.getKey() == -11) {
            cooldownUntil = 0; // a new bow or claw wants its ammo now
        }
        if (n > 1) {
            acts.addFirst(() -> wear(bot, n - 1));
        }
    }

    private static void takeOff(Character bot, BotGear.Shed s) {
        short slot = s.off().getPosition(), free = bot.getInventory(InventoryType.EQUIP).getNextFreeSlot();
        if (slot < 0 && (s.on() != null || free > 0)) {
            MOVE.handlePacket(BotPackets.in(s.on() != null ? BotActs.equip(tick(), s.on().getPosition(), slot, false) : BotActs.unequip(tick(), slot, free)), bot.getClient());
        }
    }

    private record Stock(Shop shop, int index, long price) {
    }

    /** Scrolls (and the white scroll) Tulcus and Inkwell sell, cheapest per id. */
    private static Map<Integer, Stock> scrollStock() {
        Map<Integer, Stock> out = new HashMap<>();
        for (int id : SCROLL_SHOPS) {
            Shop s = ShopFactory.getInstance().getShop(id);
            for (int i = 0; s != null && i < s.getItems().size(); i++) {
                ShopItem it = s.getItems().get(i);
                Stock old = out.get(it.getItemId());
                if ((it.getItemId() / 10000 == 204 || it.getItemId() == ItemId.WHITE_SCROLL) && BotItems.exists(it.getItemId()) && it.getPrice() > 0 && (old == null || it.getPrice() < old.price())) {
                    out.put(it.getItemId(), new Stock(s, i, it.getPrice()));
                }
            }
        }
        return out;
    }

    private boolean fetch(Character bot, Map<Integer, Stock> stock, int itemId) {
        Stock st = stock.get(itemId);
        if (bot.getInventory(InventoryType.USE).findById(itemId) == null && st != null) {
            if (walksToNpc() && st.shop() != shop) { // sold at another NPC: the visit goes there after this, once
                if (!errandDone && !visitedLately(bot, st.shop())) {
                    errand = st.shop();
                }
                return false;
            }
            bot.setShop(st.shop());
            long before = bot.getMeso();
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) st.index(), itemId, (short) 1)), bot.getClient());
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
            if (bot.getMeso() < before) {
                BotEvents.emit(bot, BotEvents.Kind.BUY, itemId, 1, (int) (before - bot.getMeso()), 0);
            }
        }
        return bot.getInventory(InventoryType.USE).findById(itemId) != null;
    }

    /** Skill books (228xxxx: Maple Warrior from the 4th-job quest, a drop) already in his bag for a skill he has not mastered that far: read, as a player does. */
    private static void readOwnBooks(Character bot) {
        if (bot.getJob().getId() % 10 != 2 && bot.getJob().getId() < 2217) {
            return;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (Item it : new ArrayList<>(bot.getInventory(InventoryType.USE).list())) {
            if (it.getItemId() / 10000 == 228) {
                Map<String, Integer> d = ii.getSkillStats(it.getItemId(), bot.getJob().getId());
                client.Skill sk = d == null || d.get("skillid") == 0 ? null : client.SkillFactory.getSkill(d.get("skillid"));
                if (sk != null && d.get("masterLevel") > bot.getMasterLevel(sk) && d.get("reqSkillLevel") <= bot.getSkillLevel(sk)) {
                    BOOK.handlePacket(BotPackets.in(BotActs.skillBook(tick(), it.getPosition(), it.getItemId())), bot.getClient());
                }
            }
        }
    }

    /** The mastery book his build wants next, bought at Sly the way @masteryshop opens it, and read; a failed read buys again next visit. */
    static void book(Character bot) {
        readOwnBooks(bot);
        Shop s = ShopFactory.getInstance().getShop(BOOK_SHOP);
        if (s == null) {
            return;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int pick = -1, best = Integer.MAX_VALUE;
        for (int skill : server.bot.life.BotBuild.bookSkills(bot)) {
            client.Skill sk = client.SkillFactory.getSkill(skill);
            for (int i = 0; i < s.getItems().size(); i++) {
                ShopItem it = s.getItems().get(i);
                int cls = it.getItemId() / 10000;
                Map<String, Integer> d = cls == 229 || cls == 562 || cls == 228 && bot.getJob().getId() / 100 == 22 ? ii.getSkillStats(it.getItemId(), bot.getJob().getId()) : null; // Evan's skill books are 228, three of his mastery books are cash (562)
                if (d != null && d.get("skillid") == skill && d.get("masterLevel") > bot.getMasterLevel(sk) && d.get("masterLevel") < best
                        && d.get("reqSkillLevel") <= bot.getSkillLevel(sk) && it.getPrice() > 0) {
                    pick = i;
                    best = d.get("masterLevel");
                }
            }
            if (pick >= 0) {
                break;
            }
        }
        if (pick < 0) {
            return;
        }
        int id = s.getItems().get(pick).getItemId();
        InventoryType inv = id / 10000 == 562 ? InventoryType.CASH : InventoryType.USE;
        if (bot.getInventory(inv).findById(id) == null && bot.getMeso() >= s.getItems().get(pick).getPrice()) {
            bot.setShop(s);
            long before = bot.getMeso();
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) pick, id, (short) 1)), bot.getClient());
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
            if (bot.getMeso() < before) {
                BotEvents.emit(bot, BotEvents.Kind.BUY, id, 1, (int) (before - bot.getMeso()), 0);
            }
        }
        Item book = bot.getInventory(inv).findById(id);
        if (book != null) {
            if (inv == InventoryType.CASH) {
                server.bot.life.BotCashUse.book(bot, book);
            } else {
                BOOK.handlePacket(BotPackets.in(BotActs.skillBook(tick(), book.getPosition(), id)), bot.getClient());
            }
            server.bot.life.BotBuild.spend(bot);
        }
    }

    /** Summoning Rocks for his skills that use them up, from a shop that sells them where scrolls are bought: a stack when he holds under half of one. */
    private void rocks(Character bot) {
        if (!server.bot.party.BotSummon.consumes(bot, SUMMONING_ROCK)) {
            return;
        }
        Stock st = null;
        for (int id : SCROLL_SHOPS) {
            Shop s = ShopFactory.getInstance().getShop(id);
            for (int i = 0; s != null && i < s.getItems().size(); i++) {
                ShopItem it = s.getItems().get(i);
                if (it.getItemId() == SUMMONING_ROCK && it.getPrice() > 0 && (st == null || it.getPrice() < st.price())) {
                    st = new Stock(s, i, it.getPrice());
                }
            }
        }
        int stack = ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), SUMMONING_ROCK);
        int held = bot.getInventory(InventoryType.ETC).countById(SUMMONING_ROCK);
        int qty = st == null ? 0 : (int) Math.min(stack - held, bot.getMeso() / st.price());
        if (held * 100 >= stack * BotSupply.AMMO_BELOW_PCT || qty <= 0) {
            return;
        }
        if (walksToNpc() && st.shop() != shop) {
            if (!errandDone && !visitedLately(bot, st.shop())) {
                errand = st.shop();
            }
            return;
        }
        bot.setShop(st.shop());
        long before = bot.getMeso();
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) st.index(), SUMMONING_ROCK, (short) qty)), bot.getClient());
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
        if (bot.getMeso() < before) {
            BotEvents.emit(bot, BotEvents.Kind.BUY, SUMMONING_ROCK, qty, (int) (before - bot.getMeso()), 0);
        }
    }

    /** One planned scroll per step, re-planned each time (a fail or a curse changes the rest); left = steps still to do, -1 = the plan's length. */
    private void scroll(Character bot, int left) {
        Map<Integer, Stock> stock = scrollStock();
        Map<Integer, Long> prices = new HashMap<>();
        stock.forEach((id, st) -> {
            if (bot.getItemQuantity(id, false) > 0 || BotPrices.listed(id) == 0 || BotScrolls.cost(id, st.price()) >= st.price()) { // a player's stall sells it for less: bought there (BotPlan's wants), not here
                prices.put(id, st.price());
            }
        });
        List<BotScrolls.Step> steps = BotScrolls.plan(bot, mobs(bot), BotGear.dials(bot.getId()), prices);
        steps.removeIf(s -> bot.getInventory(InventoryType.USE).findById(s.scroll()) == null && !stock.containsKey(s.scroll())); // a clean slate wanted from players waits for the market
        int n = left < 0 ? steps.size() : left;
        if (n == 0 || steps.isEmpty()) {
            return;
        }
        BotScrolls.Step st = steps.get(0);
        if (st.white()) {
            fetch(bot, stock, ItemId.WHITE_SCROLL);
        }
        if (fetch(bot, stock, st.scroll())) {
            Item sc = bot.getInventory(InventoryType.USE).findById(st.scroll());
            Item target = bot.getInventory(InventoryType.EQUIPPED).getItem((short) st.slot());
            int level = target instanceof Equip te ? te.getLevel() : 0;
            int targetId = target == null ? 0 : target.getItemId();
            SCROLL.handlePacket(BotPackets.in(BotActs.scroll(tick(), sc.getPosition(), (short) st.slot(), st.white())), bot.getClient());
            Item after = bot.getInventory(InventoryType.EQUIPPED).getItem((short) st.slot());
            BotEvents.emit(bot, BotEvents.Kind.SCROLL, st.scroll(), targetId,
                    after == null ? 2 : after instanceof Equip ae && ae.getLevel() > level ? 1 : 0,
                    after instanceof Equip ae2 ? ae2.getUpgradeSlots() : 0);
            if (n > 1) {
                acts.addFirst(() -> scroll(bot, n - 1));
            }
        }
    }

    /** Scissors of Karma on an item he keeps to sell that is untradeable only until the scissors, when it sells for more than they cost to make. */
    private void karma(Character bot) {
        long cost = bot.getItemQuantity(BotCashUse.KARMA_PLATINUM, false) > 0 ? 0 : BotSlots.nxMesos(BotCashUse.KARMA);
        if (cost < 0 || BotCashUse.can(bot, BotCashUse.KARMA) + bot.getItemQuantity(BotCashUse.KARMA_PLATINUM, false) == 0) {
            return;
        }
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE}) {
            for (Item it : bot.getInventory(t)) {
                if (BotValue.fate(bot, it) == BotValue.Fate.KEEP && BotSlots.karmaPays(it, cost)) {
                    BotCashUse.karma(bot, it);
                    return;
                }
            }
        }
    }

    /**
     * Scrolling for profit, one move per step: buy the clean equip this shop sells that pays most (or take up the one he bought at the Free Market), hammer it for slots
     * where the expected sale pays the NX, put it on, scroll it (the shop's scroll, or chaos where that gains more), clean-slate a failed slot that pays, take his own
     * piece back. Only while the expected sale beats the equip and the scrolls.
     */
    private void craft(Character bot) {
        Equip p = BotCraft.project(bot);
        if (p == null) {
            if (BotCraft.adopt(bot, BotPlan.of(bot).spendable())) {
                acts.addFirst(() -> craft(bot));
            } else {
                buyProject(bot);
            }
            return;
        }
        short slot = (short) BotGear.slotOf(p.getItemId());
        Inventory worn = bot.getInventory(InventoryType.EQUIPPED);
        if (p.getPosition() > 0) {
            if (BotCraft.hammersLeft(bot, p) > 0) {
                BotCashUse.hammer(bot, p);
                acts.addFirst(() -> craft(bot));
                return;
            }
            BotCraft.displaced(bot, worn.getItem(slot) == null ? 0 : worn.getItem(slot).getItemId());
            MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), p.getPosition(), slot, false)), bot.getClient());
            if (worn.getItem(slot) == null || worn.getItem(slot).getItemId() != p.getItemId()) {
                BotCraft.release(bot);
                return;
            }
            acts.addFirst(() -> craft(bot));
            return;
        }
        Map<Integer, Stock> stock = scrollStock();
        Map<Integer, Long> prices = new HashMap<>();
        stock.forEach((id, st) -> prices.put(id, st.price()));
        prices.replaceAll((id, store) -> bot.getItemQuantity(id, false) > 0 ? Math.min(store, BotScrolls.market(id)) : store);
        BotScrolled.Typical t = BotScrolled.gamble(p.getItemId(), BotValue.ownJob(p.getItemId(), bot.getJob().getId()));
        BotCraft.Use use = p.getUpgradeSlots() > 0 ? BotCraft.next(p, t, prices) : null;
        BotSlots.Slate slate = p.getUpgradeSlots() == 0 ? BotCraft.slate(bot, p, prices) : null;
        int level = p.getLevel();
        int scroll = use != null ? use.scroll() : slate != null ? slate.id() : 0;
        if (scroll != 0 && (use == null || !use.white() || fetch(bot, stock, ItemId.WHITE_SCROLL)) && fetch(bot, stock, scroll)) {
            Item sc = bot.getInventory(InventoryType.USE).findById(scroll);
            if (slate != null) {
                BotCraft.slated(bot);
            }
            SCROLL.handlePacket(BotPackets.in(BotActs.scroll(tick(), sc.getPosition(), slot, use != null && use.white())), bot.getClient());
            Item after = worn.getItem(slot);
            BotEvents.emit(bot, BotEvents.Kind.SCROLL, scroll, p.getItemId(), after == null ? 2 : after instanceof Equip ae && ae.getLevel() > level ? 1 : 0,
                    after instanceof Equip ae2 ? ae2.getUpgradeSlots() : 0);
            acts.addFirst(() -> craft(bot));
            return;
        }
        Item own = bot.getInventory(InventoryType.EQUIP).findById(BotCraft.displaced(bot));
        boolean done = p.getUpgradeSlots() == 0;
        boolean back = own != null && (!done || BotGear.gain(bot, mobs(bot), (Equip) own) > 0); // done and the new one is the better: he keeps it on, his old piece is sold like any spare
        if (back) { // or the scroll is at another shop: his own piece back, the project waits in the bag
            MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), own.getPosition(), slot, false)), bot.getClient());
        }
        if (done) {
            if (back || own == null && BotCraft.craftsman(bot.getId())) {
                BotCraft.finished(bot, p);
            }
            BotCraft.release(bot);
        }
    }

    private void buyProject(Character bot) {
        BotCraft.Plan plan = shop == null ? null : BotCraft.choose(bot, equips(bot, shop), BotPlan.of(bot).spendable());
        int id = plan == null ? 0 : plan.id();
        if (id == 0 || bot.getInventory(InventoryType.EQUIP).getNumFreeSlot() < 2) { // one for the piece it displaces
            return;
        }
        ShopItem item = shop.getItems().get(indexOf(shop, id));
        bot.setShop(shop);
        purchase(bot, new BotSupply.Want(shop.getId(), indexOf(shop, id), id, item.getPrice(), 1));
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
        if (bot.getInventory(InventoryType.EQUIP).findById(id) != null) {
            BotScrolled.Typical t = BotScrolled.gamble(id, BotValue.ownJob(id, bot.getJob().getId()));
            BotCraft.mark(bot, id, item.getPrice() + (long) (BotScrolled.tuc(id) + plan.hammers()) * t.price(), plan.hammers());
            acts.addFirst(() -> craft(bot));
        }
    }

    /** Slots the item can still fill: room in its stacks, empty slots, and use items that would be sold for room. */
    private static int capacity(Character bot, int itemId) {
        int slotMax = ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), itemId);
        Inventory inv = bot.getInventory(InventoryType.USE);
        Set<Short> junk = new HashSet<>(sellOrder(uses(bot)));
        long room = 0;
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            if (it == null || junk.contains(s)) {
                room += slotMax;
            } else if (it.getItemId() == itemId) {
                room += Math.max(0, slotMax - it.getQuantity());
            }
        }
        return (int) Math.min(room, Integer.MAX_VALUE);
    }
}
