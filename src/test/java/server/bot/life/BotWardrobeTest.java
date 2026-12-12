package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotLook.Offer;
import server.bot.life.BotLook.Taste;
import server.bot.life.BotStyle.Kind;
import server.bot.life.BotStyle.Spender;
import server.bot.life.BotStyle.Theme;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shop read as outfits: sets and colours from item names, the tsv's fixes, and what a set or colour bot ends up wearing. */
class BotWardrobeTest {
    private static final Map<Integer, String> NAMES = Map.ofEntries(
            Map.entry(1002001, "Guan Yu Headpiece"), Map.entry(1052001, "Guan Yu Armor"), Map.entry(1072001, "Guan Yu Shoes"),
            Map.entry(1002002, "Mesoranger Blue Helmet"), Map.entry(1002003, "Mesoranger Red Helmet"), Map.entry(1052002, "Blue Mesoranger"),
            Map.entry(1052003, "Red Mesoranger"), Map.entry(1072002, "Mesoranger Boots"),
            Map.entry(1002004, "Pink Star Beanie"), Map.entry(1042004, "Pink Star Glow"), Map.entry(1102004, "Red Star Cape"),
            Map.entry(1002005, "Transparent Hat"), Map.entry(1042005, "Black Hooded Vest"), Map.entry(1062005, "White Jeans"));

    private static BotWardrobe shop(String tsv) {
        List<Offer> offers = NAMES.keySet().stream().map(id -> new Offer(id, id, 1000, 2)).toList();
        return new BotWardrobe(offers, NAMES::get, BotWardrobe.Rules.parse(List.of(tsv.split("\n"))));
    }

    @Test
    void setsAndColoursComeFromTheNames() {
        BotWardrobe w = shop("# none");
        assertEquals(Set.of(1002001, 1052001, 1072001), w.sets.get("guan yu"));
        assertTrue(w.sets.get("mesoranger").containsAll(Set.of(1002002, 1052003, 1072002)), "colour words left out of the set name");
        assertTrue(w.sets.containsKey("star"));
        assertFalse(w.sets.containsKey("guan"), "the two-word name wins");
        assertEquals("blue", w.colour.get(1052002));
        assertEquals("white", w.colour.get(1062005));
        assertEquals(Set.of(1002005), w.seeThroughHats);
    }

    @Test
    void theFileFixesWhatTheNamesGetWrong() {
        BotWardrobe w = shop("noset\tstar\nset\tguan yu\t1102004\ncolour\tred\t1072001\nskip\t-\t1052002");
        assertFalse(w.sets.containsKey("star"));
        assertTrue(w.sets.get("guan yu").contains(1102004));
        assertEquals("red", w.colour.get(1072001));
        assertFalse(w.sets.get("mesoranger").contains(1052002));
    }

    @Test
    void aSetBotWearsOneColourOfHisSet() {
        BotWardrobe w = shop("noset\tstar");
        for (long seed = 0; seed < 40; seed++) {
            BotWardrobe.Look look = w.look(Kind.SET, seed, 0);
            assertNotNull(look);
            Set<Integer> mine = look.tiers().get(0);
            assertFalse(mine.contains(1052002) && mine.contains(1052003), "one Mesoranger colour: " + mine);
        }
    }

    @Test
    void realShopDressesSetAndColourBotsInMatchingPieces() {
        List<Offer> offers = wzShop();
        BotLook.names = wzNames()::get;
        BotWardrobe w = BotWardrobe.of(offers, BotLook.names);
        assertTrue(w.sets.keySet().containsAll(Set.of("guan yu", "mesoranger", "sf ninja", "maple racing")), w.sets.keySet().toString());
        for (Kind kind : List.of(Kind.SET, Kind.COLOUR)) {
            for (int g = 0; g < 2; g++) {
                for (long seed = 0; seed < 30; seed++) {
                    BotWardrobe.Look look = w.look(kind, seed, g);
                    Set<Integer> worn = dress(offers, new Taste(Spender.FASHION, Theme.CUTE, 1, kind), g, seed);
                    Set<Integer> slots = new HashSet<>();
                    for (int id : worn) {
                        assertTrue(slots.add(id / 10000), kind + " two pieces in one slot: " + worn);
                        assertTrue(BotStyle.suits(id, g), kind + " wrong gender: " + id);
                        assertTrue(look.tiers().stream().anyMatch(t -> t.contains(id)) || w.seeThroughHats.contains(id), kind + " off-look piece " + id);
                    }
                    assertTrue(worn.stream().anyMatch(look.tiers().get(0)::contains), kind + " nothing of his look: " + worn);
                    assertTrue(slots.size() >= 3, kind + " a look, not a hat: " + worn);
                }
            }
        }
    }

    /** The on-sale lines straight from Commodity.img (CashItemFactory needs the database). */
    private static List<Offer> wzShop() {
        List<Offer> offers = new java.util.ArrayList<>();
        for (provider.Data d : provider.DataProviderFactory.getDataProvider(provider.wz.WZFiles.ETC).getData("Commodity.img").getChildren()) {
            int price = provider.DataTool.getIntConvert("Price", d, 0);
            if (provider.DataTool.getIntConvert("OnSale", d, 0) == 1 && price > 0) {
                offers.add(new Offer(provider.DataTool.getIntConvert("SN", d), provider.DataTool.getIntConvert("ItemId", d), price, provider.DataTool.getIntConvert("Gender", d, 2)));
            }
        }
        return offers;
    }

    /** Equip names straight from String.wz (ItemInformationProvider needs the database). */
    private static Map<Integer, String> wzNames() {
        Map<Integer, String> names = new java.util.HashMap<>();
        for (provider.Data cat : provider.DataProviderFactory.getDataProvider(provider.wz.WZFiles.STRING).getData("Eqp.img").getChildByPath("Eqp").getChildren()) {
            for (provider.Data item : cat.getChildren()) {
                String n = provider.DataTool.getString("name", item, null);
                if (n != null && item.getName().matches("\\d+")) {
                    names.put(Integer.parseInt(item.getName()), n);
                }
            }
        }
        return names;
    }

    private static Set<Integer> dress(List<Offer> offers, Taste taste, int gender, long seed) {
        Set<Integer> owned = new HashSet<>();
        int nx = 1_000_000;
        for (int i = 0; i < 40; i++) {
            int sn = BotLook.nextBuy(offers, id -> 0, (a, b) -> true, nx, owned, 120, gender, seed, taste);
            if (sn < 0) {
                break;
            }
            Offer o = offers.stream().filter(x -> x.sn() == sn).findFirst().orElseThrow();
            nx -= o.price();
            owned.add(o.itemId());
        }
        owned.removeIf(id -> id / 1000000 != 1 || id / 10000 == 181 || id / 1000 == 1802);
        return owned;
    }
}
