package server.bot.fight;

import server.bot.BotCache;
import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.inventory.Item;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.InPacket;
import net.server.channel.handlers.RangedAttackHandler;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotShopData;
import server.StatEffect;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Bow, crossbow, claw and gun attacks: the basic shot and ranged skills, sent through the real RangedAttackHandler, spending real ammo. */
public final class BotRanged implements BotAttack {
    public static final BotRanged INSTANCE = new BotRanged();
    private static final RangedAttackHandler ATTACK = new RangedAttackHandler();

    /** v84 client (shot search rect, 0x98e526..0x98e6a4): a shot hits along a line this far above his feet, widened by LINE_GROW[skill] up and down; only LTRB skills use their own lt / rb. */
    static final int LINE_PX = 28;
    private static final Set<Integer> LTRB = Set.of(5221008, 3111004, 3211004, 5201001, 5211003, 5211004, 5211005, 13101005, 13111000, 14101006, 21120006);
    private static final Map<Integer, Integer> LINE_GROW = Map.ofEntries(Map.entry(3121003, 20), Map.entry(3201005, 10), Map.entry(3221001, 20), Map.entry(3221003, 20),
            Map.entry(4111005, 36), Map.entry(4121003, 10), Map.entry(4221003, 10), Map.entry(11101004, 60), Map.entry(13111006, 10), Map.entry(14111002, 36),
            Map.entry(15111006, 150), Map.entry(15111007, 60), Map.entry(21100004, 60), Map.entry(21110004, 60));
    /** v84 client 0x788b62 (and 15111006, 0x98e846): these search the flat line or their own box; every other shot the cone (Cone). */
    private static final Set<Integer> FLAT = Set.of(3111004, 3121003, 3201005, 3211004, 3221001, 3221003, 4111005, 4121003, 4221003, 5201001, 5211004, 5211005, 5221008,
            11101004, 13101005, 13111000, 13111006, 14101006, 14111002, 15111006, 15111007, 21100004, 21110004, 21120006);

    /**
     * v84 client 0x68f578 (called at 0x98e8f5 with 4): a shot takes the first mob whose body meets one of the 20 px strips from him to his range,
     * each strip reaching a quarter of its distance above and below the line. The rectangle is the line's own box, for a mob beside him.
     */
    static final class Cone extends Rectangle {
        private static final int STRIP_PX = 20, SLOPE = 4;
        private final Rectangle near;
        private final int fromX, line, range;

        Cone(Rectangle near, int fromX, int line, int range) {
            super(near.x, near.y - range / SLOPE, near.width, near.height + 2 * (range / SLOPE));
            this.near = near;
            this.fromX = fromX;
            this.line = line;
            this.range = range;
        }

        boolean meets(Point mob, Rectangle body) {
            if (mob.x < x || mob.x > x + width) {
                return false;
            }
            int far = Math.min(range, Math.abs(mob.x - fromX) + Math.max(0, Math.min(-body.x, body.x + body.width)));
            int half = far / STRIP_PX * STRIP_PX / SLOPE, top = mob.y + body.y;
            return top < line + half && top + body.height > line - half || BotHit.reaches(mob, near, body);
        }
    }

    /** Ball travel per px of distance and its fit to the recorded Arrow Blow rows (bow only, 49 rows, rms 2.8 ms; other weapons unconfirmed). */
    static final double TRAVEL_MS_PER_PX = 1.4866;
    /** Ms the ball adds to the hit frame before it travels: 0, the recorded bow (423 vs 421) and crossbow (623 vs 627) delays equal the client-scaled frames before the afterimage frame. */
    static final int BALL_LEAD_MS = 0;
    /** Bytes 32..37 of every recorded ranged head (constant over 57 rows); meaning unknown (unconfirmed). */
    static final byte[] HEAD_UNKNOWN = {(byte) 0x92, (byte) 0xB3, (byte) 0xB2, 0x39, (byte) 0xBB, 0x09};
    private static final Map<Integer, Integer> HEAD_BYTE_41 = Map.of(22, 3, 23, 4, 86, 9); // by the action code, in every recorded row (v84 truth log: 2145 rows)
    private static final int TAIL_RISE_PX = 28; // recorded tail: player (x, y) twice, the second 28 px higher

    /** Skills left out of the ranged pick: mount or mark mechanics, other workers' escape skills, no damage field. */
    public static final Set<Integer> SKIP = Set.of(
            5201006, 5211006, 5220011, 5221007, 5221008, 5221003, // Recoil Shot (escape), Homing Beacon, Bullseye, Battleship Cannon / Torpedo, Aerial Strike
            4111004, 14101006, 4121004, 3101005); // Shadow Meso, Vampire, Ninja Ambush, Arrow Bomb

    private static final Map<Integer, Boolean> KIND = new ConcurrentHashMap<>();

    private BotRanged() {
    }

    /** Spacing habits of the ranged branches (bot-playstyles.md, careful column); BotStyle will carry them per personality. */
    public record Spacing(double engageMaxFrac, int engageMinPx, double backstepAfterAttack, double ledgeSnipeRate, int ledgeMinHeightPx, int ledgeEdgeMarginPx,
                   double jumpAttackRate, int jumpAttackIfTargetAbovePx, int rangedReachCapPx, int restockAtAmmo) {
        static final Spacing DEFAULTS = new Spacing(0.9, 0, 0, 0, 100, 30, 0.10, 40, 775, 0);

        /** Standing jump attacks are an assassin habit; every other class jumps to attack only when its movement needs it (BotEngage.hop / ledgeShot). */
        public static Spacing of(int job) {
            Spacing s = habits(job);
            boolean assassin = job / 100 % 10 == 4 && job / 10 % 10 != 2;
            return assassin ? s : new Spacing(s.engageMaxFrac, s.engageMinPx, s.backstepAfterAttack, s.ledgeSnipeRate, s.ledgeMinHeightPx, s.ledgeEdgeMarginPx, 0, s.jumpAttackIfTargetAbovePx, s.rangedReachCapPx, s.restockAtAmmo);
        }

        private static Spacing habits(int job) {
            Spacing d = DEFAULTS;
            return switch (job % 1000) { // a Cygnus, Aran or Evan job keeps its Explorer counterpart's habits (1510 = 510, 2110 = 110)
                case 300, 310, 311, 312 -> new Spacing(d.engageMaxFrac, 120, 0.8, 0.6, d.ledgeMinHeightPx, d.ledgeEdgeMarginPx, 0.10, d.jumpAttackIfTargetAbovePx, d.rangedReachCapPx, 800);
                case 320, 321, 322 -> new Spacing(d.engageMaxFrac, 140, 0.8, 0.7, d.ledgeMinHeightPx, d.ledgeEdgeMarginPx, 0.08, d.jumpAttackIfTargetAbovePx, d.rangedReachCapPx, 800);
                case 400, 410, 411, 412 -> new Spacing(d.engageMaxFrac, 100, 0.8, 0.2, d.ledgeMinHeightPx, d.ledgeEdgeMarginPx, 0.35, 40, d.rangedReachCapPx, 600);
                case 500, 520, 521, 522 -> new Spacing(d.engageMaxFrac, 110, 0.8, 0.5, d.ledgeMinHeightPx, d.ledgeEdgeMarginPx, 0.30, d.jumpAttackIfTargetAbovePx, d.rangedReachCapPx, 600);
                case 100, 110, 111, 112, 120, 121, 122, 130, 131, 132 -> jump(d, 0.03);
                case 510, 511, 512 -> jump(d, 0.2);
                default -> d;
            };
        }

        /** A party quest shot at a mob no walk reaches: the weapon's whole range (a player aims at the far edge there), still within the server's reach. */
        Spacing full() {
            return new Spacing(1.0, engageMinPx, backstepAfterAttack, ledgeSnipeRate, ledgeMinHeightPx, ledgeEdgeMarginPx, jumpAttackRate, jumpAttackIfTargetAbovePx, rangedReachCapPx, restockAtAmmo);
        }

        private static Spacing jump(Spacing d, double rate) {
            return new Spacing(d.engageMaxFrac, d.engageMinPx, d.backstepAfterAttack, d.ledgeSnipeRate, d.ledgeMinHeightPx, d.ledgeEdgeMarginPx, rate, d.jumpAttackIfTargetAbovePx, d.rangedReachCapPx, d.restockAtAmmo);
        }
    }

    @Override
    public Swing pick(Bot b, MapleMap map, Point pos, Boolean left) {
        Character bot = b.bot;
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        BotFight.Attacker a = BotFight.attacker(bot, wid, b.attackSpeed(w), BotShopData.mesoPerPoint(bot, BotShopData.Kind.MP), BotShopData.mesoPerPoint(bot, BotShopData.Kind.HP));
        Spacing sp = Spacing.of(bot.getJob().getId());
        return swing(bot, b.style, pos, b.kpq.snipe ? sp.full() : sp, wid, a, BotAmmo.bag(bot), (box, cap) -> b.target.inBox(map, box, pos, cap),
                b.style.humanChance(), new java.util.Random(b.planSeed), left, why -> b.note("skill-skip", why));
    }

    /** Skill.wz says this is a projectile skill: damage by ball or bullets, not held, not a bow swing (afterimage). `weapon` node = the weapon type it needs. */
    public static boolean ranged(int skillId, int weaponType) {
        boolean shape = BotCache.get(KIND, skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + id);
            return sk != null && (BotKeydown.handles(id) || sk.getChildByPath("keydown") == null && sk.getChildByPath("prepare") == null && sk.getChildByPath("afterimage") == null) // Rapid Fire draws an afterimage too
                    && (sk.getChildByPath("ball") != null || sk.getChildByPath("level/1/bulletCount") != null || weapon(sk) != 0);
        });
        if (!shape) {
            return false;
        }
        return wields(skillId, weaponType);
    }

    /** The client refuses a skill whose `weapon` node is not the wielded weapon type (0x7884c4), so a remote swing of it plays nothing. */
    static boolean wields(int skillId, int weaponType) {
        int need = BotCache.get(NEED, skillId, id -> weapon(DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000)).getChildByPath("skill/" + id)));
        return need == 0 || need == weaponType;
    }

    private static int weapon(Data sk) {
        for (Data d : sk == null ? java.util.List.<Data>of() : sk.getChildren()) { // 5001003 spells the key "weapon " (trailing space): no path lookup, the XML provider rejects that name
            if (d.getName().trim().equals("weapon")) {
                return DataTool.getIntConvert(d);
            }
        }
        return 0;
    }

    private static final java.util.Map<Integer, Integer> NEED = new java.util.concurrent.ConcurrentHashMap<>();
    private record LevelKey(int skillId, int lv, String key) {
    }

    private static final java.util.Map<LevelKey, Integer> LEVEL_INT = new java.util.concurrent.ConcurrentHashMap<>();

    private static int levelInt(int skillId, int lv, String key) {
        return BotCache.get(LEVEL_INT, new LevelKey(skillId, lv, key), k -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", skillId / 10000));
            Data node = job == null ? null : job.getChildByPath("skill/" + skillId + "/level/" + lv);
            return node == null ? 0 : DataTool.getIntConvert(key, node, 0);
        });
    }

    /** The effect of `sk` when it is a ranged skill he can throw now (sealed, cooldown, MP, HP cost), else null; `why` hears the resource that is missing. */
    static StatEffect attackEffect(Character chr, BotStyle style, Skill sk, int weaponType, Consumer<String> why) {
        int lv = chr.getSkillLevel(sk);
        if (lv <= 0 || SKIP.contains(sk.getId()) || style.excludes(chr, sk.getId()) || !ranged(sk.getId(), weaponType)) {
            return null;
        }
        StatEffect e = sk.getEffect(lv);
        if (e == null || e.getDamage() <= 0 || !e.getStatups().isEmpty() || e.getHp() > 0) {
            return null;
        }
        String no = chr.hasDisease(Disease.SEAL) ? "sealed" : chr.skillIsCooling(sk.getId()) ? "cooling down"
                : chr.getMp() < e.getMpCon() ? "no MP (need " + e.getMpCon() + ", have " + chr.getMp() + ")"
                : e.getHpCon() > 0 && BotBuff.low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 30) ? "no HP (cost " + e.getHpCon() + ")" : null;
        if (no != null) {
            why.accept("skill " + sk.getId() + " skipped: " + no);
            return null;
        }
        return e;
    }

    /** The v84 client's shot range with no skill range (range getter 0x783b52): bow / crossbow 300, claw 200, gun 200, plus the learned Eye of Amazon (bow, crossbow) / Keen Eyes (claw) `range`; Cygnus ids when job / 1000 is 1. */
    public static int basicRangePx(Character chr, int weaponType) {
        boolean bow = weaponType == 45 || weaponType == 46;
        boolean cygnus = chr.getJob().getId() / 1000 == 1;
        int passive = bow ? cygnus ? 13000001 : 3000002 : weaponType == 47 ? cygnus ? 14000001 : 4000001 : 0;
        return (bow ? 300 : weaponType == 47 || weaponType == 49 ? 200 : 0) + (passive == 0 ? 0 : levelInt(passive, chr.getSkillLevel(passive), "range"));
    }

    /** Reach box of a shot facing left: the skill's lt / rb when the client uses them, else the line range px ahead (the skill's own range, else basicRangePx); the far edge scaled by engage_max_frac and capped by the server's reach. */
    static Rectangle reach(Point pos, boolean left, int skill, StatEffect e, int range, Spacing sp) {
        int cap = sp.rangedReachCapPx();
        boolean own = e != null && e.getLt() != null && LTRB.contains(skill);
        int grow = LINE_GROW.getOrDefault(skill, 0);
        Point lt = own ? e.getLt() : new Point(-range, -LINE_PX - grow);
        Point rb = own ? e.getRb() : new Point(0, -LINE_PX + 1 + grow);
        lt = new Point(Math.max(-cap, (int) (lt.x * sp.engageMaxFrac())), lt.y);
        Rectangle box = BotFight.box(pos, left, lt, rb);
        return own || FLAT.contains(skill) ? box : new Cone(box, pos.x, pos.y - LINE_PX, -lt.x);
    }

    /** Whether his basic shot from `from`, at its whole range, meets the mob were it standing at (mobX, its own height). */
    public static boolean meets(Bot b, Point from, Monster m, int mobX) {
        Item w = b.weapon();
        boolean left = mobX < from.x;
        Rectangle shot = reach(from, left, 0, null, basicRangePx(b.bot, BotFight.weaponType(w == null ? 0 : w.getItemId())), Spacing.DEFAULTS.full());
        return BotHit.reaches(new Point(mobX, m.getPosition().y), shot, BotHit.bounds(m.getId()));
    }

    /** A shot at nothing in range, as a player spams from a ledge until the mob walks into it. */
    public static Swing blank(boolean left) {
        return new Swing(0, null, List.of(), left);
    }

    /** Where to step back to after a shot when the target is inside engage_min_px: away from it, on his platform; null when it is not that close or there is no room. ponytail: no ledge hop yet. */
    static Point away(Character chr, BotNav nav, BotPhysics phys, Point pos, Swing sw) {
        Spacing sp = Spacing.of(chr.getJob().getId());
        Point m = sw.mobs().get(0).getPosition();
        int k = nav == null ? -1 : nav.platformOf(phys, pos);
        if (k < 0 || Math.abs(m.x - pos.x) >= sp.engageMinPx()) {
            return null;
        }
        BotNav.Plat pl = nav.plats.get(k);
        int x = Math.max(pl.x1() + 10, Math.min(pl.x2() - 10, m.x + (m.x < pos.x ? sp.engageMinPx() : -sp.engageMinPx())));
        BotPhysics.Field field = BotPhysics.forMap(chr.getMap());
        while (field != null && x != pos.x && !field.reaches(x)) { // a platform end past the map's side wall: he cannot walk there, and the step back would never end
            x += x > pos.x ? -1 : 1;
        }
        return Math.abs(x - pos.x) < 20 ? null : new Point(x, pos.y);
    }

    /** Best shot from here by expected value; no ammo, no candidate. */
    static Swing swing(Character chr, BotStyle style, Point pos, Spacing sp, int weaponId, BotFight.Attacker a, List<BotAmmo.Stack> bag,
                       BiFunction<Rectangle, Integer, List<Monster>> inBox, double human, java.util.Random rnd, Boolean side, Consumer<String> skipNote) {
        int wt = BotFight.weaponType(weaponId);
        List<StatEffect> fx = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        boolean skills = BotGate.can(BotGate.Action.SKILL, chr::hasDisease);
        for (Skill sk : skills ? new ArrayList<>(chr.getSkills().keySet()) : List.<Skill>of()) {
            StatEffect e = attackEffect(chr, style, sk, wt, skipped::add);
            if (e == null) {
                continue;
            }
            int capsule = levelInt(sk.getId(), chr.getSkillLevel(sk), "itemConsume");
            if (!BotAmmo.canShoot(chr, weaponId, bag, sk.getId(), e) || capsule > 0 && bag.stream().noneMatch(s -> s.itemId() == capsule && s.qty() > 0)) {
                skipped.add("skill " + sk.getId() + " skipped: no ammo");
                continue;
            }
            fx.add(e);
            ids.add(sk.getId());
        }
        if (!skipped.isEmpty()) {
            skipNote.accept(String.join("; ", skipped));
        }
        List<Swing> swings = new ArrayList<>();
        List<BotFight.Cand> cands = new ArrayList<>();
        boolean basic = BotAmmo.canShoot(chr, weaponId, bag, 0, null);
        int basicRange = basicRangePx(chr, wt);
        for (boolean left : side == null ? new boolean[]{true, false} : new boolean[]{side}) {
            if (basic) {
                List<Monster> hit = inBox.apply(reach(pos, left, 0, null, basicRange, sp), 1);
                swings.add(new Swing(0, null, hit, left));
                cands.add(BotFight.cand(a, hit, 0, 100, 1, 0, 0));
            }
            for (int i = 0; i < fx.size(); i++) {
                StatEffect e = fx.get(i);
                int own = levelInt(ids.get(i), chr.getSkillLevel(ids.get(i)), "range");
                int range = own > 0 ? own : basicRange;
                List<Monster> hit = inBox.apply(reach(pos, left, ids.get(i), e, range, sp), Math.max(1, e.getMobCount()));
                swings.add(new Swing(ids.get(i), e, hit, left));
                BotFight.Cand c = BotFight.cand(a, hit, ids.get(i), e.getDamage(), lines(e), e.getMpCon(), e.getHpCon());
                cands.add(new BotFight.Cand(c.damage(), c.ms() + BotKeydown.holdMs(ids.get(i)), c.mesos(), c.noise(), c.basic()));
            }
        }
        int pick = BotFight.pick(cands, human, rnd);
        return pick < 0 ? null : swings.get(pick);
    }

    /** Damage lines of one attack before Shadow Partner: the server's own cap, max(bulletCount, attackCount). */
    public static int lines(StatEffect fx) {
        return fx == null ? 1 : Math.max(1, Math.max(fx.getBulletCount(), fx.getAttackCount()));
    }

    /** The real client's ranged head bytes the builder leaves blank, and the 8-byte tail (player x, y, x, y - 28) the real packets end with. */
    static byte[] finish(byte[] raw, int tick, int slot, Point player) {
        ByteBuffer t = ByteBuffer.allocate(raw.length + 8).order(ByteOrder.LITTLE_ENDIAN);
        t.put(raw);
        t.position(32);
        t.put(HEAD_UNKNOWN);
        t.put(41, (byte) (int) HEAD_BYTE_41.getOrDefault(raw[39] & 0xFF, 3));
        t.putInt(43, tick); // client tick; rangedirection (byte 44) is read for key-held skills only
        t.putShort(47, (short) slot); // USE slot of the projectile stack: fits both recorded values (23, 6), unconfirmed
        t.position(raw.length);
        t.putShort((short) player.x).putShort((short) player.y).putShort((short) player.x).putShort((short) (player.y - TAIL_RISE_PX));
        return t.array();
    }

    static InPacket wrap(byte[] b) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(b));
    }

    /** One shot through the real ranged handler: per line the real physical formula (BotFightPhys.physLine) with the stack's attack, Darkness as in melee. Nothing is sent without a projectile. */
    @Override
    public void send(Bot b, Swing sw) {
        Character bot = b.bot;
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        if (BotKeydown.handles(sw.skill())) {
            List<BotAmmo.Stack> bag = BotAmmo.bag(bot);
            int speed = b.attackSpeed(w);
            BotKeydown.send(b, sw, roll(bot, sw, wid, BotAmmo.stack(wid, bot.getLevel(), bag, BotAmmo.bullets(sw.fx(), false)), BotFight.attacker(bot, wid, speed, 0, 0),
                    BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, 0), bag));
            return;
        }
        if (!b.can(BotGate.Action.ATTACK) || !BotEngage.swung(BotClock.now(), b.swingUntil)) {
            return;
        }
        StatEffect fx = sw.fx();
        boolean partner = bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null;
        List<BotAmmo.Stack> bag = BotAmmo.bag(bot);
        BotAmmo.Stack used = BotAmmo.stack(wid, bot.getLevel(), bag, BotAmmo.bullets(fx, partner));
        if (used == null && !BotAmmo.free(bot, sw.skill())) {
            return;
        }
        BotBuff.dismiss(bot, client.BuffStat.DARKSIGHT); // the client lets no one attack from Dark Sight
        int speed = b.attackSpeed(w);
        BotFight.Attacker att = BotFight.attacker(bot, wid, speed, 0, 0);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            b.note("skill", "no action data for skill " + sw.skill() + ", using the weapon stance");
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        List<BotPackets.Hit> hits = hits(bot, sw, wid, used, att, mv, bag, partner);
        int option = partner ? 8 : 0;
        List<Monster> led = sw.mobs().stream().filter(BotMobs::drives).toList();
        byte[] raw = BotPackets.ranged(new BotPackets.Attack(sw.skill(), 0, option, mv.code(), sw.left(), speed, b.fieldKey(), hits)).getBytes();
        ATTACK.handlePacket(wrap(finish(raw, (int) BotClock.now(), used == null ? 0 : used.slot(), bot.getPosition())), bot.getClient());
        long now = BotClock.now();
        for (BotPackets.Hit h : hits) {
            Monster m = led.stream().filter(l -> l.getObjectId() == h.oid()).findFirst().orElse(null);
            if (m != null && java.util.Arrays.stream(h.damage()).sum() > 0) {
                BotMobs.hit(m, h.hitAction(), java.util.Arrays.stream(h.damage()).max().getAsInt(), BotMobs.push(bot, sw.skill(), wid, sw.left(), m, Bot.rng()), now, h.delayMs());
            }
        }
        b.swingUntil = now + mv.totalMs();
        b.backstep = Bot.rng().nextDouble() < Spacing.of(bot.getJob().getId()).backstepAfterAttack();
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] ranged: {} on {} mob(s), facing {}, {} ms", sw.skill() == 0 ? "basic shot" : "skill " + sw.skill(), sw.mobs().size(), sw.left() ? "left" : "right", mv.totalMs());
    }

    /** One line of one mob: the real physical formula with the stack's attack; Darkness lets only part of the lines land, as in melee. */
    static BotKeydown.Line roll(Character bot, Swing sw, int wid, BotAmmo.Stack used, BotFight.Attacker att, BotTiming.Move mv, List<BotAmmo.Stack> bag) {
        StatEffect fx = sw.fx();
        int watk = BotFightPhys.rangedWatk(bot.getTotalWatk() - BotAmmo.pad(BotAmmo.counted(wid, bag)), BotAmmo.pad(used), 0);
        BotFightPhys.Striker st = new BotFightPhys.Striker(bot.getJob().getId(), bot.getLevel(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalInt(), bot.getTotalLuk(),
                watk, att.step(), att.acc(), wid, used == null ? 0 : used.itemId());
        BotFightPhys.Move move = new BotFightPhys.Move(sw.skill(), mv.code(), true, fx == null ? 100 : fx.getDamage(), 0, 0, 0); // element 0: mob resist not mapped to the client's index
        int critSkill = BotFightPhys.weaponCritSkill(bot.getJob().getId(), BotFight.weaponType(wid), true);
        int critLv = critSkill == 0 ? 0 : bot.getSkillLevel(critSkill);
        BotFightPhys.Crit crit = new BotFightPhys.Crit(critLv, levelInt(critSkill, critLv, "prop"), levelInt(critSkill, critLv, "damage"),
                bot.getBuffedValue(BuffStat.SHARP_EYES) == null ? 0 : bot.getBuffedValue(BuffStat.SHARP_EYES), false, 0, 0);
        boolean dark = bot.hasDisease(Disease.DARKNESS);
        return (mob, line, charge) -> {
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], mob.getLevel() - bot.getLevel());
            BotFightPhys.PhysMob pm = new BotFightPhys.PhysMob(mob.getLevel(), mob.getStats().getPDDamage(), dark ? 0 : BotFight.mob(mob.getId())[0], new int[8]);
            boolean lands = !dark || Bot.rng().nextDouble() < BotEngage.lineChance(true, chance);
            return lands ? BotFightPhys.physLine(st, move, pm, null, crit, line, () -> Bot.rng().nextInt(BotFight.ROLL)).damage() : 0;
        };
    }

    /** The mob blocks of one shot: per line `roll` (Shadow Partner doubles the lines, the clone's lines are a share of the first ones). */
    static List<BotPackets.Hit> hits(Character bot, Swing sw, int wid, BotAmmo.Stack used, BotFight.Attacker att, BotTiming.Move mv, List<BotAmmo.Stack> bag, boolean partner) {
        StatEffect fx = sw.fx();
        int base = lines(fx);
        int total = Math.min(15, partner ? base * 2 : base);
        BotKeydown.Line roll = roll(bot, sw, wid, used, att, mv, bag);
        int mirror = !partner || bot.getBuffEffect(BuffStat.SHADOWPARTNER) == null ? 100
                : sw.skill() == 0 ? bot.getBuffEffect(BuffStat.SHADOWPARTNER).getX() : bot.getBuffEffect(BuffStat.SHADOWPARTNER).getY(); // clone's share: x / y unproven
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : sw.mobs()) {
            int[] damage = new int[total];
            for (int i = 0; i < total; i++) {
                int line = partner ? i % base : i;
                int d = roll.roll(mob, line, 0);
                damage[i] = partner && i >= base ? (damage[i - base] > 0 ? Math.max(1, damage[i - base] * mirror / 100) : 0) : d;
            }
            int n = mob.getStats().hitAnimations();
            int dx = Math.abs(mob.getPosition().x - bot.getPosition().x);
            int delay = Math.min(Short.MAX_VALUE, mv.hitMs() + BALL_LEAD_MS + (int) Math.round(TRAVEL_MS_PER_PX * dx));
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), delay, damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 1)); // frame 0 unconfirmed, stat 1 in all 49 recorded rows
        }
        return hits;
    }
}
