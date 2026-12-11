/*
 This file is part of the OdinMS Maple Story Server
 Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
 Matthias Butz <matze@odinms.de>
 Jan Christian Meyer <vimes@odinms.de>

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
package net.server.channel.handlers;

import client.Character;
import client.Client;
import client.inventory.Equip;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.inventory.ItemConstants;
import net.AbstractPacketHandler;
import net.packet.InPacket;
import net.packet.Packet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.AuctionHouse;
import server.MTSItemInfo;
import tools.DatabaseConnection;
import tools.PacketCreator;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class MTSHandler extends AbstractPacketHandler {
    private static final Logger log = LoggerFactory.getLogger(MTSHandler.class);

    @Override
    public void handlePacket(InPacket p, Client c) {
        // TODO add karma-to-untradeable flag on sold items here

        if (!c.getPlayer().getCashShop().isOpened()) {
            return;
        }
        if (p.available() > 0) {
            byte op = p.readByte();
            switch (op) {
            case 2: //sell: listings come from open shops
                c.getPlayer().dropMessage(1, "To sell, open a shop or a hired merchant; their items show here.");
                c.enableCSActions();
                c.sendPacket(AuctionHouse.page(c.getPlayer(), 1, 0, 0, null, 0));
                break;
            case 3: //send offer for wanted item
                break;
            case 4: //list wanted item
                p.readInt();
                p.readInt();
                p.readInt();
                p.readShort();
                p.readString();
                break;
            case 5: { //change page
                int tab = p.readInt();
                int type = p.readInt();
                int page = p.readInt();
                c.getPlayer().changePage(page);
                if (tab == 4 && type == 0) {
                    c.sendPacket(getCart(c.getPlayer().getId()));
                } else if (tab == c.getPlayer().getCurrentTab() && type == c.getPlayer().getCurrentType() && c.getPlayer().getSearch() != null) {
                    c.sendPacket(AuctionHouse.page(c.getPlayer(), tab, type, page, c.getPlayer().getSearch(), c.getPlayer().getCurrentCI()));
                } else {
                    c.getPlayer().setSearch(null);
                    c.sendPacket(AuctionHouse.page(c.getPlayer(), tab, type, page, null, 0));
                }
                c.getPlayer().changeTab(tab);
                c.getPlayer().changeType(type);
                c.enableCSActions();
                c.sendPacket(PacketCreator.transferInventory(getTransfer(c.getPlayer().getId())));
                c.sendPacket(PacketCreator.notYetSoldInv(getNotYetSold(c.getPlayer().getId())));
                break;
            }
            case 6: { //search
                int tab = p.readInt();
                int type = p.readInt();
                p.readInt();
                int ci = p.readInt();
                String search = p.readString();
                c.getPlayer().setSearch(search);
                c.getPlayer().changeTab(tab);
                c.getPlayer().changeType(type);
                c.getPlayer().changeCI(ci);
                c.enableCSActions();
                c.sendPacket(PacketCreator.enableActions());
                c.sendPacket(AuctionHouse.page(c.getPlayer(), tab, type, c.getPlayer().getCurrentPage(), search, ci));
                c.sendPacket(PacketCreator.showMTSCash(c.getPlayer()));
                c.sendPacket(PacketCreator.transferInventory(getTransfer(c.getPlayer().getId())));
                c.sendPacket(PacketCreator.notYetSoldInv(getNotYetSold(c.getPlayer().getId())));
                break;
            }
            case 7: { //cancel sale
                int id = p.readInt(); // id of the item
                try (Connection con = DatabaseConnection.getConnection()) {
                    try (PreparedStatement ps = con.prepareStatement("UPDATE mts_items SET transfer = 1 WHERE id = ? AND seller = ?")) {
                        ps.setInt(1, id);
                        ps.setInt(2, c.getPlayer().getId());
                        ps.executeUpdate();
                    }

                    try (PreparedStatement ps = con.prepareStatement("DELETE FROM mts_cart WHERE itemid = ?")) {
                        ps.setInt(1, id);
                        ps.executeUpdate();
                    }
                } catch (SQLException e) {
                    e.printStackTrace();
                }
                c.enableCSActions();
                c.sendPacket(refresh(c));
                c.sendPacket(PacketCreator.notYetSoldInv(getNotYetSold(c.getPlayer().getId())));
                c.sendPacket(PacketCreator.transferInventory(getTransfer(c.getPlayer().getId())));
                break;
            }
            case 8: { // transfer item from transfer inv.
                int id = p.readInt(); // id of the item
                try (Connection con = DatabaseConnection.getConnection()) {
                    try (PreparedStatement ps = con.prepareStatement("SELECT * FROM mts_items WHERE seller = ? AND transfer = 1  AND id= ? ORDER BY id DESC")) {
                        ps.setInt(1, c.getPlayer().getId());
                        ps.setInt(2, id);
                        ResultSet rs = ps.executeQuery();
                        if (rs.next()) {
                            Item i;
                            if (rs.getInt("type") != 1) {
                                Item ii = new Item(rs.getInt("itemid"), (short) 0, (short) rs.getInt("quantity"));
                                ii.setOwner(rs.getString("owner"));
                                ii.setPosition(
                                        c.getPlayer().getInventory(ItemConstants.getInventoryType(rs.getInt("itemid")))
                                                .getNextFreeSlot());
                                i = ii.copy();
                            } else {
                                Equip equip = new Equip(rs.getInt("itemid"), (byte) rs.getInt("position"), -1);
                                equip.setOwner(rs.getString("owner"));
                                equip.setQuantity((short) 1);
                                equip.setAcc((short) rs.getInt("acc"));
                                equip.setAvoid((short) rs.getInt("avoid"));
                                equip.setDex((short) rs.getInt("dex"));
                                equip.setHands((short) rs.getInt("hands"));
                                equip.setHp((short) rs.getInt("hp"));
                                equip.setInt((short) rs.getInt("int"));
                                equip.setJump((short) rs.getInt("jump"));
                                equip.setLuk((short) rs.getInt("luk"));
                                equip.setMatk((short) rs.getInt("matk"));
                                equip.setMdef((short) rs.getInt("mdef"));
                                equip.setMp((short) rs.getInt("mp"));
                                equip.setSpeed((short) rs.getInt("speed"));
                                equip.setStr((short) rs.getInt("str"));
                                equip.setWatk((short) rs.getInt("watk"));
                                equip.setWdef((short) rs.getInt("wdef"));
                                equip.setUpgradeSlots((byte) rs.getInt("upgradeslots"));
                                equip.setLevel((byte) rs.getInt("level"));
                                equip.setItemLevel(rs.getByte("itemlevel"));
                                equip.setItemExp(rs.getInt("itemexp"));
                                equip.setRingId(rs.getInt("ringid"));
                                equip.setVicious((byte) rs.getInt("vicious"));
                                equip.setFlag((short) rs.getInt("flag"));
                                equip.setExpiration(rs.getLong("expiration"));
                                equip.setGiftFrom(rs.getString("giftFrom"));
                                equip.setPosition(
                                        c.getPlayer().getInventory(ItemConstants.getInventoryType(rs.getInt("itemid")))
                                                .getNextFreeSlot());
                                i = equip.copy();
                            }
                            try (PreparedStatement pse = con.prepareStatement(
                                    "DELETE FROM mts_items WHERE id = ? AND seller = ? AND transfer = 1")) {
                                pse.setInt(1, id);
                                pse.setInt(2, c.getPlayer().getId());
                                pse.executeUpdate();
                            }
                            InventoryManipulator.addFromDrop(c, i, false);
                            c.enableCSActions();
                            c.sendPacket(getCart(c.getPlayer().getId()));
                            c.sendPacket(refresh(c));
                            c.sendPacket(PacketCreator.MTSConfirmTransfer(i.getQuantity(), i.getPosition()));
                            c.sendPacket(PacketCreator.transferInventory(getTransfer(c.getPlayer().getId())));
                        }
                    }
                } catch (SQLException e) {
                    log.error("MTS Transfer error", e);
                }
                break;
            }
            case 9: //add to cart: not supported
                p.readInt();
                c.sendPacket(refresh(c));
                c.enableCSActions();
                c.sendPacket(PacketCreator.enableActions());
                break;
            case 10: { //delete from cart
                int id = p.readInt(); // id of the item
                try (Connection con = DatabaseConnection.getConnection()) {
                    try (PreparedStatement ps = con.prepareStatement("DELETE FROM mts_cart WHERE itemid = ? AND cid = ?")) {
                        ps.setInt(1, id);
                        ps.setInt(2, c.getPlayer().getId());
                        ps.executeUpdate();
                    }
                } catch (SQLException e) {
                    e.printStackTrace();
                }
                c.sendPacket(getCart(c.getPlayer().getId()));
                c.enableCSActions();
                c.sendPacket(PacketCreator.transferInventory(getTransfer(c.getPlayer().getId())));
                c.sendPacket(PacketCreator.notYetSoldInv(getNotYetSold(c.getPlayer().getId())));
                break;
            }
            case 12: //put item up for auction
                break;
            case 13: //cancel wanted cart thing
                break;
            case 14: //buy auction item now
                break;
            case 16: { //buy
                int id = p.readInt();
                if (AuctionHouse.buy(c, id)) {
                    c.enableCSActions();
                    c.sendPacket(PacketCreator.MTSConfirmBuy());
                    c.sendPacket(PacketCreator.showMTSCash(c.getPlayer()));
                    c.sendPacket(refresh(c));
                } else {
                    c.sendPacket(PacketCreator.MTSFailBuy());
                }
                break;
            }
            case 17: //buy from cart: not supported
                c.sendPacket(PacketCreator.MTSFailBuy());
                break;
            default:
                log.warn("Unhandled OP (MTS): {}, packet: {}", op, p);
                break;
            }
        } else {
            c.sendPacket(PacketCreator.showMTSCash(c.getPlayer()));
        }
    }

    public List<MTSItemInfo> getNotYetSold(int cid) {
        List<MTSItemInfo> items = new ArrayList<>();
        try (Connection con = DatabaseConnection.getConnection();
                PreparedStatement ps = con.prepareStatement("SELECT * FROM mts_items WHERE seller = ? AND transfer = 0 ORDER BY id DESC")) {
            ps.setInt(1, cid);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                if (rs.getInt("type") != 1) {
                    Item i = new Item(rs.getInt("itemid"), (byte) 0, (short) rs.getInt("quantity"));
                    i.setOwner(rs.getString("owner"));
                    items.add(new MTSItemInfo(i, rs.getInt("price"), rs.getInt("id"), rs.getInt("seller"), rs.getString("sellername"), rs.getString("sell_ends")));
                } else {
                    Equip equip = new Equip(rs.getInt("itemid"), (byte) rs.getInt("position"), -1);
                    equip.setOwner(rs.getString("owner"));
                    equip.setQuantity((short) 1);
                    equip.setAcc((short) rs.getInt("acc"));
                    equip.setAvoid((short) rs.getInt("avoid"));
                    equip.setDex((short) rs.getInt("dex"));
                    equip.setHands((short) rs.getInt("hands"));
                    equip.setHp((short) rs.getInt("hp"));
                    equip.setInt((short) rs.getInt("int"));
                    equip.setJump((short) rs.getInt("jump"));
                    equip.setVicious((short) rs.getInt("vicious"));
                    equip.setLuk((short) rs.getInt("luk"));
                    equip.setMatk((short) rs.getInt("matk"));
                    equip.setMdef((short) rs.getInt("mdef"));
                    equip.setMp((short) rs.getInt("mp"));
                    equip.setSpeed((short) rs.getInt("speed"));
                    equip.setStr((short) rs.getInt("str"));
                    equip.setWatk((short) rs.getInt("watk"));
                    equip.setWdef((short) rs.getInt("wdef"));
                    equip.setUpgradeSlots((byte) rs.getInt("upgradeslots"));
                    equip.setLevel((byte) rs.getInt("level"));
                    equip.setFlag((short) rs.getInt("flag"));
                    equip.setItemLevel(rs.getByte("itemlevel"));
                    equip.setItemExp(rs.getInt("itemexp"));
                    equip.setRingId(rs.getInt("ringid"));
                    equip.setExpiration(rs.getLong("expiration"));
                    equip.setGiftFrom(rs.getString("giftFrom"));
                    items.add(new MTSItemInfo(equip, rs.getInt("price"), rs.getInt("id"), rs.getInt("seller"), rs.getString("sellername"), rs.getString("sell_ends")));
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return items;
    }

    public Packet getCart(int cid) {
        List<MTSItemInfo> items = new ArrayList<>();
        int pages = 0;
        try (Connection con = DatabaseConnection.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement("SELECT * FROM mts_cart WHERE cid = ? ORDER BY id DESC")) {
                ps.setInt(1, cid);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    try (PreparedStatement pse = con.prepareStatement("SELECT * FROM mts_items WHERE id = ?")) {
                        pse.setInt(1, rs.getInt("itemid"));
                        ResultSet rse = pse.executeQuery();
                        if (rse.next()) {
                            if (rse.getInt("type") != 1) {
                                Item i = new Item(rse.getInt("itemid"), (short) 0, (short) rse.getInt("quantity"));
                                i.setOwner(rse.getString("owner"));
                                items.add(new MTSItemInfo(i, rse.getInt("price"), rse.getInt("id"),
                                        rse.getInt("seller"), rse.getString("sellername"), rse.getString("sell_ends")));
                            } else {
                                Equip equip = new Equip(rse.getInt("itemid"), (byte) rse.getInt("position"), -1);
                                equip.setOwner(rse.getString("owner"));
                                equip.setQuantity((short) 1);
                                equip.setAcc((short) rse.getInt("acc"));
                                equip.setAvoid((short) rse.getInt("avoid"));
                                equip.setDex((short) rse.getInt("dex"));
                                equip.setHands((short) rse.getInt("hands"));
                                equip.setHp((short) rse.getInt("hp"));
                                equip.setInt((short) rse.getInt("int"));
                                equip.setJump((short) rse.getInt("jump"));
                                equip.setVicious((short) rse.getInt("vicious"));
                                equip.setLuk((short) rse.getInt("luk"));
                                equip.setMatk((short) rse.getInt("matk"));
                                equip.setMdef((short) rse.getInt("mdef"));
                                equip.setMp((short) rse.getInt("mp"));
                                equip.setSpeed((short) rse.getInt("speed"));
                                equip.setStr((short) rse.getInt("str"));
                                equip.setWatk((short) rse.getInt("watk"));
                                equip.setWdef((short) rse.getInt("wdef"));
                                equip.setUpgradeSlots((byte) rse.getInt("upgradeslots"));
                                equip.setLevel((byte) rse.getInt("level"));
                                equip.setItemLevel(rs.getByte("itemlevel"));
                                equip.setItemExp(rs.getInt("itemexp"));
                                equip.setRingId(rs.getInt("ringid"));
                                equip.setFlag((short) rs.getInt("flag"));
                                equip.setExpiration(rs.getLong("expiration"));
                                equip.setGiftFrom(rs.getString("giftFrom"));
                                items.add(new MTSItemInfo(equip, rse.getInt("price"), rse.getInt("id"),
                                        rse.getInt("seller"), rse.getString("sellername"), rse.getString("sell_ends")));
                            }
                        }
                    }
                }
            }
            try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM mts_cart WHERE cid = ?")) {
                ps.setInt(1, cid);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    pages = rs.getInt(1) / 16;
                    if (rs.getInt(1) % 16 > 0) {
                        pages += 1;
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return PacketCreator.sendMTS(items, 4, 0, 0, pages);
    }

    public List<MTSItemInfo> getTransfer(int cid) {
        List<MTSItemInfo> items = new ArrayList<>();
        try (Connection con = DatabaseConnection.getConnection();
                PreparedStatement ps = con.prepareStatement("SELECT * FROM mts_items WHERE transfer = 1 AND seller = ? ORDER BY id DESC")) {
            ps.setInt(1, cid);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                if (rs.getInt("type") != 1) {
                    Item i = new Item(rs.getInt("itemid"), (short) 0, (short) rs.getInt("quantity"));
                    i.setOwner(rs.getString("owner"));
                    items.add(new MTSItemInfo(i, rs.getInt("price"), rs.getInt("id"), rs.getInt("seller"), rs.getString("sellername"), rs.getString("sell_ends")));
                } else {
                    Equip equip = new Equip(rs.getInt("itemid"), (byte) rs.getInt("position"), -1);
                    equip.setOwner(rs.getString("owner"));
                    equip.setQuantity((short) 1);
                    equip.setAcc((short) rs.getInt("acc"));
                    equip.setAvoid((short) rs.getInt("avoid"));
                    equip.setDex((short) rs.getInt("dex"));
                    equip.setHands((short) rs.getInt("hands"));
                    equip.setHp((short) rs.getInt("hp"));
                    equip.setInt((short) rs.getInt("int"));
                    equip.setJump((short) rs.getInt("jump"));
                    equip.setVicious((short) rs.getInt("vicious"));
                    equip.setLuk((short) rs.getInt("luk"));
                    equip.setMatk((short) rs.getInt("matk"));
                    equip.setMdef((short) rs.getInt("mdef"));
                    equip.setMp((short) rs.getInt("mp"));
                    equip.setSpeed((short) rs.getInt("speed"));
                    equip.setStr((short) rs.getInt("str"));
                    equip.setWatk((short) rs.getInt("watk"));
                    equip.setWdef((short) rs.getInt("wdef"));
                    equip.setUpgradeSlots((byte) rs.getInt("upgradeslots"));
                    equip.setLevel((byte) rs.getInt("level"));
                    equip.setItemLevel(rs.getByte("itemlevel"));
                    equip.setItemExp(rs.getInt("itemexp"));
                    equip.setRingId(rs.getInt("ringid"));
                    equip.setFlag((short) rs.getInt("flag"));
                    equip.setExpiration(rs.getLong("expiration"));
                    equip.setGiftFrom(rs.getString("giftFrom"));
                    items.add(new MTSItemInfo(equip, rs.getInt("price"), rs.getInt("id"), rs.getInt("seller"), rs.getString("sellername"), rs.getString("sell_ends")));
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return items;
    }

    private static Packet refresh(Client c) {
        Character chr = c.getPlayer();
        return AuctionHouse.page(chr, chr.getCurrentTab(), chr.getCurrentType(), chr.getCurrentPage(), chr.getSearch(), chr.getCurrentCI());
    }
}
