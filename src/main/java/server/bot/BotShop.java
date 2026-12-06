package server.bot;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.StatEffect;
import server.life.NPC;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Potion run: when HP or MP potions run low, warp to the return town's potion shop, buy, warp back. */
final class BotShop {
    static final int LOW = 20;
    private static final int AMOUNT = 100;
    private static final int RESERVE = 1000;
    private static final int COOLDOWN_MS = 300_000;
    private static final int STEP_MS = 2000;

    enum Kind {HP, MP, MIXED, SCROLL, OTHER}

    record Use(short slot, int qty, Kind kind) {
    }

    private static Character runner;
    private static int phase; // 0 home, 1 warped to town, 2 shopped
    private static long nextAt;
    private static long cooldownUntil;
    private static MapleMap home;
    private static Point homePos;
    private static Shop shop;

    private BotShop() {
    }

    static int count(List<Use> uses, Kind kind) {
        return uses.stream().filter(u -> u.kind() == kind).mapToInt(Use::qty).sum();
    }

    static boolean needed(List<Use> uses) {
        return count(uses, Kind.HP) < LOW || count(uses, Kind.MP) < LOW;
    }

    /** Slots to sell for room, in order: other use items, then scrolls. Anything that restores HP or MP is never sold. */
    static List<Short> sellOrder(List<Use> uses) {
        List<Short> out = new ArrayList<>();
        for (Kind k : new Kind[]{Kind.OTHER, Kind.SCROLL}) {
            uses.stream().filter(u -> u.kind() == k).forEach(u -> out.add(u.slot()));
        }
        return out;
    }

    /** True while the bot is away on a run. */
    static boolean tick(Character bot, Character owner, long now) {
        if (runner != bot) {
            runner = bot;
            phase = 0;
        }
        if (phase == 0) {
            if (now < cooldownUntil || !needed(uses(bot))) {
                return false;
            }
            cooldownUntil = now + COOLDOWN_MS;
            MapleMap town = bot.getMap().getReturnMap();
            NPC npc = potionNpc(town);
            if (npc == null) {
                return false;
            }
            shop = ShopFactory.getInstance().getShopForNPC(npc.getId());
            home = bot.getMap();
            homePos = new Point(bot.getPosition());
            say(bot, owner, "Low on potions, going to town to buy some.");
            warp(bot, town, npc.getPosition());
            phase = 1;
        } else if (now >= nextAt) {
            if (phase == 1) {
                buy(bot, Kind.HP, 2);
                buy(bot, Kind.MP, 1);
            } else {
                warp(bot, home, homePos);
                say(bot, owner, "Back with potions.");
                phase = 0;
                return false;
            }
            phase++;
        } else {
            return true;
        }
        nextAt = now + STEP_MS;
        return true;
    }

    private static void warp(Character bot, MapleMap map, Point pos) {
        bot.changeMap(map, pos);
        bot.setMapTransitionComplete();
    }

    private static void say(Character bot, Character owner, String text) {
        if (bot.getParty() != null) {
            bot.getWorldServer().partyChat(bot.getParty(), text, bot.getName());
        } else {
            owner.dropMessage(5, text);
        }
    }

    private static NPC potionNpc(MapleMap town) {
        for (MapObject o : town.getMapObjects()) {
            if (o.getType() == MapObjectType.NPC && o instanceof NPC npc) {
                Shop s = ShopFactory.getInstance().getShopForNPC(npc.getId());
                if (s != null && s.getItems().stream().anyMatch(i -> i.getPrice() > 0
                        && (kind(i.getItemId()) == Kind.HP || kind(i.getItemId()) == Kind.MP))) {
                    return npc;
                }
            }
        }
        return null;
    }

    /** Item effect, or null for an item without effect data (getItemEffect throws on those). */
    static StatEffect effect(int itemId) {
        try {
            return ItemInformationProvider.getInstance().getItemEffect(itemId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Kind kind(int itemId) {
        if (ItemConstants.getInventoryType(itemId) != InventoryType.USE) {
            return Kind.OTHER;
        }
        if (itemId / 10000 == 204) {
            return Kind.SCROLL;
        }
        StatEffect e = effect(itemId);
        if (e != null) {
            boolean hp = e.getHp() > 0 || e.getHpRate() > 0;
            boolean mp = e.getMp() > 0 || e.getMpRate() > 0;
            if (hp || mp) {
                return hp != mp ? (hp ? Kind.HP : Kind.MP) : Kind.MIXED; // never sold
            }
        }
        return Kind.OTHER;
    }

    static List<Use> uses(Character bot) {
        List<Use> out = new ArrayList<>();
        Inventory inv = bot.getInventory(InventoryType.USE);
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            if (it != null) {
                out.add(new Use(s, it.getQuantity(), kind(it.getItemId())));
            }
        }
        return out;
    }

    private static long restore(StatEffect e, Kind kind, int max) {
        return kind == Kind.HP ? Math.max(e.getHp(), (long) (e.getHpRate() * max / 100)) : Math.max(e.getMp(), (long) (e.getMpRate() * max / 100));
    }

    /** Buys the stock item with the most total healing that `1/share` of the spare mesos pays for, selling use items for room. */
    private static void buy(Character bot, Kind kind, int share) {
        int want = AMOUNT - count(uses(bot), kind);
        int budget = (bot.getMeso() - RESERVE) / share;
        int max = kind == Kind.HP ? bot.getCurrentMaxHp() : bot.getCurrentMaxMp();
        ShopItem best = null;
        int bestQty = 0;
        long bestScore = 0;
        for (ShopItem it : shop.getItems()) {
            if (it.getPrice() <= 0 || kind(it.getItemId()) != kind) {
                continue;
            }
            int qty = Math.min(want, budget / it.getPrice());
            long score = qty * restore(effect(it.getItemId()), kind, max);
            if (score > bestScore) {
                best = it;
                bestQty = qty;
                bestScore = score;
            }
        }
        if (best == null) {
            return;
        }
        List<Short> sell = sellOrder(uses(bot));
        while (!InventoryManipulator.checkSpace(bot.getClient(), best.getItemId(), bestQty, "") && !sell.isEmpty()) {
            short slot = sell.remove(0);
            shop.sell(bot.getClient(), InventoryType.USE, slot, bot.getInventory(InventoryType.USE).getItem(slot).getQuantity());
        }
        shop.buy(bot.getClient(), (short) shop.getItems().indexOf(best), best.getItemId(), (short) bestQty);
    }
}
