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
        if (BotRegen.hpDue(hpRegenMs, lvl)) {
            hpRegenMs = 0;
            hp = Math.max(BotRegen.hp(BotRegen.hpBonus(lvl), map.getRecovery()), BotChair.recovery(b.bot));
        }
        if (mpRegenMs >= BotRegen.INTERVAL_MS) {
            mpRegenMs = 0;
            mp = BotRegen.mp(BotRegen.mpBonus(lvl, b.bot.getLevel()), map.getRecovery());
        }
        if (hp <= 0 && mp <= 0) {
            return;
        }
        for (int[] amounts : new int[][]{{hp, 0}, {0, mp}}) { // the client sends its HP and MP timers as separate packets
            if (amounts[0] > 0 || amounts[1] > 0) {
                HEAL.handlePacket(BotPackets.in(BotRegen.packet(Server.getInstance().getCurrentTimestamp(), amounts[0], amounts[1])), b.bot.getClient());
            }
        }
    }

    /** The mobs that can hurt him on his platform (alive, not friendly); the others add nothing to strongestHit. */
    List<Monster> fought(MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformAt(pos);
        if (here < 0) {
            return List.of();
        }
        List<Monster> out = null;
        List<Monster> all = b.target.monsters(map);
        for (int i = 0; i < all.size(); i++) {
            Monster m = all.get(i);
            if (m.isAlive() && !m.getStats().isFriendly() && b.target.platAt(i, nav) == here) {
                if (out == null) {
                    out = new ArrayList<>();
                }
                out.add(m);
            }
        }
        return out == null ? List.of() : out;
    }

    /** Casts his Hero's Will (Pirate's Rage) when he has one off cooldown. */
    private boolean herosWill(long now) {
        for (client.Skill sk : new java.util.ArrayList<>(b.bot.getSkills().keySet())) {
            if (server.StatEffect.isHerosWill(sk.getId()) && b.bot.getSkillLevel(sk) > 0 && !b.bot.skillIsCooling(sk.getId())) {
                return b.buff.cast(sk.getId(), now);
            }
        }
        return false;
    }

    /** Drinks by BotPotion's lines (hardest nearby hit, next casts), the potion that fits the gap, through the real item-use handler. */
    public void drink(MapleMap map, Point pos, long now) {
        if (now < drinkAt) {
            return;
        }
        java.util.Set<Disease> ill = b.bot.getDiseasesSize() == 0 ? java.util.Set.of() : BotSupply.curable(b.bot);
        BotSupply.Cure cure = ill.isEmpty() ? null : BotSupply.cure(ill, BotSupply.cures(b.bot));
        if (cure != null) {
            useItem(cure.slot(), cure.itemId());
            drinkAt = now + BotPotion.cooldownMs(Bot.rng());
            return;
        }
        if (b.bot.getDiseasesSize() > 0 && herosWill(now)) { // nothing in the bag cures it (Seduce, Stun): the skill that cures every status
            drinkAt = now + BotPotion.cooldownMs(Bot.rng());
            return;
        }
        int maxHp = b.bot.getCurrentMaxHp();
        int maxMp = b.bot.getCurrentMaxMp();
        int hp = b.bot.getHp();
        int mp = b.bot.getMp();
        if (hp >= maxHp && mp >= maxMp) { // both lines are capped at his max: nothing to drink, Magic Guard or not
            return;
        }
        Integer guard = b.bot.getBuffedValue(BuffStat.MAGIC_GUARD);
        int job = b.bot.getJob().getId();
        boolean hitMatters = guard != null || hp < maxHp;
        List<Monster> threats = hitMatters ? fought(map, pos) : List.of();
        int hit = 0;
        if (!threats.isEmpty()) {
            boolean phys = false; // a defense only matters against an attack above 0
            boolean mag = false;
            for (Monster m : threats) {
                phys |= m.getPADamage() > 0;
                mag |= m.getStats().getMADamage() > 0;
            }
            hit = BotPotion.strongestHit(threats, phys ? b.hurt.defense(false) : 0, mag ? b.hurt.defense(true) : 0, BotHit.standardPdd(job, b.bot.getLevel()), b.hurt.body());
        }
        BotPotion.Taken g = guard == null ? new BotPotion.Taken(hit, 0) : BotPotion.guarded(hit, guard, mp);
        int hpLine = BotPotion.hpLine(job, maxHp, g.hp());
        int mpLine = Math.min(maxMp, Math.max(BotPotion.mpLine(b.castMp, maxMp), maxMp * BotBuff.MP_FLOOR_PCT / 100) + g.mp()); // the MP his buffs wait for (BotBuff): at Alishar MP sat at the next cast's cost, no buff came back and the party died
        boolean needHp = hp < hpLine;
        boolean needMp = mp < mpLine;
        if (!needHp && !needMp) {
            return;
        }
        Inventory inv = b.bot.getInventory(InventoryType.USE);
        List<BotPotion.Cand> have = new ArrayList<>();
        Item[] slots = inv.bySlot();
        for (short s = 1; s < slots.length; s++) {
            Item it = slots[s];
            StatEffect e = it == null ? null : BotShopData.effect(it.getItemId());
            if (e != null && (e.getHp() > 0 || e.getHpRate() > 0 || e.getMp() > 0 || e.getMpRate() > 0)) {
                have.add(BotPotion.cand(s, e, maxHp, maxMp));
            }
        }
        boolean danger = needHp && (hp * 2 < hpLine || hp < 2 * g.hp());
        BotPotion.Cand c = danger ? BotPotion.strongest(have, maxHp - hp) : null;
        c = c != null ? c : BotPotion.pick(have, needHp, needMp, maxHp - hp, maxMp - mp);
        if (!danger && c != null && needHp && needMp && (c.hp() == 0 || c.mp() == 0)) { // low on both with no potion for both: the one he is shorter of against its line, HP when under half of his
            boolean hpFirst = hp * 2 < hpLine || (long) hp * mpLine <= (long) mp * hpLine;
            BotPotion.Cand one = BotPotion.pick(have, hpFirst, !hpFirst, maxHp - hp, maxMp - mp);
            c = one != null ? one : c;
        }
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
            drinkAt = now + BotPotion.cooldownMs(Bot.rng()) / (danger ? 3 : 1); // in danger he mashes the key: one 300 HP potion a second lost to Alishar's 650 every 1.5 s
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
