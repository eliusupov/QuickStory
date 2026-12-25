/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
		       Matthias Butz <matze@odinms.de>
		       Jan Christian Meyer <vimes@odinms.de>

    Copyleft (L) 2016 - 2019 RonanLana (HeavenMS)

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.
    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.
    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package client.processor.action;

import client.Character;
import client.Client;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import server.ItemInformationProvider;
import server.StatEffect;
import server.bot.BotClock;
import tools.PacketCreator;

/** The pet drinks until HP/MP is back over the player's line, and not one potion more. */
public class PetAutopotProcessor {
    private static final int STEP = 5; // the client's HP/MP warning slider moves in 5% steps, and it asks when HP/MP drops under it
    private static final int FIRST_LINE = 30;
    private static final long SAME_HIT_MS = 1000; // the client's request for a hit the server already answered

    /** The line in % of max HP or MP. The client never sends it, so it is learned from its requests; 0 = it never asked. */
    public static final class Line {
        private int percent;
        private long drankAt;
    }

    /** The client asks once, at the hit or cast that took HP/MP under the line. */
    public static void clientRequest(Client c, short slot, int itemId) {
        Character chr = c.getPlayer();
        StatEffect stat = ItemInformationProvider.getInstance().getItemEffect(itemId);
        boolean raisesHp = stat != null && (stat.getHp() > 0 || stat.getHpRate() > 0.0);
        boolean raisesMp = stat != null && (stat.getMp() > 0 || stat.getMpRate() > 0.0);
        Item item = chr.getInventory(InventoryType.USE).getItem(slot);
        if (chr.isAlive() && (raisesHp || raisesMp) && item != null && item.getItemId() == itemId) {
            boolean hp = raisesHp && (!raisesMp || percent(chr, true) <= percent(chr, false));
            Line line = chr.getAutopotLine(hp);
            if (BotClock.now() - line.drankAt >= SAME_HIT_MS) {
                int atLeast = (percent(chr, hp) / STEP + 1) * STEP;
                line.percent = Math.max(line.percent, line.percent == 0 ? Math.max(FIRST_LINE, atLeast) : Math.min(atLeast, line.percent + STEP));
                if (percent(chr, hp) >= line.percent) {
                    drinkOne(c, chr, itemId, hp);
                }
            }
            fill(c, itemId, hp);
        }
        c.sendPacket(PacketCreator.enableActions());
    }

    /** Drinks at once until the line is reached or the potions run out; nothing before the client's first request. */
    public static void fill(Client c, int itemId, boolean hp) {
        Character chr = c.getPlayer();
        while (chr.isAlive() && percent(chr, hp) < chr.getAutopotLine(hp).percent) {
            int before = hp ? chr.getHp() : chr.getMp();
            if (!drinkOne(c, chr, itemId, hp) || (hp ? chr.getHp() : chr.getMp()) <= before) {
                return;
            }
        }
    }

    private static boolean drinkOne(Client c, Character chr, int itemId, boolean hp) {
        Inventory useInv = chr.getInventory(InventoryType.USE);
        useInv.lockInventory();
        try {
            Item toUse = useInv.findById(itemId);
            if (toUse == null || toUse.getQuantity() <= 0) {
                return false;
            }
            InventoryManipulator.removeFromSlot(c, InventoryType.USE, toUse.getPosition(), (short) 1, false);
        } finally {
            useInv.unlockInventory();
        }
        chr.getAutopotLine(hp).drankAt = BotClock.now();
        ItemInformationProvider.getInstance().getItemEffect(itemId).applyTo(chr);
        return true;
    }

    private static int percent(Character chr, boolean hp) {
        return hp ? chr.getHp() * 100 / chr.getCurrentMaxHp() : chr.getMp() * 100 / Math.max(1, chr.getCurrentMaxMp());
    }
}
