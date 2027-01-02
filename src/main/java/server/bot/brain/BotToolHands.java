package server.bot.brain;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import server.ItemInformationProvider;
import server.bot.BotHooks;
import server.bot.BotTalk;
import server.bot.party.BotRecruit;
import server.bot.shop.BotDeal;
import server.bot.shop.BotOrders;
import server.bot.shop.BotTradeParse;

import java.util.List;

/** The real game behind the tools: one bot, one player. */
final class BotToolHands implements BotTools.Hands {
    private final Character bot, who;

    BotToolHands(Character bot, Character who) {
        this.bot = bot;
        this.who = who;
    }

    public boolean sameMap() {
        return who != null && who.getMap() == bot.getMap();
    }

    public boolean busy() {
        return bot.getEventInstance() != null || !BotDeal.free(bot);
    }

    public boolean speakerInParty() {
        return who.getParty() != null;
    }

    public boolean botInParty() {
        return bot.getParty() != null;
    }

    public boolean partyRoom() {
        return bot.getParty() == null || bot.getParty().getMembers().size() < 6;
    }

    public boolean pendingInvite() {
        return who.getParty() != null && InviteCoordinator.hasInvite(InviteType.PARTY, bot.getId());
    }

    public boolean invite() {
        return BotRecruit.send(bot, who);
    }

    public boolean acceptInvite() {
        BotHooks.acceptPartyInvite(bot, who.getParty().getId());
        return bot.getParty() != null;
    }

    public boolean leaveParty() {
        return bot.getEventInstance() == null && bot.leaveParty(); // owner: never out of a party quest
    }

    public boolean addBuddy() {
        if (bot.getBuddylist().containsVisible(who.getId())) {
            return true;
        }
        // the buddy request is the one a real client sends: mode 1 (add) with the player's name
        net.packet.OutPacket add = new net.packet.ByteBufOutPacket();
        add.writeByte(1);
        add.writeString(who.getName());
        add.writeString("Default Group");
        new net.server.channel.handlers.BuddylistModifyHandler().handlePacket(new net.packet.ByteBufInPacket(io.netty.buffer.Unpooled.wrappedBuffer(add.getBytes())), bot.getClient());
        return true;
    }

    private static final List<InventoryType> BAG = List.of(InventoryType.USE, InventoryType.ETC, InventoryType.SETUP, InventoryType.EQUIP);

    public int bagItem(String nameOrId) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (InventoryType type : BAG) {
            Inventory inv = bot.getInventory(type);
            for (short s = 1; s <= inv.getSlotLimit(); s++) {
                Item it = inv.getItem(s);
                if (it != null && (nameOrId.equals(String.valueOf(it.getItemId())) || ii.getName(it.getItemId()).equalsIgnoreCase(nameOrId.strip()))) {
                    return it.getItemId();
                }
            }
        }
        return -1;
    }

    public int have(int itemId) {
        int n = 0;
        for (InventoryType type : BAG) {
            n += bot.getInventory(type).countById(itemId);
        }
        return n;
    }

    public int catalogItem(String name) {
        int bag = bagItem(name);
        if (bag >= 0) {
            return bag;
        }
        for (BotOrders.Order o : BotTradeParse.parse(name, false)) {
            if (!o.target().ids().isEmpty()) {
                return o.target().ids().iterator().next();
            }
        }
        return -1;
    }

    public BotTools.Trade trade() {
        return new BotTools.Trade() {
            private BotTools.Result r(BotDeal.Result d) {
                return new BotTools.Result(d.ok(), d.reason() == null ? "" : d.reason(), d.line() == null ? "" : d.line());
            }

            public BotTools.Result openTrade() {
                return r(BotDeal.openTrade(bot, who, BotTalk.Chan.WORLD));
            }

            public BotTools.Result quote(int item, String variant) {
                return r(BotDeal.quote(bot, who, item, variant));
            }

            public BotTools.Result offer(int item, long mesos) {
                return r(BotDeal.offer(bot, who, item, mesos));
            }

            public BotTools.Result counter(long mesos) {
                return r(BotDeal.counter(bot, who, mesos));
            }

            public BotTools.Result acceptDeal() {
                return r(BotDeal.acceptDeal(bot, who));
            }

            public BotTools.Result decline(String reason) {
                return r(BotDeal.decline(bot, who, reason));
            }

            public BotTools.Result putItem(int item, int qty) {
                return r(BotDeal.putItem(bot, who, item, qty));
            }

            public BotTools.Result putMesos(long mesos) {
                return r(BotDeal.putMesos(bot, who, mesos));
            }

            public BotTools.Result askClarify(String slot) {
                return r(BotDeal.askClarify(bot, who, slot));
            }
        };
    }
}
