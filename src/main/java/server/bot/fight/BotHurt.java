package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.ChangeMapHandler;
import net.server.channel.handlers.TakeDamageHandler;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.BotStats;
import server.bot.life.BotLook;
import server.bot.life.BotWorld;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Damage he takes: mob touches and attacks, hazards, the invincibility window, death and respawn. */
public final class BotHurt {
    private final java.util.ArrayDeque<Integer> lastHits = new java.util.ArrayDeque<>(); // the damage of his last hits, for the note his death leaves
    private static final int INVINCIBLE_MS = 1500; // SetDamaged 0x9973cc: push 0x5dc after a hit with damage, -0x5dc after a miss
    private static final int DEATH_MS = 2000; // he lies this long before pressing OK on the death dialog
    private static final TakeDamageHandler HURT = new TakeDamageHandler();
    private static final ChangeMapHandler CHANGE_MAP = new ChangeMapHandler();

    private final Bot b;
    int hitByOid;
    long hitAt;
    private int lastHitBy;
    public long invincibleUntil;
    public long knockedAt;
    private int hazardX, hazardY;
    public long deadAt;
    public final Queue<Swipe> swipes = new ConcurrentLinkedQueue<>();

    public record Swipe(long due, Monster mob, int attack) {
    }

    public BotHurt(Bot b) {
        this.b = b;
    }

    /** Dead: report it once, then press OK on the death dialog after DEATH_MS. */
    public void dead(long now) {
        if (deadAt == 0) {
            deadAt = now;
            b.note("death", "by mob " + lastHitBy + " at " + b.bot.getPosition().x + "," + b.bot.getPosition().y + ", mp " + b.bot.getMp() + "/" + b.bot.getCurrentMaxMp() + ", max hp " + b.bot.getCurrentMaxHp() + ", ill " + b.bot.getDiseasesSize() + ", last hits " + lastHits);
            BotEvents.emit(b.bot, BotEvents.Kind.DEATH, lastHitBy, b.bot.getCurrentMaxHp(), BotStats.pots(b.bot) >> 16, BotStats.pots(b.bot) & 0xffff);
            BotMobs.releaseAll(b.bot);
            b.solo.died(now);
            Character lead = b.leader();
            if (lead != null) {
                lead.dropMessage(5, "Your bot died.");
            }
        } else if (now - deadAt >= DEATH_MS) {
            respawn();
        }
    }

    /** The death dialog's OK: the client asks to change map to the return map and the server revives him there (EXP loss and buffs are the server's). */
    private void respawn() {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(1);
        o.writeInt(b.bot.getMap().getReturnMapId());
        o.writeString("");
        o.writeByte(0);
        o.writeByte(b.bot.getEventInstance() != null && BotLook.wheel(b.bot) ? 1 : 0); // owner: he never leaves a party quest, and a death's OK does; the Wheel of Fortune revives him where he lies
        o.writeByte(0);
        b.via = BotEvents.Via.DEATH.ordinal();
        CHANGE_MAP.handlePacket(BotPackets.in(o), b.bot.getClient());
        b.bot.setMapTransitionComplete();
        deadAt = 0;
        invincibleUntil = 0;
        swipes.clear();
        BotWorld.respawned(b.bot.getId());
        Character lead = b.leader();
        if (lead != null) {
            b.follow.followMapChange(lead);
        }
    }

    /** Fall landing and Map.wz obstacles, as TAKE_DAMAGE -3 through the real handler; one hit per invincibility window. */
    public void hazards(MapleMap map, long now) {
        if (b.body == null) {
            return;
        }
        int fallMs = b.body.phys.takeFallMs(), prevX = hazardX, prevY = hazardY;
        hazardX = b.body.phys.xi();
        hazardY = b.body.phys.yi();
        if (!vulnerable(now, invincibleUntil)) {
            return;
        }
        BotHazard.Hit h = BotHazard.fallFree(map.getId()) ? null : BotHazard.fall(fallMs, b.body.phys.facingRight());
        if (h == null) {
            h = BotHazard.trap(BotHazard.obstacles(map.getId()), hazardX, hazardY, prevX, prevY, b.bot.getHp(), now, Bot.rng());
        }
        if (h == null) {
            return;
        }
        HURT.handlePacket(BotPackets.in(BotHazard.packet(Server.getInstance().getCurrentTimestamp(), h.damage(), h.data())), b.bot.getClient());
        invincibleUntil = now + BotHazard.INVINCIBLE_MS;
        if (b.body.knocked(h.vx(), h.vy())) {
            knockedAt = now;
        }
    }

    static boolean vulnerable(long now, long invincibleUntil) {
        return now >= invincibleUntil;
    }

    /** Mob body or mob attack overlapping him, like the client's check; at most one hit per invincibility window. */
    public void touch(MapleMap map, Point pos, long now) {
        if (b.bot.getBuffedValue(BuffStat.DARKSIGHT) != null) { // Dark Sight: no mob sees him, its body or its attacks
            swipes.clear();
            return;
        }
        BotHit.Hit hit = null;
        Monster by = null;
        for (java.util.Iterator<Swipe> it = swipes.iterator(); it.hasNext(); ) {
            Swipe s = it.next();
            if (s.due() <= now) {
                it.remove();
                if (hit == null && vulnerable(now, invincibleUntil) && (hit = BotHit.attacking(s.mob(), s.attack(), pos.x, pos.y)) != null) {
                    by = s.mob();
                }
            }
        }
        if (hit == null && vulnerable(now, invincibleUntil)) {
            for (Monster m : b.target.monsters(map)) {
                if ((hit = BotHit.touching(m, pos.x, pos.y)) != null) {
                    by = m;
                    break;
                }
            }
        }
        if (hit == null) {
            return;
        }
        int job = b.bot.getJob().getId();
        boolean miss = BotHit.dodged(by.getId(), avoid(), by.getLevel(), b.bot.getLevel(), job, hit.magic(), Bot.rng());
        int damage = miss ? 0 : hit.damage(defense(hit.magic()), BotHit.standardPdd(job, b.bot.getLevel()), by.getLevel(), body(), Bot.rng());
        boolean knockedLeft = hit.direction() == 1;
        OutPacket p = hit.attack() < 0 ? BotPackets.touch(damage, by.getId(), by.getObjectId(), knockedLeft)
                : BotPackets.mobAttack(hit.attack(), damage, by.getId(), by.getObjectId(), knockedLeft);
        HURT.handlePacket(BotPackets.in(p), b.bot.getClient());
        lastHitBy = by.getId();
        lastHits.addLast(damage);
        if (lastHits.size() > 8) {
            lastHits.removeFirst();
        }
        hitByOid = by.getObjectId();
        hitAt = BotClock.now();
        if (!miss) {
            b.stats.taken += damage;
            b.rest.winTaken += damage;
            if (damage * 10L >= b.bot.getCurrentMaxHp() * 3L) {
                BotEvents.emit(b.bot, BotEvents.Kind.BIG_HIT, by.getId(), damage, (int) (damage * 100L / b.bot.getCurrentMaxHp()), 0);
            }
        }
        invincibleUntil = now + INVINCIBLE_MS; // SetDamaged 0x9973a4: a miss opens the same 1500 ms window (counter -1500, counts up to 0)
        if (miss) {
            return;
        }
        if (b.body != null && !standsFirm()) {
            int v = knockPxS();
            if (b.body.knocked(knockedLeft ? -v : v, -v)) {
                knockedAt = now;
            }
        }
    }

    /** A hit's knockback speed, sideways and up (SetDamaged 0x996b49). */
    int knockPxS() {
        return b.bot.getBuffedValue(BuffStat.POWERGUARD) != null ? 200 : 270;
    }

    /** Power Stance: SetDamaged 0x996d2f rolls rand % 100 against the stance percent; below it he takes the damage without the knockback. */
    private boolean standsFirm() {
        Integer stance = b.bot.getBuffedValue(BuffStat.STANCE);
        return stance != null && Bot.rng().nextInt(100) < Math.min(100, stance);
    }

    BotHit.Body body() {
        return new BotHit.Body(b.bot.getLevel(), b.bot.getJob().getId(), b.bot.getTotalStr(), b.bot.getTotalDex(), b.bot.getTotalInt(), b.bot.getTotalLuk());
    }

    /** Class base avoid (BotFight.baseAvoid, v84 client) + worn avoid + AVOID buff. */
    private double avoid() {
        double sum = BotFight.baseAvoid(b.bot.getJob().getId(), b.bot.getTotalDex(), b.bot.getTotalLuk()) + buff(BuffStat.AVOID);
        for (Item it : b.bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += e.getAvoid();
            }
        }
        return sum;
    }

    /** Worn weapon / magic defense plus the WDEF / MDEF buff (Iron Body etc.). Power Guard, Magic Guard etc. are applied by TakeDamageHandler. */
    int defense(boolean magic) {
        int sum = buff(magic ? BuffStat.MDEF : BuffStat.WDEF);
        for (Item it : b.bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += magic ? e.getMdef() : e.getWdef();
            }
        }
        return sum;
    }

    private int buff(BuffStat stat) {
        Integer v = b.bot.getBuffedValue(stat);
        return v == null ? 0 : v;
    }
}
