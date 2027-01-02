package server.bot.fight;

import constants.skills.ChiefBandit;

import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.inventory.Item;
import net.server.channel.handlers.CloseRangeDamageHandler;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.move.BotNav;
import server.bot.shop.BotShopData;
import server.StatEffect;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Close-range attacks: weapon-box swings, melee skills, and the CLOSE_RANGE_ATTACK send path. */
final class BotMelee implements BotAttack {
    static final BotMelee INSTANCE = new BotMelee();
    private static final CloseRangeDamageHandler ATTACK = new CloseRangeDamageHandler();
    private static final java.util.Set<Integer> RUSH = java.util.Set.of(1121006, 1221007, 1321003);
    private static final int ASSASSINATE = 4221001; // a dagger swing (action assassination) whose Skill.wz node has no hit, like Rush

    private BotMelee() {
    }

    /** Best attack from here by expected value (damage per second, MP/HP priced in mesos; see BotFight.pick), or null when nothing is in reach. */
    @Override
    public Swing pick(Bot b, MapleMap map, Point pos, Boolean left) {
        Character bot = b.bot;
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        BotFight.Attacker a = BotFight.attacker(bot, wid, b.attackSpeed(w), BotShopData.mesoPerPoint(bot, BotShopData.Kind.MP), BotShopData.mesoPerPoint(bot, BotShopData.Kind.HP));
        return swing(bot, b.style, pos, BotFight.weapon(wid), a, (box, cap) -> b.target.inBox(map, box, pos, cap), b.style.humanChance(), new java.util.Random(b.planSeed), left, why -> b.note("skill-skip", why));
    }

    /** The attack effect of `sk` when he can throw it now (sealed, MP, HP cost, cooldown), else null; `why` hears the resource that is missing. */
    static StatEffect attackEffect(Character chr, BotStyle style, Skill sk, int weaponId, Consumer<String> why) {
        int lv = chr.getSkillLevel(sk);
        boolean wields = BotRanged.wields(sk.getId(), BotFight.weaponType(weaponId));
        StatEffect e = lv > 0 && wields && !style.excludes(chr, sk.getId()) && BotAran.allows(chr, sk.getId()) && sk.getId() != ChiefBandit.MESO_EXPLOSION // its own pick: it needs mesos on the ground (BotMesoExplosion)
                && (BotFight.melee(sk.getId()) || RUSH.contains(sk.getId()) || sk.getId() == ASSASSINATE) ? sk.getEffect(lv) : null; // Rush has no hit node
        if (e == null || e.getDamage() <= 0 || e.getAttackCount() <= 0 || !e.getStatups().isEmpty() || e.getHp() > 0) {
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

    /** Melee skills reach as far as the weapon swing unless Skill.wz gives a box. */
    static Swing swing(Character chr, BotStyle style, Point pos, int[] wp, BotFight.Attacker a, BiFunction<Rectangle, Integer, List<Monster>> inBox, double human, java.util.Random rnd, Boolean side, Consumer<String> skipNote) {
        List<Swing> swings = new ArrayList<>();
        List<BotFight.Cand> cands = new ArrayList<>();
        List<StatEffect> fx = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        boolean skills = BotGate.can(BotGate.Action.SKILL, chr::hasDisease);
        for (Skill sk : skills ? new ArrayList<>(chr.getSkills().keySet()) : List.<Skill>of()) {
            StatEffect e = attackEffect(chr, style, sk, a.weaponId(), skipped::add);
            if (e != null) {
                fx.add(e);
                ids.add(sk.getId());
            }
        }
        if (!skipped.isEmpty()) {
            skipNote.accept(String.join("; ", skipped));
        }
        for (boolean left : side == null ? new boolean[]{true, false} : new boolean[]{side}) {
            List<Monster> hit = inBox.apply(BotFight.box(pos, left, new Point(wp[1], wp[2]), new Point(wp[3], wp[4])), 1);
            swings.add(new Swing(0, null, hit, left));
            cands.add(BotFight.cand(a, hit, 0, 100, 1, 0, 0));
            for (int i = 0; i < fx.size(); i++) {
                StatEffect e = fx.get(i);
                int[] own = e.getLt() == null ? BotAran.swingBox(ids.get(i)) : null;
                Point lt = e.getLt() != null ? e.getLt() : own != null ? new Point(own[0], own[1]) : new Point(wp[1], wp[2]);
                Point rb = e.getLt() != null ? e.getRb() : own != null ? new Point(own[2], own[3]) : new Point(wp[3], wp[4]);
                hit = inBox.apply(BotFight.box(pos, left, lt, rb), Math.max(1, e.getMobCount()));
                swings.add(new Swing(ids.get(i), e, hit, left));
                int pct = e.getDamage() + (BotAran.triple(ids.get(i)) && !BotAran.chained(chr) ? BotAran.finisherDamage(chr) / e.getAttackCount() : 0); // a Triple Swing also opens the finisher: its hits count with it, unless it is open already
                cands.add(BotFight.cand(a, hit, ids.get(i), pct, e.getAttackCount(), e.getMpCon(), e.getHpCon()));
            }
            BotMesoExplosion.Meso meso = skills ? BotMesoExplosion.meso(chr, style, pos, left, a, inBox, skipNote) : null;
            if (meso != null) {
                swings.add(meso.swing());
                cands.add(meso.cand());
            }
        }
        int pick = BotFight.pick(cands, human, rnd);
        return pick < 0 ? null : swings.get(pick);
    }

    /** Rush's dash to the far edge of its box, kept on his platform. ponytail: dash length UNCONFIRMED (box edge), mobs are not pushed along. */
    private static void rush(Bot b, int ltX, boolean left) {
        BotNav nav = BotNav.of(b.bot.getMap());
        Point at = new Point(b.body.phys.xi(), b.body.phys.yi());
        int k = nav == null ? -1 : nav.platformOf(b.body.phys, at);
        if (k < 0) {
            return;
        }
        BotNav.Plat pl = nav.plats.get(k);
        int x = Math.max(pl.x1() + 10, Math.min(pl.x2() - 10, at.x + (left ? ltX : -ltX)));
        Point to = nav.groundNear(x, at.y, 80);
        if (to != null) {
            b.body.rush(to.x, to.y);
        }
    }

    /** A knuckle swing with the weapon crit skill learned (Critical Punch 15110000, client 0x7873cd): the real physical formula with its crit roll; null otherwise (closed form). */
    static BotKeydown.Line critPunch(Character bot, int skill, int pct, int wid, BotFight.Attacker att, int code) {
        int cs = BotFightPhys.weaponCritSkill(bot.getJob().getId(), BotFight.weaponType(wid), false);
        int cl = cs == 0 ? 0 : bot.getSkillLevel(cs);
        if (cl <= 0) {
            return null;
        }
        BotFightPhys.Striker st = new BotFightPhys.Striker(bot.getJob().getId(), bot.getLevel(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalInt(), bot.getTotalLuk(),
                bot.getTotalWatk(), att.step(), att.acc(), wid, 0);
        BotFightPhys.Move move = new BotFightPhys.Move(skill, code, false, pct, BotAran.levelInt(skill, bot.getSkillLevel(skill), "prop"), 0, 0);
        Integer se = bot.getBuffedValue(BuffStat.SHARP_EYES);
        BotFightPhys.Crit crit = new BotFightPhys.Crit(cl, BotAran.levelInt(cs, cl, "prop"), BotAran.levelInt(cs, cl, "damage"), se == null ? 0 : se, false, 0, 0);
        boolean dark = bot.hasDisease(Disease.DARKNESS);
        return (mob, line, charge) -> {
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], mob.getLevel() - bot.getLevel());
            BotFightPhys.PhysMob pm = new BotFightPhys.PhysMob(mob.getLevel(), mob.getStats().getPDDamage(), dark ? 0 : BotFight.mob(mob.getId())[0], new int[8]);
            boolean lands = !dark || Bot.rng().nextDouble() < BotEngage.lineChance(true, chance);
            return lands ? BotFightPhys.physLine(st, move, pm, null, crit, line, () -> Bot.rng().nextInt(BotFight.ROLL)).damage() : 0;
        };
    }

    /** One swing through the real close-range handler: per line a hit roll against the mob's avoid, else MISS (0). Holds the body for the swing's WZ duration. */
    @Override
    public void send(Bot b, Swing sw) {
        if (BotKeydown.handles(sw.skill())) {
            BotKeydown.send(b, sw, BotKeydown.meleeLine(b, sw));
            return;
        }
        Character bot = b.bot;
        if (!b.can(BotGate.Action.ATTACK) || !BotEngage.swung(BotClock.now(), b.swingUntil)) {
            return;
        }
        BotBuff.dismiss(bot, client.BuffStat.DARKSIGHT); // the client lets no one attack from Dark Sight
        StatEffect fx = sw.fx();
        int lines = fx == null ? 1 : Math.max(1, fx.getAttackCount());
        int pct = fx == null ? 100 : fx.getDamage();
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotFight.Attacker att = BotFight.attacker(bot, wid, speed, 0, 0);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            b.note("skill", "no action data for skill " + sw.skill() + ", using the weapon stance");
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        BotKeydown.Line aran = BotAran.aran(bot.getJob().getId()) ? BotAran.roll(bot, sw.skill(), pct, wid, att, mv.code(), false) : null;
        BotKeydown.Line punch = aran == null ? critPunch(bot, sw.skill(), pct, wid, att, mv.code()) : null;
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : sw.mobs()) {
            int gap = mob.getLevel() - bot.getLevel();
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], gap);
            int pdd = mob.getStats().getPDDamage();
            double mult = BotFight.mult(wid, mv.code(), att.mult());
            int[] damage = new int[lines];
            for (int i = 0; i < lines; i++) {
                damage[i] = aran != null ? aran.roll(mob, i, 0) : punch != null ? punch.roll(mob, i, 0) : Bot.rng().nextDouble() < BotEngage.lineChance(bot.hasDisease(Disease.DARKNESS), chance)
                        ? BotFight.damage(att, mult, gap, pdd, pct, Bot.rng().nextInt(BotFight.ROLL), Bot.rng().nextInt(BotFight.ROLL)) : 0;
            }
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        int option = bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null ? 8 : 0;
        List<Monster> led = sw.mobs().stream().filter(BotMobs::drives).toList(); // a hit that hands him the lead moves nothing yet: his client is not the controller
        ATTACK.handlePacket(BotPackets.in(BotPackets.closeRange(
                new BotPackets.Attack(sw.skill(), 0, option, mv.code(), sw.left(), speed, b.fieldKey(), hits))), bot.getClient());
        long now = BotClock.now();
        for (BotPackets.Hit h : hits) {
            Monster m = led.stream().filter(l -> l.getObjectId() == h.oid()).findFirst().orElse(null);
            if (m != null && java.util.Arrays.stream(h.damage()).sum() > 0) {
                BotMobs.hit(m, h.hitAction(), java.util.Arrays.stream(h.damage()).max().getAsInt(), BotMobs.push(bot, sw.skill(), wid, sw.left(), m, Bot.rng()), now, h.delayMs());
            }
        }
        if (aran != null) {
            BotAran.swung(b, sw.skill(), hits, now);
            Monster first = sw.mobs().isEmpty() ? null : sw.mobs().get(0);
            BotMobDrive d = first == null ? null : BotMobs.drive(first);
            int[][] steps = first == null || d != null && d.airborne() ? null : BotAran.steps(sw.skill(), sw.left(), !first.getStats().isMobile());
            if (steps != null && b.body != null) {
                b.body.dash(steps);
            }
        }
        b.swingUntil = now + mv.totalMs();
        if (b.body != null && fx != null && fx.getLt() != null && RUSH.contains(sw.skill())) {
            rush(b, fx.getLt().x, sw.left());
        }
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] skill: {} on {} mob(s), facing {}, {} ms", sw.skill() == 0 ? "basic attack" : "skill " + sw.skill(), sw.mobs().size(), sw.left() ? "left" : "right", mv.totalMs());
    }

}
