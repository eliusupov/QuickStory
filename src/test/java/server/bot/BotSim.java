package server.bot;

import client.Character;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.life.BotSolo;
import server.bot.fight.BotMobs;
import server.bot.move.BotNav;
import server.bot.shop.BotShopData;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.ThreadManager;
import server.TimerManager;
import server.life.LifeFactory;
import server.life.Monster;
import server.maps.MapFactory;
import server.maps.MapManager;
import server.maps.MapleMap;
import net.server.Server;
import net.server.channel.Channel;
import net.server.world.World;
import tools.DatabaseConnection;

import java.awt.Point;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Headless sim for the real Bot tick loop: real wz map, real mobs, real Character objects, real packet handlers.
 * Only the DB and sockets are fake. Time is BotClock's manual clock, advanced STEP_MS per tick with no sleeping,
 * so a sim runs as fast as the CPU allows and every wait ends early on success.
 */
public final class BotSim implements AutoCloseable {
    public static final int STEP_MS = 16;
    public int stepMs = STEP_MS; // sim time per Bot tick
    public java.util.function.LongSupplier steps; // non-null: the sim time of each tick, e.g. the live server's uneven ones

    /** Packet capture: what the bot's client and the owner's client would have been sent. */
    public static final class CapClient extends BotClient {
        public final List<byte[]> got = new ArrayList<>();

        public CapClient() {
            super(0, 1);
        }

        @Override
        public synchronized void sendPacket(Packet p) {
            got.add(p.getBytes());
        }
    }

    public final CapClient botClient = new CapClient();
    public final CapClient ownerClient = new CapClient();
    public final Character bot;
    public final Character owner;
    public final MapleMap map;
    /** {mob id, x, y} of the mobs the map spawns by itself (removed from the sim; a scenario may re-place them). */
    public final List<int[]> natives = new ArrayList<>();
    private final Map<Integer, MapleMap> maps = new java.util.HashMap<>();
    private final MockedStatic<DatabaseConnection> db;
    private MockedStatic<Server> server;
    private MockedStatic<ShopFactory> shops;
    public final Bot self;
    final List<Bot> extra = new ArrayList<>();
    private final List<Monster> mobs = new ArrayList<>();
    public BotSimMobs live;
    public final List<Throwable> tickErrors = new ArrayList<>();
    
    public static void initOnce() {
        TimerManager.getInstance().start();
        ThreadManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    public BotSim(int mapId, Point botAt, Point ownerAt, int... skillsAndLevels) throws Exception {
        this(false, mapId, botAt, ownerAt, skillsAndLevels);
    }

    /** warps = true: the bot (a spy) and the owner can change maps in the sim (`warp`, `ownerWarp`); the real changeMap needs a channel server. */
    public BotSim(boolean warps, int mapId, Point botAt, Point ownerAt, int... skillsAndLevels) throws Exception {
        this(warps, mapId, botAt, ownerAt, null, 0, skillsAndLevels);
    }

    /** The bot is a real character of this job and level (BotSimBuild): its own stats, skills, HP/MP, gear and potions, no kit() or stats() needed. */
    public BotSim(boolean warps, int mapId, Point botAt, Point ownerAt, Job job, int level) throws Exception {
        this(warps, mapId, botAt, ownerAt, job, level, new int[0]);
    }

    private BotSim(boolean warps, int mapId, Point botAt, Point ownerAt, Job job, int level, int[] skillsAndLevels) throws Exception {
        BotClock.useManual(System.currentTimeMillis());
        TimerManager.getInstance().useSimClock(BotClock::now); // drops, reactors and map tasks keep the sim's time, not the machine's
        db = Mockito.mockStatic(DatabaseConnection.class, Mockito.withSettings().stubOnly());
        db.when(DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.withSettings().stubOnly().defaultAnswer(Mockito.RETURNS_DEEP_STUBS))); // every query: no rows
        if (warps || job != null) { // levelUp needs a world; MapleMap.getReturnMap and friends go through Server -> World -> Channel -> map factory
            server = Mockito.mockStatic(Server.class, Mockito.withSettings().stubOnly());
            Server srv = stub(Server.class);
            World w = stub(World.class);
            Channel ch = stub(Channel.class);
            MapManager mm = stub(MapManager.class);
            server.when(Server::getInstance).thenReturn(srv);
            Mockito.when(srv.getWorld(Mockito.anyInt())).thenReturn(w);
            Mockito.when(w.getChannel(Mockito.anyInt())).thenReturn(ch);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch); // the client's direct lookup, e.g. a portal's map change
            Mockito.when(w.getChannelsSize()).thenReturn(1);
            Mockito.when(w.getExpRate()).thenReturn(1);
            Mockito.when(w.getMesoRate()).thenReturn(1);
            Mockito.when(w.getDropRate()).thenReturn(1f);
            Mockito.when(w.getBossDropRate()).thenReturn(1);
            Mockito.when(ch.getMapFactory()).thenReturn(mm);
            Mockito.when(ch.getPlayerStorage()).thenReturn(new net.server.PlayerStorage()); // no one logged in by it: a buff cancel (a swing in Dark Sight) sends no packets instead of failing
            Mockito.when(ch.getServiceAccess(net.server.services.type.ChannelServices.OVERALL)).thenReturn(stub(net.server.services.task.channel.OverallService.class));
            Mockito.when(ch.getServiceAccess(net.server.services.type.ChannelServices.MOB_CLEAR_SKILL)).thenReturn(stub(net.server.services.task.channel.MobClearSkillService.class));
            Mockito.when(ch.getServiceAccess(net.server.services.type.ChannelServices.MOB_STATUS)).thenReturn(stub(net.server.services.task.channel.MobStatusService.class));
            Mockito.when(ch.getServiceAccess(net.server.services.type.ChannelServices.MOB_MIST)).thenReturn(stub(net.server.services.task.channel.MobMistService.class));
            Mockito.when(mm.getMap(Mockito.anyInt())).thenAnswer(i -> mapOfUnchecked(i.getArgument(0)));
            shops = Mockito.mockStatic(ShopFactory.class, Mockito.withSettings().stubOnly()); // the DB has no shop rows: every NPC sells potions (stock, price from item data); a buy adds them and takes the mesos
            ShopFactory sf = stub(ShopFactory.class);
            Shop shop = stub(Shop.class);
            List<ShopItem> stock = new ArrayList<>();
            for (int id : new int[]{2000000, 2000001, 2000002, 2000003, 2000006}) {
                stock.add(new ShopItem((short) 1000, id, ItemInformationProvider.getInstance().getPrice(id, 1), 0));
            }
            shops.when(ShopFactory::getInstance).thenReturn(sf);
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(shop);
            Mockito.when(shop.getItems()).thenReturn(stock);
            Mockito.doAnswer(i -> {
                client.Client c = i.getArgument(0);
                ShopItem it = stock.get((short) i.getArgument(1));
                int qty = (short) i.getArgument(3);
                c.getPlayer().getInventory(InventoryType.USE).addItem(new Item(it.getItemId(), (short) 0, (short) qty));
                c.getPlayer().gainMeso(-it.getPrice() * qty, false);
                return null;
            }).when(shop).buy(Mockito.any(client.Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
        }
        map = mapOf(mapId);
        Character b = job == null ? fighter(botClient, 53, "SimBot", skillsAndLevels) : BotSimBuild.make(botClient, map, 53, "SimBot", job, level);
        bot = b;
        if (warps) {
            BotSimWarp.install(bot, this);
        }
        owner = Character.getDefault(ownerClient);
        setField(owner, "id", 1);
        owner.setName("SimOwner");
        join(owner, ownerAt);
        join(bot, botAt);
        botClient.setPlayer(bot);
        ownerClient.setPlayer(owner);
        Bot.rng = null;
        self = new Bot();
        self.bot = bot;
        self.lead(owner);
        self.planSeed = 0; // the sims' fixed first roll
        BotRoster.register(self);
    }

    /** A mock that records no calls: Mockito walks the stack for every recorded call, and the sim's channel mocks are called every tick. */
    private static <T> T stub(Class<T> c) {
        return Mockito.mock(c, Mockito.withSettings().stubOnly());
    }

    private MapleMap mapOfUnchecked(int id) {
        try {
            return mapOf(id);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The map loaded once per sim, without its own mobs (their {id, x, y} go to `natives` for the first map). */
    public MapleMap mapOf(int id) throws Exception {
        MapleMap m = maps.get(id);
        if (m == null) {
            m = MapFactory.loadMapFromWz(id, 0, 1, null);
            for (Monster mob : new ArrayList<>(m.getAllMonsters())) {
                if (maps.isEmpty()) {
                    natives.add(new int[]{mob.getId(), mob.getPosition().x, mob.getPosition().y});
                }
                m.removeMapObject(mob); // only the mobs a scenario places
            }
            maps.put(id, m);
            if (server == null) { // no channel: townShop's lookup throws (two stack traces a swing) and finds no shop; the cached "none" is the same answer
                int town = m.getReturnMapId() == constants.id.MapId.NONE ? id : m.getReturnMapId();
                if (BotShopData.SHOPS.putIfAbsent(town, java.util.Optional.empty()) == null) {
                    noShop.add(town);
                }
            }
        }
        return m;
    }

    private final List<Integer> noShop = new ArrayList<>();

    /** What changeMapInternal ends up doing for the bot's logic: leave the old map, enter the new one, tell Bot. */
    public void warp(Character ch, MapleMap to, Point at) {
        try {
            @SuppressWarnings("unchecked")
            Collection<Character> from = (Collection<Character>) getField(ch.getMap(), "characters");
            from.remove(ch);
            ch.setMap(to);
            ch.setMapId(to.getId());
            ch.setPosition(new Point(at));
            @SuppressWarnings("unchecked")
            Collection<Character> into = (Collection<Character>) getField(to, "characters");
            into.add(ch);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        BotHooks.onMapChange(ch);
    }

    void ownerWarp(int mapId, Point at) throws Exception {
        warp(owner, mapOf(mapId), at);
    }

    /** The owner's client sending one absolute movement fragment (what MovePlayerHandler hands Bot). */
    void ownerMove(Point to, int stance) {
        owner.setPosition(new Point(to));
        owner.setStance(stance);
        byte[] d = new byte[15];
        d[0] = 1;
        d[2] = (byte) to.x;
        d[3] = (byte) (to.x >> 8);
        d[4] = (byte) to.y;
        d[5] = (byte) (to.y >> 8);
        d[12] = (byte) stance;
        d[13] = 100;
        BotHooks.onPlayerMove(owner, d);
    }

    /** Nimble Feet 3, the level live bots get from their free beginner points (BotBuild.spend); BotBuff casts it on its own cycle. */
    public static void nimbleFeet(Character ch) {
        Skill sk = SkillFactory.getSkill(ch.getBeginnerSkillBlock() + 1002);
        if (ch.getSkillLevel(sk) < 3) {
            ch.changeSkillLevel(sk, (byte) 3, 3, -1);
        }
    }

    private Character fighter(CapClient c, int id, String name, int... skillsAndLevels) throws Exception {
        Character ch = Character.getDefault(c);
        setField(ch, "id", id);
        ch.setName(name);
        ch.setJob(Job.FIGHTER);
        ch.setLevel(40);
        setField(ch, "str", 120);
        setField(ch, "dex", 50);
        for (int i = 0; i < skillsAndLevels.length; i += 2) {
            Skill sk = SkillFactory.getSkill(skillsAndLevels[i]);
            ch.changeSkillLevel(sk, (byte) skillsAndLevels[i + 1], skillsAndLevels[i + 1], -1);
        }
        return ch;
    }

    /** Puts a character into the map the way addPlayer ends up (without the world server it needs). */
    private void join(Character ch, Point at) throws Exception {
        ch.setMap(map);
        ch.setMapId(map.getId());
        ch.setPosition(new Point(at));
        setField(ch, "loggedIn", true);
        setField(ch, "autoban", new client.autoban.AutobanManager(ch));
        setField(ch, "cashshop", stub(server.CashShop.class)); // a logged-in character always has one: portal and map changes ask it
        @SuppressWarnings("unchecked")
        Collection<Character> chars = (Collection<Character>) getField(map, "characters");
        chars.add(ch);
    }

    /** A player with a real (non-bot) client on the map: the only kind that can control mobs. */
    public Character player(int id, Point at) throws Exception {
        Character ch = Character.getDefault(Mockito.mock(client.Client.class));
        setField(ch, "id", id);
        ch.setName("Player" + id);
        join(ch, at);
        ((java.util.concurrent.atomic.AtomicBoolean) getField(ch, "awayFromWorld")).set(false);
        return ch;
    }

    void stats(int str, int dex, int luk) throws Exception {
        setField(bot, "str", str);
        setField(bot, "dex", dex);
        setField(bot, "luk", luk);
    }

    /** Equips a sword, gives max HP/MP and potions; call after construction. */
    public void kit(int hp, int mp, int hpPotions, int mpPotions) {
        kit(bot, hp, mp, hpPotions, mpPotions);
    }

    public void kit(Character bot, int hp, int mp, int hpPotions, int mpPotions) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Equip sword = (Equip) ii.getEquipById(1302000);
        sword.setPosition((short) -11);
        bot.getInventory(InventoryType.EQUIPPED).addItemFromDB(sword);
        bot.updateMaxHpMaxMp(hp, mp);
        bot.equipChanged();
        bot.updateHpMp(bot.getCurrentMaxHp(), bot.getCurrentMaxMp());
        if (hpPotions > 0) {
            bot.getInventory(InventoryType.USE).addItem(new Item(2000002, (short) 0, (short) hpPotions));
        }
        if (mpPotions > 0) {
            bot.getInventory(InventoryType.USE).addItem(new Item(2000003, (short) 0, (short) mpPotions));
        }
    }

    /** Seeds the bot's RNG and Randomizer too, so a run replays. Mobs placed from now on live like in the game (BotSimMobs): real HP, they walk, get knocked back, die, drop, respawn. Without it they stand still with 5M HP. */
    public BotSim live(long seed) {
        live = new BotSimMobs(this, seed);
        Bot.rng = new java.util.Random(seed);
        try { // the game's drops and mob rolls draw from Randomizer: a replay seeds it too
            java.lang.reflect.Field f = tools.Randomizer.class.getDeclaredField("rand");
            f.setAccessible(true);
            ((java.util.Random) f.get(null)).setSeed(seed);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return this;
    }

    public Monster mob(int id, int x, int y) {
        Monster m = LifeFactory.getMonster(id);
        map.spawnMonsterOnGroundBelow(m, new Point(x, y));
        if (live != null) {
            live.add(m);
        } else {
            m.addHp(5_000_000); // the sim watches behaviour, not kills
            mobs.add(m);
        }
        return m;
    }

    public int platform() {
        return BotNav.of(map).platformAt(bot.getPosition());
    }

    /** Ticks the real Bot loop until `until` holds or maxMs of sim time passed. */
    /** One bot tick from another package. */
    public static void step(Bot b) {
        b.step();
    }

    public boolean run(long maxMs, BooleanSupplier until) throws Exception {
        long end = BotClock.now() + maxMs;
        long dt = steps == null ? stepMs : steps.getAsLong();
        do {
            for (Monster m : mobs) {
                if (m.isAlive() && m.getHp() < 1_000_000) {
                    m.addHp(5_000_000);
                }
            }
            if (live != null) {
                live.tick(BotClock.now(), dt);
            } else {
                BotMobs.releaseAll(); // mobs stand still unless the scenario asks for live ones
            }
            TimerManager.getInstance().runDue();
            for (Bot b : tickOrder()) {
                try {
                    b.step();
                } catch (Throwable e) {
                    tickErrors.add(e); // Bot.tick would swallow and log this
                }
            }
            if (until.getAsBoolean()) {
                return true;
            }
            BotClock.advance(dt);
            dt = steps == null ? stepMs : steps.getAsLong();
        } while (BotClock.now() < end);
        return until.getAsBoolean();
    }

    private List<Bot> tickOrder() {
        List<Bot> all = new ArrayList<>(List.of(self));
        all.addAll(extra);
        return all;
    }

    /** A second bot on the same map, led by the owner; run() ticks it after the first. */
    public Bot addBot(int id, String name, Point at) throws Exception {
        CapClient c = new CapClient();
        return addBot(fighter(c, id, name), c, at, true);
    }

    /** Another bot of any job and level (BotSimBuild), same map, led by the owner. */
    public Bot addBot(int id, String name, Point at, Job job, int level) throws Exception {
        CapClient c = new CapClient();
        return addBot(BotSimBuild.make(c, map, id, name, job, level), c, at, false);
    }

    private Bot addBot(Character ch, CapClient c, Point at, boolean kit) throws Exception {
        join(ch, at);
        c.setPlayer(ch);
        if (server != null) { // like the first bot: a portal works instead of failing on the missing player storage every tick
            BotSimWarp.install(ch, this);
        }
        if (kit) {
            kit(ch, 4000, 1500, 100, 100);
        }
        Bot b = new Bot();
        b.bot = ch;
        b.lead(owner);
        b.planSeed = 0;
        BotRoster.register(b);
        extra.add(b);
        return b;
    }

    /** Attacks the given character broadcast (skill ids, 0 = basic attack). */
    List<Integer> attacksOf(Character who) {
        List<Integer> out = new ArrayList<>();
        synchronized (ownerClient) {
            for (byte[] p : ownerClient.got) {
                if (opcode(p) == SendOpcode.CLOSE_RANGE_ATTACK.getValue() && i32(p, 2) == who.getId()) {
                    out.add(0);
                }
            }
        }
        return out;
    }

    // ---- packet decoding -------------------------------------------------------------------------------------

    public static int opcode(byte[] p) {
        return (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }

    /** Skill ids of every melee attack the bot broadcast (0 = basic attack). */
    List<Integer> attacks() {
        List<Integer> out = new ArrayList<>();
        synchronized (ownerClient) {
            for (byte[] p : ownerClient.got) {
                if (opcode(p) == SendOpcode.CLOSE_RANGE_ATTACK.getValue() && i32(p, 2) == bot.getId()) {
                    int level = p[2 + 4 + 2] & 0xFF;
                    out.add(level > 0 ? i32(p, 2 + 4 + 3) : 0);
                }
            }
        }
        return out;
    }

    /** Stance byte of every movement fragment the bot broadcast. */
    List<Integer> stances() {
        List<Integer> out = new ArrayList<>();
        synchronized (ownerClient) {
            for (byte[] p : ownerClient.got) {
                if (opcode(p) == SendOpcode.MOVE_PLAYER.getValue() && i32(p, 2) == bot.getId()) {
                    int n = p[10] & 0xFF;
                    int at = 11;
                    for (int f = 0; f < n; f++) {
                        int cmd = p[at] & 0xFF;
                        int stance = cmd == 1 ? 5 : cmd == 14 ? 7 : cmd == 15 ? 13 : 11;
                        if (at + stance + 2 >= p.length) {
                            break;
                        }
                        out.add(p[at + stance] & 0xFF);
                        at += stance + 3;
                    }
                }
            }
        }
        return out;
    }

    private static Object getField(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // next superclass
            }
        }
        throw new NoSuchFieldException(name);
    }

    public static void setField(Object o, String name, Object v) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(o, v);
                return;
            } catch (NoSuchFieldException e) {
                // next superclass
            }
        }
        throw new NoSuchFieldException(name);
    }

    /** A deal left open at the end of a sim would make every later bot with these ids busy for the rest of the JVM. */
    private void forgetDeals() throws Exception {
        java.lang.reflect.Field f = server.bot.shop.BotDeal.class.getDeclaredField("DEALS");
        f.setAccessible(true);
        Map<?, ?> deals = (Map<?, ?>) f.get(null);
        deals.remove(bot.getId());
        extra.forEach(b -> deals.remove(b.bot().getId()));
    }

    @Override
    public void close() throws Exception {
        try {
            BotSimWarp.remove(bot);
            extra.forEach(b -> BotSimWarp.remove(b.bot()));
            BotRoster.unregister(self);
            extra.forEach(BotRoster::unregister);
            forgetDeals();
            noShop.forEach(BotShopData.SHOPS::remove);
            Bot.rng = null;
        } finally {
            TimerManager.getInstance().useSimClock(null);
            BotClock.useSystem();
            if (shops != null) {
                shops.close();
            }
            if (server != null) {
                server.close();
            }
            db.close();
        }
    }
}
