package server.bot.life;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.UseCashItemHandler;
import server.CashShop.CashItemFactory;
import server.bot.BotActs;
import server.bot.BotPackets;

/** Cash items a trader puts to work on gear: Vicious' Hammer and Scissors of Karma, bought with his spare NX and used through the real UseCashItemHandler. */
public final class BotCashUse {
    public static final int HAMMER = ItemId.VICIOUS_HAMMER;
    public static final int KARMA = 5520000, KARMA_PLATINUM = 5520001;
    /** UseCashItemHandler refuses a second cash item inside this many ms. */
    private static final long COOL_MS = 3000;
    private static final UseCashItemHandler USE_CASH = new UseCashItemHandler(null); // neither item reaches the note service

    private BotCashUse() {
    }

    static boolean sells(int itemId) {
        return itemId == HAMMER || itemId == KARMA;
    }

    /** NX of the cheapest on-sale line of the item, -1 when the Cash Shop does not sell it. */
    public static int price(int itemId) {
        int sn = BotLook.snFor(itemId, Integer.MAX_VALUE);
        return sn < 0 ? -1 : CashItemFactory.getItem(sn).getPrice();
    }

    /** Pieces he can have: held, plus what his spare NX buys (the permit he saves for stays). */
    public static int can(Character c, int itemId) {
        int price = c.getCashShop() == null ? -1 : price(itemId);
        return c.getItemQuantity(itemId, false) + (price > 0 ? BotLook.spare(c) / price : 0);
    }

    /** The handler's 3 s gap since his last cash item has passed. */
    public static boolean ready(Character c) {
        return Server.getInstance().getCurrentTime() - c.getLastUsedCashItem() >= COOL_MS;
    }

    private static Item stock(Character c, int itemId) {
        Item have = c.getInventory(InventoryType.CASH).findById(itemId);
        if (have == null && itemId == KARMA) {
            have = c.getInventory(InventoryType.CASH).findById(KARMA_PLATINUM);
        }
        if (have != null) {
            return have;
        }
        int sn = BotLook.snFor(itemId, BotLook.spare(c));
        return sn < 0 || BotLook.buy(c, sn) == null ? null : c.getInventory(InventoryType.CASH).findById(itemId);
    }

    /** One Vicious' Hammer on an equip in his bag (the handler's packet: three ints, the middle one the slot); true when the equip gained its slot. */
    public static boolean hammer(Character c, Equip e) {
        Item h = ready(c) ? stock(c, HAMMER) : null;
        if (h == null || e.getPosition() <= 0) {
            return false;
        }
        short before = e.getVicious();
        OutPacket o = BotActs.cashItem(h.getPosition(), HAMMER);
        o.writeInt(InventoryType.EQUIP.getType());
        o.writeInt(e.getPosition());
        o.writeInt(0);
        USE_CASH.handlePacket(BotPackets.in(o), c.getClient());
        return e.getVicious() > before;
    }

    /** A cash mastery book (562xxxx) he holds, read through the same handler a player's click reaches; the handler's 3 s gap since his last cash item decides, a refused read tries again next visit. */
    public static void book(Character c, Item book) {
        if (ready(c)) {
            USE_CASH.handlePacket(BotPackets.in(BotActs.cashItem(book.getPosition(), book.getItemId())), c.getClient());
        }
    }

    /** One Scissors of Karma on an item (the handler's packet: inventory type and slot); true when it can now be traded once. */
    public static boolean karma(Character c, Item item) {
        Item s = ready(c) ? stock(c, KARMA) : null;
        if (s == null) {
            return false;
        }
        OutPacket o = BotActs.cashItem(s.getPosition(), s.getItemId());
        o.writeInt(item.getInventoryType().getType());
        o.writeInt(item.getPosition());
        USE_CASH.handlePacket(BotPackets.in(o), c.getClient());
        return !item.isUntradeable();
    }
}
