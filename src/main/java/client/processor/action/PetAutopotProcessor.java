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
import server.TimerManager;
import tools.PacketCreator;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The pet drinks one potion, waits, and drinks another only if HP/MP is still under the player's line. */
public class PetAutopotProcessor {
    static final long NEXT_POTION_MS = 1200; // a bit under the 1.5 s of invincibility after a hit

    private record Drink(int chrId, int itemId) {
    }

    private static final Set<Drink> waiting = ConcurrentHashMap.newKeySet();

    /** The client asks once, at the hit or cast that took HP/MP under the line set in its options. It never sends that line, so it is learned from the HP/MP at each request. */
    public static void clientRequest(Client c, short slot, int itemId) {
        Character chr = c.getPlayer();
        StatEffect stat = ItemInformationProvider.getInstance().getItemEffect(itemId);
        boolean raisesHp = stat != null && (stat.getHp() > 0 || stat.getHpRate() > 0.0);
        boolean raisesMp = stat != null && (stat.getMp() > 0 || stat.getMpRate() > 0.0);
        if (!raisesHp && !raisesMp || waiting.contains(new Drink(chr.getId(), itemId))) {
            c.sendPacket(PacketCreator.enableActions());
            return;
        }

        boolean forHp = raisesHp && (!raisesMp || ratio(chr, true) <= ratio(chr, false));
        if (forHp) {
            chr.setAutopotHpAlert(Math.max(ratio(chr, true), 0.95f * chr.getAutopotHpAlert()));
        } else {
            chr.setAutopotMpAlert(Math.max(ratio(chr, false), 0.95f * chr.getAutopotMpAlert()));
        }
        runAutopotAction(c, slot, itemId, forHp);
    }

    /** @return whether a potion was drunk */
    public static boolean runAutopotAction(Client c, short slot, int itemId, boolean forHp) {
        Character chr = c.getPlayer();
        Drink drink = new Drink(chr.getId(), itemId);
        if (!chr.isAlive() || !waiting.add(drink)) {
            c.sendPacket(PacketCreator.enableActions());
            return false;
        }

        boolean drank = false;
        try {
            drank = drinkOne(c, chr, slot, itemId);
        } finally {
            if (drank) {
                TimerManager.getInstance().schedule(() -> drinkAgain(c, drink, forHp), NEXT_POTION_MS);
            } else {
                waiting.remove(drink);
            }
        }
        return drank;
    }

    private static void drinkAgain(Client c, Drink drink, boolean forHp) {
        waiting.remove(drink);
        Character chr = c.getPlayer();
        if (chr == null || chr.getId() != drink.chrId() || chr.isAwayFromWorld() || !chr.isAlive()) {
            return;
        }
        if (ratio(chr, forHp) < (forHp ? chr.getAutopotHpAlert() : chr.getAutopotMpAlert())) {
            Item next = chr.getInventory(InventoryType.USE).findById(drink.itemId());
            if (next != null) {
                runAutopotAction(c, next.getPosition(), drink.itemId(), forHp);
            }
        }
    }

    private static boolean drinkOne(Client c, Character chr, short slot, int itemId) {
        Inventory useInv = chr.getInventory(InventoryType.USE);
        useInv.lockInventory();
        try {
            Item toUse = useInv.getItem(slot);
            if (toUse == null || toUse.getItemId() != itemId || toUse.getQuantity() <= 0) {
                c.sendPacket(PacketCreator.enableActions());
                return false;
            }
            InventoryManipulator.removeFromSlot(c, InventoryType.USE, slot, (short) 1, false);
        } finally {
            useInv.unlockInventory();
        }

        ItemInformationProvider.getInstance().getItemEffect(itemId).applyTo(chr);
        c.sendPacket(PacketCreator.enableActions());
        return true;
    }

    private static float ratio(Character chr, boolean hp) {
        return hp ? (float) chr.getHp() / chr.getCurrentMaxHp() : (float) chr.getMp() / chr.getCurrentMaxMp();
    }
}
