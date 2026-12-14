package server.bot.fight;

import net.server.channel.handlers.CloseRangeDamageHandler;
import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.inventory.Item;
import constants.skills.ChiefBandit;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.StatEffect;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static server.bot.fight.BotKeydown.*;

/** Meso Explosion: pile pick, client damage formula, packet and send. */
final class BotMesoExplosion {
    private static final CloseRangeDamageHandler CLOSE = new CloseRangeDamageHandler();
    private static final int MAX_PILES = 15; // the client's damage function reads 15 mask bits (0x7b69c4..0x7b6acf)
    private static final int PILE_HALF = 50; // each pile hits a 100 x 100 box around itself (0x9aac58, push 0x32)

    private BotMesoExplosion() {
    }

    /** A Meso Explosion option for the family's pick: its swing and the candidate to rank it with. */
    record Meso(BotAttack.Swing swing, BotFight.Cand cand) {
    }

    /**
     * Meso Explosion as parseMesoExplosion reads it: the close-range head (47 bytes), then per mob oid, hitAction, foreAction, frame, stat, two positions, a line count byte,
     * the lines and a crc int; then an int (unconfirmed, 0), the pile count, per pile its oid and a byte (unconfirmed, 0), and the hit delay short.
     */
    static OutPacket meso(BotPackets.Attack a, List<Integer> pileOids, int delayMs) {
        OutPacket o = new ByteBufOutPacket();
        o.writeBytes(Arrays.copyOf(BotPackets.closeRange(a).getBytes(), HEAD));
        for (BotPackets.Hit h : a.hits()) {
            o.writeInt(h.oid());
            o.writeByte(h.hitAction());
            o.writeByte(h.foreAction());
            o.writeByte(h.frame());
            o.writeByte(h.stat());
            o.writePos(h.pos());
            o.writePos(h.pos());
            o.writeByte(h.damage().length);
            for (int d : h.damage()) {
                o.writeInt(d);
            }
            o.writeInt(0);
        }
        o.writeInt(0);
        o.writeByte(pileOids.size());
        for (int oid : pileOids) {
            o.writeInt(oid);
            o.writeByte(0);
        }
        o.writeShort(delayMs);
        return o;
    }

    private static final int HEAD = 47;

    // ---- Meso Explosion damage (client 0x7b6941, read from the disassembly, not emulated) ----

    /**
     * One pile's line: trunc(x x 50 x u x ratio), u = 0.5 + r x 5.00000050000005e-8 (r = rnd % 10^7), ratio = meso / (meso + 5250) above 1000, else
     * (0.82 meso + 28) / 5300 (constants 0xb50300, 0xb50310, 0xb48120, 0xb50308). Mob flags +0x1e8 (no damage) and +0x120 (a roll against a char value, damage 1) are not modelled.
     */
    static int mesoLine(int x, int meso, int r) {
        double ratio = meso > 1000 ? meso / (meso + 5250.0) : (meso * 0.82 + 28.0) * 0.00018867924528301886;
        return (int) ((x * 50) * (r * 5.00000050000005e-8 + 0.5) * ratio);
    }

    /** Meso piles the skill takes: in the Skill.wz box (mirrored when facing right), the nearest `attackCount` of them (the client's choice of piles is unconfirmed), lowest meso first (0x9aab6c). */
    static List<MapItem> piles(MapleMap map, Point pos, boolean left, StatEffect fx) {
        Point lt = fx.getLt();
        Point rb = fx.getRb();
        if (lt == null || rb == null) {
            return List.of();
        }
        // edges inclusive (unconfirmed), else a pile at his own feet (rb.x = 0) lies outside
        Rectangle box = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x + 1, rb.y - lt.y + 1) : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x + 1, rb.y - lt.y + 1);
        List<MapItem> out = new ArrayList<>();
        for (MapObject o : map.getMapObjectsInRect(box, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem m && m.getMeso() > 0 && !m.isPickedUp()) {
                out.add(m);
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        List<MapItem> nearest = new ArrayList<>(out.subList(0, Math.min(Math.min(MAX_PILES, Math.max(1, fx.getAttackCount())), out.size())));
        nearest.sort(Comparator.comparingInt(MapItem::getMeso));
        return nearest;
    }

    /** Mobs each pile hits: a mob whose foot point is in the pile's 100 x 100 box (the client tests the mob's body box, 0x68f180: approximated), at most mobCount mobs. */
    private static Map<Monster, List<Integer>> reached(List<MapItem> piles, BiFunction<Rectangle, Integer, List<Monster>> inBox, int mobCount) {
        Map<Monster, List<Integer>> hit = new LinkedHashMap<>();
        for (int i = 0; i < piles.size(); i++) {
            Point p = piles.get(i).getPosition();
            for (Monster m : inBox.apply(new Rectangle(p.x - PILE_HALF, p.y - PILE_HALF, 2 * PILE_HALF, 2 * PILE_HALF), mobCount)) {
                if (hit.containsKey(m) || hit.size() < mobCount) {
                    hit.computeIfAbsent(m, k -> new ArrayList<>()).add(i);
                }
            }
        }
        return hit;
    }

    /** Meso Explosion from `pos`, or null when it is not learned, not payable or no pile has a mob next to it. */
    static Meso meso(Character chr, BotStyle style, Point pos, boolean left, BotFight.Attacker a, BiFunction<Rectangle, Integer, List<Monster>> inBox, Consumer<String> why) {
        int lv = chr.getSkillLevel(ChiefBandit.MESO_EXPLOSION);
        Skill sk = client.SkillFactory.getSkill(ChiefBandit.MESO_EXPLOSION);
        StatEffect fx = lv > 0 && sk != null && !style.excludes(chr, ChiefBandit.MESO_EXPLOSION) ? sk.getEffect(lv) : null;
        if (fx == null || fx.getX() <= 0) {
            return null;
        }
        String no = chr.hasDisease(Disease.SEAL) ? "sealed" : chr.skillIsCooling(ChiefBandit.MESO_EXPLOSION) ? "cooling down"
                : chr.getMp() < fx.getMpCon() ? "no MP (need " + fx.getMpCon() + ", have " + chr.getMp() + ")" : null;
        if (no != null) {
            why.accept("skill " + ChiefBandit.MESO_EXPLOSION + " skipped: " + no);
            return null;
        }
        List<MapItem> piles = piles(chr.getMap(), pos, left, fx);
        Map<Monster, List<Integer>> reached = reached(piles, inBox, Math.min(MAX_PILES, Math.max(1, fx.getMobCount())));
        if (reached.isEmpty()) {
            return null;
        }
        double dmg = 0;
        for (Map.Entry<Monster, List<Integer>> e : reached.entrySet()) {
            double sum = 0;
            for (int i : e.getValue()) {
                sum += mesoLine(fx.getX(), piles.get(i).getMeso(), 5_000_000);
            }
            dmg += Math.min(sum, e.getKey().getHp());
        }
        BotTiming.Move mv = BotTiming.move(ChiefBandit.MESO_EXPLOSION, a.weaponId(), a.level(), a.speed(), false, 0);
        BotAttack.Swing sw = new BotAttack.Swing(ChiefBandit.MESO_EXPLOSION, fx, new ArrayList<>(reached.keySet()), left);
        return new Meso(sw, new BotFight.Cand(dmg, Math.max(1, mv.totalMs()), fx.getMpCon() * a.mesoPerMp(), 0.5 / 1.5 / Math.sqrt(3))); // noise: U(0.5, 1) relative std dev
    }

    static final int STACK = 50_000; // MesoDropHandler: the most mesos one drop takes

    /**
     * Boss prep: a boss stands where a pile at his feet reaches it, fewer piles lie there than one explosion takes, and his mesos past his restock
     * reserve (BotPlan.reserve) pay a full stack: he drops one instead of swinging. Without the mesos he fights on and explodes what lies there.
     */
    static boolean prep(Bot b, BotAttack.Swing sw) {
        Character chr = b.bot;
        int lv = chr.getSkillLevel(ChiefBandit.MESO_EXPLOSION);
        if (lv <= 0 || b.style.excludes(chr, ChiefBandit.MESO_EXPLOSION) || chr.getMeso() - server.bot.shop.BotPlan.reserve(chr) < STACK) {
            return false;
        }
        Point pos = chr.getPosition();
        if (sw.mobs().stream().noneMatch(m -> m.isBoss() && Math.abs(m.getPosition().x - pos.x) <= PILE_HALF && Math.abs(m.getPosition().y - pos.y) <= PILE_HALF)) {
            return false;
        }
        StatEffect fx = client.SkillFactory.getSkill(ChiefBandit.MESO_EXPLOSION).getEffect(lv);
        if (piles(chr.getMap(), pos, sw.left(), fx).size() >= Math.min(MAX_PILES, Math.max(1, fx.getAttackCount()))) {
            return false;
        }
        new net.server.channel.handlers.MesoDropHandler().handlePacket(BotPackets.in(server.bot.BotActs.mesoDrop((int) BotClock.now(), STACK)), chr.getClient());
        return true;
    }

    /** Meso Explosion: one close-range packet listing the piles (they vanish through removeExplodedMesos) and per mob one line per pile that reaches it. */
    static void sendMeso(Bot b, BotAttack.Swing sw) {
        Character bot = b.bot;
        StatEffect fx = sw.fx();
        List<MapItem> piles = piles(bot.getMap(), bot.getPosition(), sw.left(), fx);
        Map<Monster, List<Integer>> reached = reached(piles, (box, cap) -> sw.mobs().stream().filter(m -> m.isAlive() && box.contains(m.getPosition())).limit(cap).toList(),
                Math.min(MAX_PILES, Math.max(1, fx.getMobCount())));
        if (reached.isEmpty()) {
            return;
        }
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Map.Entry<Monster, List<Integer>> e : reached.entrySet()) {
            Monster mob = e.getKey();
            int[] damage = e.getValue().stream().mapToInt(i -> mesoLine(fx.getX(), piles.get(i).getMeso(), Bot.rng().nextInt(BotFight.ROLL))).toArray();
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        BotPackets.Attack a = new BotPackets.Attack(sw.skill(), 0, bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null ? 8 : 0, mv.code(), sw.left(), speed, b.fieldKey(), hits);
        CLOSE.handlePacket(BotPackets.in(meso(a, piles.stream().map(MapItem::getObjectId).toList(), mv.hitMs())), bot.getClient());
        long now = BotClock.now();
        b.swingUntil = now + mv.totalMs();
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] skill: Meso Explosion on {} mob(s), {} pile(s), {} ms", hits.size(), piles.size(), mv.totalMs());
    }
}
