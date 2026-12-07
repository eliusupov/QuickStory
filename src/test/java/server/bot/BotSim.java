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
import server.ItemInformationProvider;
import server.TimerManager;
import server.life.LifeFactory;
import server.life.Monster;
import server.maps.MapFactory;
import server.maps.MapleMap;
import tools.DatabaseConnection;

import java.awt.Point;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Headless sim for the real Bot tick loop: real wz map, real mobs, real Character objects, real packet handlers.
 * Only the DB and sockets are fake. Time is BotClock's manual clock, advanced STEP_MS per tick with no sleeping,
 * so a sim runs as fast as the CPU allows and every wait ends early on success.
 */
final class BotSim implements AutoCloseable {
    static final int STEP_MS = 16;

    /** Packet capture: what the bot's client and the owner's client would have been sent. */
    static final class CapClient extends BotClient {
        final List<byte[]> got = new ArrayList<>();

        CapClient() {
            super(0, 1);
        }

        @Override
        public synchronized void sendPacket(Packet p) {
            got.add(p.getBytes());
        }
    }

    final CapClient botClient = new CapClient();
    final CapClient ownerClient = new CapClient();
    final Character bot;
    final Character owner;
    final MapleMap map;
    private final MockedStatic<DatabaseConnection> db;
    private final Method step;
    private final List<Monster> mobs = new ArrayList<>();
    final List<Throwable> tickErrors = new ArrayList<>();
    
    static void initOnce() {
        TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    BotSim(int mapId, Point botAt, Point ownerAt, int... skillsAndLevels) throws Exception {
        BotClock.useManual(System.currentTimeMillis());
        db = Mockito.mockStatic(DatabaseConnection.class);
        db.when(DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS)); // every query: no rows
        map = MapFactory.loadMapFromWz(mapId, 0, 1, null);
        for (Monster m : new ArrayList<>(map.getAllMonsters())) {
            map.removeMapObject(m); // only the mobs a scenario places
        }
        bot = fighter(botClient, 53, "SimBot", skillsAndLevels);
        owner = Character.getDefault(ownerClient);
        setField(owner, "id", 1);
        owner.setName("SimOwner");
        join(owner, ownerAt);
        join(bot, botAt);
        botClient.setPlayer(bot);
        ownerClient.setPlayer(owner);
        resetBot();
        setStatic("bot", bot);
        setStatic("owner", owner);
        step = Bot.class.getDeclaredMethod("step");
        step.setAccessible(true);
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
        @SuppressWarnings("unchecked")
        Collection<Character> chars = (Collection<Character>) getField(map, "characters");
        chars.add(ch);
    }

    /** Equips a sword, gives max HP/MP and potions; call after construction. */
    void kit(int hp, int mp, int hpPotions, int mpPotions) {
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

    Monster mob(int id, int x, int y) {
        Monster m = LifeFactory.getMonster(id);
        map.spawnMonsterOnGroundBelow(m, new Point(x, y));
        m.addHp(5_000_000); // the sim watches behaviour, not kills (drops and exp need the DB)
        mobs.add(m);
        return m;
    }

    int platform() {
        return BotNav.of(map).platformAt(bot.getPosition());
    }

    /** Ticks the real Bot loop until `until` holds or maxMs of sim time passed. */
    boolean run(long maxMs, BooleanSupplier until) throws Exception {
        long end = BotClock.now() + maxMs;
        do {
            for (Monster m : mobs) {
                if (m.isAlive() && m.getHp() < 1_000_000) {
                    m.addHp(5_000_000);
                }
            }
            try {
                step.invoke(null);
            } catch (java.lang.reflect.InvocationTargetException e) {
                tickErrors.add(e.getCause()); // Bot.tick would swallow and log this
            }
            if (until.getAsBoolean()) {
                return true;
            }
            BotClock.advance(STEP_MS);
        } while (BotClock.now() < end);
        return until.getAsBoolean();
    }

    // ---- packet decoding -------------------------------------------------------------------------------------

    static int opcode(byte[] p) {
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
                    for (int f = 0; f < n; f++) {
                        int at = 11 + f * 14;
                        if (at + 12 >= p.length) {
                            break;
                        }
                        out.add(p[at + 11] & 0xFF);
                    }
                }
            }
        }
        return out;
    }

    // ---- Bot static state ------------------------------------------------------------------------------------

    /** Back to a freshly started Bot class: the loop's own fields are all static. */
    static void resetBot() throws Exception {
        for (Field f : Bot.class.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || f.getName().equals("log")) {
                continue;
            }
            f.setAccessible(true);
            if (Modifier.isFinal(f.getModifiers())) {
                Object v = f.get(null);
                if (v instanceof Queue<?> q) {
                    q.clear();
                } else if (v instanceof Map<?, ?> m) {
                    m.clear();
                }
                continue;
            }
            Class<?> t = f.getType();
            f.set(null, t == boolean.class ? Boolean.FALSE : t == int.class ? (Object) 0 : t == long.class ? (Object) 0L : null);
        }
        Bot.farm = true;
        BotFarm.reset();
        Field fp = Bot.class.getDeclaredField("farmPlatform");
        fp.setAccessible(true);
        fp.setInt(null, -1);
    }

    private static void setStatic(String name, Object v) throws Exception {
        Field f = Bot.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, v);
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

    private static void setField(Object o, String name, Object v) throws Exception {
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

    @Override
    public void close() throws Exception {
        try {
            resetBot();
        } finally {
            BotClock.useSystem();
            db.close();
        }
    }
}
