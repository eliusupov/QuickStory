package server.bot.life;

import java.util.Random;

/** A bot's taste: one coordinated look (cash pieces, hair colour, lens colour, skin) and how much of his NX goes to it. Curated from the on-sale v84 Commodity lines. */
final class BotStyle {
    // behaviour, not game data: v84 hair colour digit (id % 10), lens digit ((id / 100) % 10), skin id
    static final int BLACK = 0, RED = 1, ORANGE = 2, BLONDE = 3, GREEN = 4, BLUE = 5, PURPLE = 6, BROWN = 7;
    static final int L_BLACK = 0, L_BLUE = 1, L_RED = 2, L_GREEN = 3, L_HAZEL = 4, L_SAPPHIRE = 5, L_VIOLET = 6;
    static final int S_LIGHT = 0, S_TAN = 1, S_DARK = 2, S_PALE = 3;

    /** Who he spends on first: his pet, a store, or his look. */
    enum Spender { PET, TRADER, FASHION }

    /** A look: the cash equips it may use (slot = id / 10000, gender from the id), then hair, lens and skin choices. */
    enum Theme {
        CUTE(new int[]{
                1003050, 1002885, 1001031, 1002978, 1002969, 1002738, 1002722, 1002727, 1002710, 1002845, 1002887, 1002355, 1002534, 1002849,
                1051122, 1050141, 1051164, 1052053, 1052077, 1051160, 1052200,
                1042187, 1042163, 1042145, 1041131, 1042125,
                1061135, 1062110, 1062111, 1061128,
                1072189, 1071007, 1072186, 1072257, 1072259, 1072394, 1071013, 1072337,
                1081003, 1082229, 1082169, 1082156,
                1102112, 1102093, 1102060, 1102069, 1102092, 1102186,
                1012028, 1012063, 1012083, 1022055, 1021000, 1032074, 1032053,
                1702017, 1702013, 1702020, 1702103, 1702162,
                1112105, 1112206, 1112216},
                new int[]{BLONDE, ORANGE, BROWN}, new int[]{L_BLUE, L_SAPPHIRE, L_HAZEL}, new int[]{S_LIGHT, S_PALE}),
        DARK(new int[]{
                1001048, 1001049, 1002496, 1002566, 1002389, 1003022, 1002820, 1001032, 1002259, 1002576,
                1051163, 1052079, 1052089, 1051167, 1051125, 1050079, 1051040,
                1042087, 1042088, 1042166, 1042062, 1042082, 1040101,
                1062043, 1062063, 1062058, 1062059, 1062035, 1062104, 1061132,
                1071021, 1072111, 1070003, 1072374, 1071014,
                1082227, 1082251, 1082079, 1081004,
                1102150, 1102066, 1102063, 1102006, 1102058, 1102108, 1102098, 1102075,
                1012030, 1012134, 1012051, 1022062, 1022024, 1022004, 1022046, 1032036,
                1702146, 1702147, 1702229, 1702180, 1702021, 1702213,
                1112107, 1112208},
                new int[]{BLACK, PURPLE, BLACK}, new int[]{L_RED, L_BLACK, L_VIOLET}, new int[]{S_PALE}),
        SCHOOL(new int[]{
                1000004, 1002376, 1001013, 1002521, 1002913, 1002887, 1003072,
                1051099, 1050152, 1051180,
                1040027, 1041104, 1040123, 1042131, 1042147, 1041001, 1041009, 1042151, 1042183, 1042164,
                1060096, 1060112, 1061001, 1061007, 1061126, 1062033, 1062057,
                1072200, 1072010, 1072388, 1071001, 1072392,
                1082171, 1082170,
                1102070, 1102073, 1102072, 1102169,
                1022044, 1022037, 1022050, 1022063, 1022030, 1012062, 1032029,
                1702087, 1702098, 1702050, 1702066,
                1112124, 1112125, 1112233, 1112234},
                new int[]{BLACK, BROWN}, new int[]{L_BLACK, L_HAZEL}, new int[]{S_LIGHT}),
        STREET(new int[]{
                1002260, 1002261, 1002262, 1002263, 1002230, 1002650, 1002608, 1002747, 1002922, 1002560, 1002713, 1002590, 1002784,
                1052043, 1052050, 1052051, 1051147, 1050146, 1051170,
                1042146, 1042160, 1042182, 1042177, 1042099, 1042138, 1042158, 1042117, 1042051, 1042049, 1042168, 1042106,
                1062023, 1062038, 1062015, 1062060, 1062100, 1062101, 1062071, 1062040, 1061134, 1062003,
                1072329, 1072371, 1071026, 1070016, 1072347, 1072395, 1072334, 1072057, 1072058, 1072246,
                1082231, 1082171, 1082249,
                1102185, 1102164, 1102072,
                1022071, 1022069, 1022072, 1022070, 1022059, 1022015, 1022102, 1032063, 1032051, 1012085, 1012096,
                1702056, 1702057, 1702042, 1702050, 1702165,
                1112104, 1112117, 1112227},
                new int[]{BLACK, BROWN, BLONDE, BLUE}, new int[]{L_BLACK, L_HAZEL, L_BLUE}, new int[]{S_LIGHT, S_TAN, S_DARK}),
        ROYAL(new int[]{
                1001017, 1001043, 1001024, 1003057, 1002752, 1002960, 1002367, 1002575, 1002265, 1002337, 1002310, 1000013,
                1051149, 1051154, 1051155, 1050135, 1052084, 1052182, 1052030, 1051148, 1051144,
                1042181, 1042120, 1042121, 1042093,
                1062085, 1060001, 1061129,
                1072280, 1072384, 1071020, 1072244, 1072245, 1072201,
                1081002, 1082170,
                1102059, 1102005, 1102049, 1102050, 1102051, 1102052, 1102153, 1102074, 1102158, 1102144, 1102156,
                1022018, 1022047, 1022040, 1032071, 1032072, 1032051, 1032073, 1012006, 1012137,
                1702004, 1702112, 1702185, 1702184, 1702188, 1702082, 1702151, 1702174, 1702155, 1702024, 1702078,
                1112103, 1112901, 1112908},
                new int[]{BLONDE, BLACK, PURPLE}, new int[]{L_SAPPHIRE, L_BLUE, L_VIOLET}, new int[]{S_LIGHT, S_PALE}),
        SPORTY(new int[]{
                1002307, 1002489, 1002318, 1002200, 1002201, 1002481, 1002482, 1003005, 1002396, 1002315, 1002316, 1002313, 1002071,
                1052214, 1052047, 1052048, 1051118, 1051119, 1050117, 1050118, 1051121, 1051116,
                1042027, 1042028, 1042065, 1042043, 1042044, 1040051, 1041112, 1040114, 1041114, 1040132, 1042016, 1042017, 1042012, 1042013, 1042158,
                1062029, 1062030, 1061072, 1061074, 1061075, 1061110, 1061111, 1062065, 1060117, 1061113, 1062116, 1062016, 1062017, 1062019, 1062020, 1062082,
                1072190, 1072191, 1072255, 1072336, 1072098, 1072099, 1072100, 1072252, 1072380, 1072180, 1072408, 1071011, 1072322,
                1082040, 1082041, 1082255, 1082077,
                1102091, 1102044, 1102045, 1102107,
                1022035, 1022036, 1022041, 1022001, 1022002, 1012025, 1032063,
                1702091, 1702070, 1702127, 1702217, 1702208, 1702052, 1702218, 1702219,
                1112109, 1112219, 1112112, 1112223},
                new int[]{ORANGE, BLONDE, BROWN}, new int[]{L_BLUE, L_HAZEL}, new int[]{S_TAN, S_DARK}),
        WINTER(new int[]{
                1002714, 1002385, 1002386, 1002387, 1002484, 1002266, 1002721, 1002559, 1002495, 1002876,
                1052144, 1052143, 1050136, 1050137, 1051156, 1051157, 1052175, 1051175, 1052045, 1052027,
                1042036, 1042037, 1042094, 1042060, 1042063, 1042052, 1042055, 1042153, 1042116, 1042119, 1042186, 1042038,
                1062081, 1062077, 1062048, 1061124, 1062093,
                1072217, 1072218, 1072219, 1072335, 1072337, 1072260, 1072094,
                1082172, 1082162,
                1102065, 1102196, 1102077, 1102025,
                1012082, 1012028, 1022050, 1032073,
                1702005, 1702006, 1702007, 1702047, 1702209, 1702210, 1702168, 1702157,
                1112231, 1112126, 1112236},
                new int[]{BROWN, RED, BLACK}, new int[]{L_HAZEL, L_BLACK}, new int[]{S_LIGHT}),
        ORIENTAL(new int[]{
                1000001, 1000002, 1001001, 1002240, 1000006, 1002491, 1002348, 1000005, 1001005,
                1050042, 1050043, 1050044, 1051035, 1051036, 1051051, 1051071, 1051072, 1051073, 1051074, 1051081,
                1052024, 1052087, 1052028, 1050071, 1051061, 1051126,
                1070000, 1071002, 1070002, 1071008, 1072175,
                1080000, 1081000, 1081001,
                1102062, 1102067,
                1012021, 1012022, 1012023, 1010002, 1011000, 1022045,
                1702204, 1702055, 1702078, 1702090},
                new int[]{BLACK, BROWN}, new int[]{L_BLACK, L_HAZEL}, new int[]{S_LIGHT, S_TAN});

        final int[] items, hair, lens, skin;

        Theme(int[] items, int[] hair, int[] lens, int[] skin) {
            this.items = items;
            this.hair = hair;
            this.lens = lens;
            this.skin = skin;
        }
    }

    private BotStyle() {
    }

    /** 0: doesn't care (40%), 1: a coordinated outfit and colours (50%), 2: all-out, every slot, haircut and face too (10%). */
    static int zeal(long seed) {
        int r = rnd(seed, 1).nextInt(100);
        return r < 40 ? 0 : r < 90 ? 1 : 2;
    }

    /** His look, or null when he doesn't care. */
    static Theme theme(long seed) {
        return zeal(seed) == 0 ? null : Theme.values()[rnd(seed, 2).nextInt(Theme.values().length)];
    }

    /** One pick from a theme's list (hair, lens or skin), fixed per bot. */
    static int pick(int[] choices, long seed) {
        return choices[rnd(seed, 3).nextInt(choices.length)];
    }

    /** How he builds his look: his theme's pieces, one named shop set (BotWardrobe), or one colour with black, white and grey. */
    enum Kind { THEME, SET, COLOUR }

    // behaviour, not game data: 40% theme, 35% a named set, 25% one colour
    static Kind kind(long seed) {
        int r = rnd(seed, 6).nextInt(100);
        return r < 40 ? Kind.THEME : r < 75 ? Kind.SET : Kind.COLOUR;
    }

    // behaviour, not game data: a quarter of theme and colour looks wear the Transparent Hat, showing their hair
    static boolean seeThrough(long seed) {
        return rnd(seed, 7).nextInt(4) == 0;
    }

    /** Greedy traders save for a store first; fashion bots dress first; the rest want a pet first. */
    static Spender spender(long seed, boolean greedyTrader) {
        return greedyTrader ? Spender.TRADER : zeal(seed) == 2 || (zeal(seed) == 1 && rnd(seed, 4).nextBoolean()) ? Spender.FASHION : Spender.PET;
    }

    /** Whether a cash equip suits that gender (0 male, 1 female): the id's thousands digit is 0 for men, 1 for women. */
    static boolean suits(int itemId, int gender) {
        int g = itemId / 1000 % 10;
        return g > 1 || g == gender;
    }

    private static Random rnd(long seed, int salt) {
        return new Random(seed * 0x9E3779B97F4A7C15L + salt);
    }
}
