package server.bot.fight;

import client.BuffStat;
import client.Disease;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.HealOvertimeHandler;
import net.server.channel.handlers.UseItemHandler;
import server.bot.Bot;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.life.BotChair;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotPotion;
import server.bot.shop.BotShopData;
import server.bot.shop.BotSupply;
import server.StatEffect;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** The potions and cures he drinks, and the client's natural HP and MP recovery. */
public final class BotHeal {
    private static final UseItemHandler USE_ITEM = new UseItemHandler();
    private static final HealOvertimeHandler HEAL = new HealOvertimeHandler();

    private final Bot b;
    private long regenAt;
    private long hpRegenMs;
    private long mpRegenMs;
    private long drinkAt;

    public BotHeal(Bot b) {
        this.b = b;
    }

    /** The client's recovery (v84 TryRecovery): the HP timer only runs while he stands still and is hurt, the MP timer runs in any pose (owner truth: MP ticks every 10 s while walking or hanging on a rope); stunned freezes both. At the interval HEAL_OVER_TIME goes through the real handler. */
    public void regen(MapleMap map, long now) {
        long dt = Math.min(now - regenAt, 200);
        regenAt = now;
        if (b.body == null || b.bot.hasDisease(Disease.STUN)) {
            return;
        }
        boolean still = b.body.phys.state() == BotPhysics.STAND && now >= b.swingUntil;
        java.util.function.IntUnaryOperator lvl = b.bot::getSkillLevel;
        if (still && b.bot.getHp() < b.bot.getCurrentMaxHp()) {
            hpRegenMs += dt;
        }
        if (b.bot.getMp() < b.bot.getCurrentMaxMp()) {
            mpRegenMs += dt;
        }
        int hp = 0;
        int mp = 0;
        if (hpRegenMs >= BotRegen.hpInterval(lvl)) {
            hpRegenMs = 0;
            hp = Math.max(BotRegen.hp(BotRegen.hpBonus(lvl), map.getRecovery()), BotChair.recovery(b.bot));
        }
        if (mpRegenMs >= BotRegen.INTERVAL_MS) {
            mpRegenMs = 0;
            mp = BotRegen.mp(BotRegen.mpBonus(lvl, b.bot.getLevel()), map.getRecovery());
        }
        for (int[] amounts : new int[][]{{hp, 0}, {0, mp}}) { // the client sends its HP and MP timers as separate packets
            if (amounts[0] > 0 || amounts[1] > 0) {
                HEAL.handlePacket(BotPackets.in(BotRegen.packet(Server.getInstance().getCurrentTimestamp(), amounts[0], amounts[1])), b.bot.getClient());
            }
        }
    }

    /** The mobs he fights: the ones on his platform. */
    private static List<Monster> fought(MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformAt(pos);
        List<Monster> out = new ArrayList<>();
        for (Monster m : map.getAllMonsters()) {
            if (here >= 0 && nav.platformAt(m.getPosition()) == here) {
                out.add(m);
            }
        }
        return out;
    }

    /** Drinks by BotPotion's lines (hardest nearby hit, next casts), the potion that fits the gap, through the real item-use handler. */
    public void drink(MapleMap map, Point pos, long now) {
        if (now < drinkAt) {
            return;
        }
        java.util.Set<Disease> ill = BotSupply.curable(b.bot);
        BotSupply.Cure cure = ill.isEmpty() ? null : BotSupply.cure(ill, BotSupply.cures(b.bot));
        if (cure != null) {
            useItem(cure.slot(), cure.itemId());
            drinkAt = now + BotPotion.cooldownMs(Bot.rng());
            return;
        }
        int maxHp = b.bot.getCurrentMaxHp();
        int maxMp = b.bot.getCurrentMaxMp();
        Integer guard = b.bot.getBuffedValue(BuffStat.MAGIC_GUARD);
        // without Magic Guard the hit only moves the HP line between the class floor and his max HP
        boolean hitMatters = guard != null || b.bot.getHp() >= BotPotion.hpLine(b.bot.getJob().getId(), maxHp, 0) && b.bot.getHp() < maxHp;
        int hit = !hitMatters ? 0 : BotPotion.strongestHit(fought(map, pos), b.hurt.defense(false), b.hurt.defense(true), BotHit.standardPdd(b.bot.getJob().getId(), b.bot.getLevel()), b.hurt.body());
        BotPotion.Taken g = guard == null ? new BotPotion.Taken(hit, 0) : BotPotion.guarded(hit, guard, b.bot.getMp());
        boolean needHp = b.bot.getHp() < BotPotion.hpLine(b.bot.getJob().getId(), maxHp, g.hp());
        boolean needMp = b.bot.getMp() < Math.min(maxMp, BotPotion.mpLine(b.castMp, maxMp) + g.mp());
        if (!needHp && !needMp) {
            return;
        }
        Inventory inv = b.bot.getInventory(InventoryType.USE);
        List<BotPotion.Cand> have = new ArrayList<>();
        short limit = inv.getSlotLimit();
        for (short s = 1; s <= limit; s++) {
            Item it = inv.getItem(s);
            StatEffect e = it == null ? null : BotShopData.effect(it.getItemId());
            if (e != null && (e.getHp() > 0 || e.getHpRate() > 0 || e.getMp() > 0 || e.getMpRate() > 0)) {
                have.add(BotPotion.cand(s, e, maxHp, maxMp));
            }
        }
        BotPotion.Cand c = BotPotion.pick(have, needHp, needMp, maxHp - b.bot.getHp(), maxMp - b.bot.getMp());
        if (c == null && now - b.outAt > 60_000) {
            b.outAt = now;
            BotEvents.emit(b.bot, BotEvents.Kind.OUT, needHp ? 0 : 1, 0, 0, 0);
        }
        if (c != null) {
            useItem(c.slot(), inv.getItem(c.slot()).getItemId());
            b.stats.hpPots += c.hp() > 0 ? 1 : 0;
            b.rest.drunk += c.hp() > 0 ? 1 : 0;
            b.stats.mpPots += c.mp() > 0 ? 1 : 0;
            b.shopper.drank(c.hp(), c.mp());
            drinkAt = now + BotPotion.cooldownMs(Bot.rng());
        }
    }

    private void useItem(short slot, int itemId) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeShort(slot);
        o.writeInt(itemId);
        USE_ITEM.handlePacket(BotPackets.in(o), b.bot.getClient());
    }
}
