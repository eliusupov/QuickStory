package server.bot.life;

import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotRoster;
import server.bot.brain.BotData;

import client.Character;
import client.DefaultDates;
import client.JobAdvance;
import client.creator.MakeCharInfoValidator;
import client.creator.novice.BeginnerCreator;
import net.server.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.BCrypt;
import tools.DatabaseConnection;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

/** The bots that live in the world ("residents"): at server start the missing ones are created (one account each, a level-1 gm-0 Beginner) and the playable ones are logged in. */
public final class BotCreate {
    static final int DAILY_MAX = 50; // new characters (accounts and alts) a day
    static final int GIFT_FLOOR = 200_000; // a main with less gives nothing
    static final int GIFT_CAP = 5_000_000;
    private static final String[] TAIL = {"Jr", "Mage", "Alt", "Thief", "Archer", "Warrior", "Pirate"};
    private static LocalDate day = LocalDate.MIN;
    private static int made;

    static int quotaLeft(int madeToday) {
        return Math.max(0, DAILY_MAX - madeToday);
    }

    /** Takes one of today's creations; false when the day is used up. */
    private static synchronized boolean take() {
        LocalDate today = LocalDate.now();
        if (!today.equals(day)) {
            day = today;
            made = 0;
        }
        if (quotaLeft(made) == 0) {
            return false;
        }
        made++;
        return true;
    }

    private static boolean valid(String n) {
        return n.length() >= 4 && n.length() <= 12 && Character.canCreateChar(n);
    }

    /** 60% share a root with the main (DarkWolf: DarkWolfJr, xDarkWolf, WolfMage, DarkWolf2), the rest are fresh names. */
    static String altName(String main, Random r) {
        if (r.nextInt(100) < 60) {
            String root = main;
            for (String n : NOUN) {
                if (main.contains(n)) {
                    root = n;
                    break;
                }
            }
            for (int i = 0; i < 6; i++) {
                String s = switch (r.nextInt(4)) {
                    case 0 -> main + "Jr";
                    case 1 -> "x" + main;
                    case 2 -> root + TAIL[r.nextInt(TAIL.length)];
                    default -> main + (2 + r.nextInt(8));
                };
                if (valid(s)) {
                    return s;
                }
            }
        }
        return freshName();
    }

    /** The main gives 10-25% of his mesos, at most 5M, nothing under 200k; returns what he gave (he is charged here). */
    static int give(Character main, Random r) {
        int meso = main.getMeso();
        if (meso < GIFT_FLOOR) {
            return 0;
        }
        int gift = (int) Math.min(GIFT_CAP, (long) meso * (10 + r.nextInt(16)) / 100);
        main.gainMeso(-gift, false);
        return gift;
    }

    /** A level-1 character on the main's account, on another job branch, with START_MESO and the main's gift. Null when the account has no free slot, the day's quota is used or creation fails. */
    static Character alt(int accId, Character main) {
        try {
            if (scalar("SELECT characterslots AS id FROM accounts WHERE id = ?", accId) <= scalar("SELECT COUNT(*) AS id FROM characters WHERE accountid = ?", accId) || !take()) {
                return null;
            }
            String account;
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT name FROM accounts WHERE id = ?")) {
                ps.setInt(1, accId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    account = rs.getString("name");
                }
            }
            Random r = new Random();
            int branch = main.getJob().getId() / 100;
            int[][] others = java.util.Arrays.stream(BRANCHES).filter(l -> l[0] / 100 != branch).toArray(int[][]::new);
            int[] line = others[r.nextInt(others.length)];
            int second = line[1 + r.nextInt(line.length - 1)];
            int[] born = create(account, altName(main.getName(), r), WORLD, BotWorld.lessCrowded());
            writePlan(born[0], new int[]{line[0], second, second + 1, second + 2});
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE characters SET meso = ? WHERE id = ?")) {
                ps.setInt(1, START_MESO + give(main, r));
                ps.setInt(2, born[0]);
                ps.executeUpdate();
            }
            BotClient bc = new BotClient(WORLD, BotWorld.lessCrowded());
            bc.setAccID(accId);
            return Character.loadCharFromDB(born[0], bc, false);
        } catch (SQLException | RuntimeException e) {
            log.error("bots: alt not created", e);
            return null;
        }
    }

    /** Creation skins 0 light, 3 pale: residents after the first 1000 are male and light, about 1 in 5 pale (owner). */
    static int skin(int roll) {
        return roll < 80 ? 0 : 3;
    }

    static final int START_MESO = 50_000;
    private static final Logger log = LoggerFactory.getLogger(BotCreate.class);
    static final int RESIDENTS = 2300; // owner decision: how many bots live in the world
    static final int SPREAD = 2000; // the first ones spread over every branch; the rest are Night Lords (owner)
    static final int ONLINE_MAX = 2300; // all of them are online at all times
    static final String ACCOUNT = "bot"; // resident accounts are bot1 .. bot2000; account names are never shown to players
    static Path notes = Path.of("bots"); // old notes / life files here are imported into bot_data
    static final int WORLD = 0;
    private static final int MAX_LEVEL = 199; // seeds stay below the cap: reaching 200 broadcasts to the world and deploys a PlayerNPC, which only real play should do
    /** Per branch: first job, then its second-job lines (the 3rd and 4th job follow as +1, +2). */
    private static final int[][] BRANCHES = {{100, 110, 120, 130}, {200, 210, 220, 230}, {300, 310, 320}, {400, 410, 420}, {500, 510, 520}};
    private static final int TIERS = 5; // beginner, 1st, 2nd, 3rd, 4th job
    // behaviour data, not game values: words and habits of 2000s-era player names
    private static final String[] ADJ = {"Dark", "Silent", "Shadow", "Crimson", "Lazy", "Sleepy", "Pink", "Tiny", "Mad", "Holy", "Frozen", "Lucky",
            "Fluffy", "Evil", "Sweet", "Wild", "Lost", "Cute", "Angry", "Blue", "Golden", "Hidden", "Crazy", "Lone", "Silver", "Sugar", "Mystic",
            "Toxic", "Epic", "Fallen", "Royal", "Kawaii", "Noob", "Pro", "Iron", "Rogue", "Storm", "Fire", "Ice", "Moon", "Sky", "Night", "Star"};
    private static final String[] NOUN = {"Blade", "Wolf", "Fox", "Angel", "Ninja", "Bunny", "Dragon", "Knight", "Panda", "Cookie", "Kitty", "Ghost",
            "Mage", "Archer", "Slime", "Mushroom", "Pig", "Snail", "Tiger", "Hunter", "Reaper", "Rose", "Princess", "Prince", "Muffin", "Pudding",
            "Sniper", "Thief", "Assassin", "Warrior", "Lord", "Queen", "King", "Demon", "Spirit", "Hero", "Dream", "Soul", "Petal", "Mochi", "Boba",
            "Taco", "Noodle", "Pickle", "Squid", "Owl", "Raven", "Phoenix", "Kirin", "Yeti", "Stump", "Bear", "Cat"};
    private static final String[] GIVEN = {"Kevin", "Jenny", "Danny", "Mike", "Sarah", "Alex", "Tommy", "Jess", "Ryan", "Amy", "Eric", "Kim", "Vicky",
            "Jason", "Steph", "Andy", "Nina", "Brian", "Tina", "Leo", "Mia", "Josh", "Lily", "Max", "Kyle", "Emily", "Justin", "Cindy", "Bao",
            "Minh", "Jae", "Hiro", "Yuki", "Mei", "Ana", "Diego", "Luis", "Tran", "Kai", "Nico", "Zoe"};
    private static final String[] CUTE = {"chan", "kun", "xD", "ie", "y", "z", "x", "oo", "ii", "zz", "kins", "pie"};

    private static String nameIdea(Random r) {
        String a = ADJ[r.nextInt(ADJ.length)], n = NOUN[r.nextInt(NOUN.length)], g = GIVEN[r.nextInt(GIVEN.length)];
        String num = String.valueOf(r.nextInt(4) == 0 ? 80 + r.nextInt(20) : r.nextInt(r.nextBoolean() ? 10 : 1000));
        String s = switch (r.nextInt(14)) {
            case 0, 1 -> a + n;
            case 2 -> a + n + num;
            case 3 -> "xX" + n + "Xx";
            case 4 -> "xX" + a + n + "Xx";
            case 5 -> g + num;
            case 6 -> g + CUTE[r.nextInt(CUTE.length)];
            case 7 -> (r.nextBoolean() ? "Its" : r.nextBoolean() ? "Im" : "iAm") + n;
            case 8 -> (r.nextBoolean() ? "Mr" : r.nextBoolean() ? "Lil" : "Sir") + n;
            case 9 -> (a + n).toLowerCase();
            case 10 -> n + n.charAt(n.length() - 1) + n.charAt(n.length() - 1) + (r.nextBoolean() ? "" : num);
            case 11 -> g + n;
            case 12 -> a.toLowerCase() + g.toLowerCase();
            default -> n + CUTE[r.nextInt(CUTE.length)] + (r.nextInt(3) == 0 ? num : "");
        };
        if (r.nextInt(8) == 0) {
            s = s.replace('o', '0').replace('e', '3');
        }
        return s;
    }

    /** What resident number `i` (0-based) is meant to become: a tier (0 = beginner .. 4 = 4th job), a level in it and the job ids from first job to 4th job. */
    record Plan(int tier, int level, int[] path) {
        /** The job he holds in that tier. */
        int job() {
            return tier == 0 ? 0 : path[tier - 1];
        }
    }

    private BotCreate() {
    }

    /**
     * The seed table: every branch (Warrior, Magician, Bowman, Thief, Pirate) x every tier, RESIDENTS / 25 residents per cell, the
     * second-job lines taken in turn and the levels spread evenly (both ends included) over the tier's level range
     * (the job advance levels of JobAdvance, up to the level cap).
     */
    static Plan plan(int i) {
        if (i >= SPREAD) {
            return new Plan(0, 1, new int[]{400, 410, 411, 412});
        }
        int[] line = BRANCHES[i % BRANCHES.length];
        int tier = i / BRANCHES.length % TIERS;
        int k = i / (BRANCHES.length * TIERS);
        int perCell = SPREAD / (BRANCHES.length * TIERS);
        int second = line[1 + k % (line.length - 1)];
        int first = JobAdvance.levelNeeded(0, line[0]);
        int[] from = {1, first, 30, 70, 120};
        int[] to = {first - 1, 29, 69, 119, MAX_LEVEL};
        int level = from[tier] + (to[tier] - from[tier]) * k / Math.max(1, perCell - 1);
        return new Plan(tier, level, new int[]{line[0], second, second + 1, second + 2});
    }

    /** One call at the end of server start: makes the missing residents (a new one logs in once to be seeded), then BotWorld takes over who is online. */
    public static void startResidents() {
        Thread t = new Thread(() -> {
            try {
                for (int[] r : ensure(WORLD, BotWorld.lessCrowded())) {
                    if (r[2] == 0) {
                        continue;
                    }
                    String err = BotRoster.spawn(r[0], r[1], WORLD, BotWorld.lessCrowded()); // like any character in the game
                    if (err != null) {
                        log.warn("[bot {}] not started: {}", Character.getNameById(r[0]), err);
                        continue;
                    }
                    Plan plan = plan(r[3]);
                    Character chr = BotRoster.character(r[0]);
                    synchronized (Bot.class) { // no tick while he is set up
                        chr.gainMeso(START_MESO, false); // a new player: level 1, starter clothes, some meso for potions
                        BotSeed.place(chr, plan.path()[0]);
                        chr.saveCharToDB();
                    }
                    BotRoster.despawn(r[0]);
                }
                BotWorld.start();
            } catch (Throwable e) {
                log.error("bots: residents failed", e);
            }
        }, "bot-residents");
        t.setDaemon(true);
        t.start();
    }

    /** A new resident: the next account bot<n>, a level-1 Beginner on a random branch path (no seeding). Returns {character id, account id}. */
    static int[] newcomer() throws SQLException {
        if (!take()) {
            return null;
        }
        int n = RESIDENTS + 1;
        while (scalar("SELECT id FROM accounts WHERE name = ?", ACCOUNT + n) >= 0) {
            n++;
        }
        Random r = new Random();
        int[] line = BRANCHES[r.nextInt(BRANCHES.length)];
        int second = line[1 + r.nextInt(line.length - 1)];
        String name = freshName();
        int[] made = create(ACCOUNT + n, name, WORLD, BotWorld.lessCrowded());
        writePlan(made[0], new int[]{line[0], second, second + 1, second + 2});
        return made;
    }

    /** Creates the residents that do not exist yet. Returns {character id, account id, 1 when new else 0, resident number} for all of them. */
    static List<int[]> ensure(int world, int channel) throws SQLException {
        return ensure(world, channel, java.util.stream.IntStream.range(0, RESIDENTS).toArray());
    }

    /** The same for the given resident numbers (0-based). */
    static List<int[]> ensure(int world, int channel, int[] numbers) throws SQLException {
        List<int[]> out = new ArrayList<>();
        BotData.importFiles(notes);
        for (int i : numbers) {
            String account = ACCOUNT + (i + 1);
            int accId = scalar("SELECT id FROM accounts WHERE name = ?", account);
            int id = accId < 0 ? -1 : scalar("SELECT id FROM characters WHERE accountid = ? ORDER BY id LIMIT 1", accId);
            if (id >= 0) {
                out.add(new int[]{id, accId, 0, i});
                continue;
            }
            String name = freshName();
            int[] made = create(account, name, world, channel);
            writePlan(made[0], plan(i).path());
            out.add(new int[]{made[0], made[1], 1, i});
        }
        return out;
    }

    private static void writePlan(int charId, int[] path) {
        StringBuilder b = new StringBuilder("plan:");
        for (int j : path) {
            b.append(' ').append(j);
        }
        BotData.notes(charId, b.append('\n').toString());
    }

    private static int scalar(String sql, Object arg) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setObject(1, arg);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("id") : -1;
            }
        }
    }

    private static String freshName() {
        Random r = new Random();
        for (int i = 0; i < 500; i++) {
            String n = nameIdea(r);
            if (n.length() >= 4 && n.length() <= 12 && Character.canCreateChar(n)) {
                return n;
            }
        }
        throw new IllegalStateException("No free bot name.");
    }

    /** The account (made when missing, with a password nobody knows) and a level-1 Beginner on it through the real creation path; returns {character id, account id}. */
    static int[] create(String account, String name, int world, int channel) throws SQLException {
        int accId = scalar("SELECT id FROM accounts WHERE name = ?", account);
        if (accId < 0) {
            byte[] secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO accounts (name, password, birthday, tempban) VALUES (?, ?, ?, ?);", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, account);
                ps.setString(2, BCrypt.hashpw(HexFormat.of().formatHex(secret), BCrypt.gensalt(12)));
                ps.setDate(3, Date.valueOf(DefaultDates.getBirthday()));
                ps.setTimestamp(4, Timestamp.valueOf(DefaultDates.getTempban()));
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    accId = rs.getInt(1);
                }
            }
        }
        BotClient bc = new BotClient(world, channel);
        bc.setAccID(accId);
        bc.setAccountName(account);
        Server.getInstance().loadAccountCharacters(bc); // what a login does: the server learns the account
        Random r = new Random();
        int gender = 0; // new residents are male: the first 1000 came out about half female
        int[] l = MakeCharInfoValidator.explorer(gender == 0).randomLook(r);
        int status = BeginnerCreator.createCharacter(bc, name, l[0], l[1], skin(r.nextInt(100)), l[3], l[4], l[5], l[6], gender);
        if (status != 0) {
            throw new IllegalStateException("Character creation failed (" + status + ").");
        }
        int id = Character.getIdByName(name);
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("UPDATE characters SET gm = 0 WHERE id = ?")) { // creation gives every new character gm 2
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        return new int[]{id, accId};
    }
}
