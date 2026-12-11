package server.bot.life;

import client.Character;
import server.bot.life.BotStyle.Theme;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotTrade;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The person behind a bot: a player type and the player's own gender, fixed per bot and kept in bot_data.life (BotLife.Pace).
 * The type is drawn from what the bot already is (BotLife.Type, trader, merchant, his look's zeal and theme), so no bot changes behaviour or clothes;
 * the traits are the type's, with a seeded spread. Brain code reads `of`: talk, social, generous, risk and playerFemale.
 */
public final class BotPersona {
    public enum Archetype { CHILL, GRINDER, MERCHANT, SOCIAL, SHY, JOKER, VET, FASHION }

    /**
     * talk, social, generous, risk: 0..100. shop: how long between his cash shop visits, % of BotPet's usual gap (below 100 = more often).
     * playerFemale: the player, not the character.
     */
    public record Persona(Archetype type, boolean playerFemale, int talk, int social, int generous, int risk, int shop) {
        /** The text kept in the life file, e.g. VET.F */
        String code() {
            return type + "." + (playerFemale ? 'F' : 'M');
        }
    }

    // behaviour, not game data: of all bots, 15% are women playing women; of the men, 18% play a woman (so about 30% of characters are female)
    static final int PLAYER_FEMALE_PCT = 15, MALE_PLAYS_FEMALE_PCT = 18;
    // of the existing female characters, the share played by a woman (the rest by men): 15 / (15 + 85 * 18%)
    private static final int FEMALE_OF_FEMALE_CHARS_PCT = 50;

    private static final Archetype[] KINDS = Archetype.values();
    // CHILL GRINDER MERCHANT SOCIAL SHY JOKER VET FASHION, by BotLife.Type LAZY, CAREFUL, AGGRESSIVE (MERCHANT is the trader flag, not a draw)
    private static final int[][] BY_TYPE = {
            {35, 3, 0, 12, 22, 15, 5, 8},
            {25, 12, 0, 18, 15, 8, 12, 10},
            {8, 40, 0, 12, 5, 20, 7, 8}};
    // theme -> the types that dress that way: CUTE, DARK, SCHOOL, STREET, ROYAL, SPORTY, WINTER, ORIENTAL
    private static final Map<Theme, Archetype[]> LIKES = Map.of(
            Theme.CUTE, new Archetype[]{Archetype.SOCIAL, Archetype.FASHION}, Theme.DARK, new Archetype[]{Archetype.JOKER, Archetype.SHY},
            Theme.SCHOOL, new Archetype[]{Archetype.SHY, Archetype.CHILL}, Theme.STREET, new Archetype[]{Archetype.JOKER, Archetype.GRINDER},
            Theme.ROYAL, new Archetype[]{Archetype.FASHION, Archetype.VET}, Theme.SPORTY, new Archetype[]{Archetype.GRINDER, Archetype.SOCIAL},
            Theme.WINTER, new Archetype[]{Archetype.CHILL, Archetype.VET}, Theme.ORIENTAL, new Archetype[]{Archetype.VET, Archetype.FASHION});
    // base talk, social, generous, risk, shop
    private static final int[][] TRAITS = {
            {50, 50, 50, 30, 120}, {25, 25, 30, 80, 200}, {55, 45, 25, 60, 150}, {90, 95, 60, 50, 90},
            {20, 15, 50, 20, 160}, {80, 70, 40, 70, 110}, {60, 60, 90, 40, 140}, {65, 75, 55, 40, 50}};
    private static final int SPREAD = 10;

    private static final Map<Integer, Persona> KNOWN = new ConcurrentHashMap<>();

    private BotPersona() {
    }

    /** Who he is: the one kept for him, else drawn from his id and his character's gender. */
    public static Persona of(Character c) {
        return of(c.getId(), c.getGender());
    }

    public static Persona of(int charId, int charGender) {
        return KNOWN.computeIfAbsent(charId, id -> derive(id, charGender, null));
    }

    /** For callers that only have his id (an online bot is always known: BotWorld adopts him at login); an unknown one is drawn as a male character. */
    public static Persona of(int charId) {
        return of(charId, 0);
    }

    /** At login: the persona kept in his life file, else his own, drawn now and written back with the file. `pace.persona` is the text the file carries. */
    static Persona adopt(Character c, BotLife.Pace pace) {
        String s = pace.persona;
        Persona p = s == null ? derive(c.getId(), c.getGender(), null)
                : s.indexOf('.') > 0 ? parse(c.getId(), c.getGender(), s) : derive(c.getId(), c.getGender(), s.equals("F"));
        pace.persona = p.code();
        KNOWN.put(c.getId(), p);
        return p;
    }

    /** A new character: who plays it is decided before the character is made. */
    static boolean playerFemale(Random r) {
        return r.nextInt(100) < PLAYER_FEMALE_PCT;
    }

    /** The character's gender (0 male, 1 female) for that player: women play women, some men play women. */
    static int characterGender(boolean playerFemale, Random r) {
        return playerFemale || r.nextInt(100) < MALE_PLAYS_FEMALE_PCT ? 1 : 0;
    }

    /** The text a new character's life file starts with: only who plays him; the type follows at his first login. */
    static String newborn(boolean playerFemale) {
        return playerFemale ? "persona=F" : "persona=M";
    }

    private static Persona parse(int id, int gender, String code) {
        try {
            String[] a = code.split("\\.");
            Archetype t = Archetype.valueOf(a[0]);
            boolean female = a[1].equals("F") && gender == 1; // a woman never plays a man
            return build(id, t, female);
        } catch (RuntimeException e) {
            return derive(id, gender, null);
        }
    }

    /** `playerFemale`: null to draw it (a woman plays only a female character, and half of those characters are played by women). */
    static Persona derive(int id, int gender, Boolean playerFemale) {
        boolean female = gender == 1 && (playerFemale != null ? playerFemale : new Random(id * 0x9E3779B97F4A7C15L + 0x6E4D).nextInt(100) < FEMALE_OF_FEMALE_CHARS_PCT);
        return build(id, archetype(id, female), female);
    }

    static Archetype archetype(int id, boolean playerFemale) {
        if (BotMerchant.is(id)) {
            return Archetype.MERCHANT;
        }
        int zeal = BotStyle.zeal(id);
        Theme theme = BotStyle.theme(id);
        BotTrade.Trader trader = BotTrade.trader(id);
        int[] row = BY_TYPE[BotLife.type(id).ordinal()];
        double[] w = new double[KINDS.length];
        double total = 0;
        for (int i = 0; i < KINDS.length; i++) {
            Archetype a = KINDS[i];
            w[i] = row[i] * flair(a, zeal) * (theme != null && likes(theme, a) ? 2 : 1) * helper(a, trader) * odds(a, playerFemale);
            total += w[i];
        }
        Random r = new Random(id * 0x9E3779B97F4A7C15L + 0xA11CE);
        r.nextLong();
        r.nextLong();
        double x = r.nextDouble() * total;
        for (int i = 0; i < w.length; i++) {
            if ((x -= w[i]) < 0) {
                return KINDS[i];
            }
        }
        return Archetype.CHILL;
    }

    /** A fashion lover is one of the all-out few (zeal 2) and they are nothing else; who does not care about his look is no fashion lover. */
    private static double flair(Archetype a, int zeal) {
        return switch (zeal) {
            case 2 -> a == Archetype.FASHION ? 1 : a == Archetype.SOCIAL ? 0.3 : 0.02;
            case 1 -> a == Archetype.FASHION ? 0 : 1;
            default -> a == Archetype.FASHION ? 0 : a == Archetype.SOCIAL ? 0.4 : 1;
        };
    }

    private static boolean likes(Theme t, Archetype a) {
        for (Archetype x : LIKES.get(t)) {
            if (x == a) {
                return true;
            }
        }
        return false;
    }

    /** A helpful vet is a generous trader; a greedy trader is not one. */
    private static double helper(Archetype a, BotTrade.Trader t) {
        return a != Archetype.VET ? 1 : t == BotTrade.Trader.GENEROUS ? 3 : t == BotTrade.Trader.GREEDY ? 0 : 1;
    }

    /** A small lean in the odds, no more. */
    private static double odds(Archetype a, boolean playerFemale) {
        if (!playerFemale) {
            return 1;
        }
        return switch (a) {
            case SOCIAL -> 1.15;
            case FASHION -> 1.25;
            case JOKER, GRINDER -> 0.9;
            default -> 1;
        };
    }

    private static Persona build(int id, Archetype t, boolean female) {
        int[] base = TRAITS[t.ordinal()];
        Random r = new Random(id * 0x9E3779B97F4A7C15L + 0x7A175);
        r.nextLong();
        r.nextLong();
        int[] v = new int[base.length];
        for (int i = 0; i < v.length; i++) {
            v[i] = Math.max(0, base[i] + r.nextInt(2 * SPREAD + 1) - SPREAD);
            if (i < 4) {
                v[i] = Math.min(100, v[i]);
            }
        }
        return new Persona(t, female, v[0], v[1], v[2], v[3], Math.max(30, v[4]));
    }
}
