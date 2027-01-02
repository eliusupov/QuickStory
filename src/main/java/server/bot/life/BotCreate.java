package server.bot.life;

import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotRoster;
import server.bot.JobFamily;
import server.bot.brain.BotData;
import server.bot.fight.BotAttack;

import client.Character;
import client.DefaultDates;
import client.JobAdvance;
import client.creator.MakeCharInfoValidator;
import client.creator.novice.BeginnerCreator;
import client.creator.novice.EvanCreator;
import client.creator.novice.LegendCreator;
import client.creator.novice.NoblesseCreator;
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
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** The bots that live in the world ("residents"): at server start the missing ones are created (one account each, a level-1 gm-0 Beginner) and the playable ones are logged in. */
public final class BotCreate {
    // HPQ lobby (5 bots for a 6-party) needs ~64 online at 10-20 (15% lobby pick); a bot spends 207 online min there (bot_event, x1.5 EXP),
    // so 64 x 1440 / 207 = 445 a day for a server up all day, +10% for early quitters and days off. Covers KPQ (57) and LPQ (161) too.
    // Owner: new bots follow the online count: 500 a day at 5000. Under 5000 the lobbies get fewer than they need.
    static final int DAILY_MAX = BotCreate.ONLINE_MAX / 10;
    static final int LIVING_MAX = (int) (DAILY_MAX * BotLife.LIFE_DAYS); // lower and the cap throttles DAILY_MAX to LIVING_MAX / 40 a day
    static final int GIFT_FLOOR = 200_000; // a main with less gives nothing
    static final int GIFT_CAP = 5_000_000;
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
        return BotNames.ok(n) && Character.getIdByName(n) < 0;
    }

    /** 60% share a root with the main (DarkWolf: DarkWolfJr, WolfAlt, WolfMini), the rest are fresh names. */
    static String altName(String main, Random r) {
        if (r.nextInt(100) < 60) {
            String root = BotNames.root(main);
            for (int i = 0; i < 6; i++) {
                String s = r.nextInt(3) == 0 ? main + "Jr" : root + BotNames.tail(r);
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

    /** A level-1 character on the main's account, on another job branch, with the main's gift (no mesos of its own). Null when the account has no free slot, the day's quota is used or creation fails. */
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
            int scarce = BotWorld.scarce;
            JobFamily.Family family = scarce > 0 ? JobFamily.Family.EXPLORER : family(r);
            int[] path = scarce > 0 ? path(r, scarce) : path(r, family, JobFamily.line(main.getJob().getId()));
            int[] born = create(account, altName(main.getName(), r), WORLD, BotWorld.lessCrowded(), family);
            writePlan(born[0], path);
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE characters SET meso = ? WHERE id = ?")) {
                ps.setInt(1, give(main, r));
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

    /** Owner mix: 80% white (light 70% of that, pale 30%), the rest tan or dark. */
    static int skin(int roll) {
        return roll < 56 ? 0 : roll < 80 ? 3 : roll < 90 ? 1 : 2;
    }

    private static final Logger log = LoggerFactory.getLogger(BotCreate.class);
    static final int RESIDENTS = 3000; // owner decision: how many bots live in the world
    static final int FIRST_ROSTER = 2300; // the residents before the build variants; numbers from here on are level-1 beginners of the popular lines
    /** Owner: the 700 after the first roster are the classic favourites, 200 of them assassins; {path, how many}. */
    private static final int[][][] POPULAR = {
            {{400, 410, 411, 412}, {200}}, {{200, 230, 231, 232}, {130}}, {{300, 310, 311, 312}, {110}},
            {{100, 130, 131, 132}, {100}}, {{100, 110, 111, 112}, {80}}, {{400, 420, 421, 422}, {80}}};
    static final int SPREAD = 2000; // the first ones spread over every branch; the rest of the first roster are Night Lords (owner)
    static final int ONLINE_MAX = 5000; // owner; live, 2500 took 1.1 of 16 cores (BOT-PERF.md)
    static final String ACCOUNT = "bot"; // resident accounts are bot1 .. bot2000; account names are never shown to players
    static Path notes = Path.of("bots"); // old notes / life files here are imported into bot_data
    static final int WORLD = 0;
    private static final int MAX_LEVEL = 199; // seeds stay below the cap: reaching 200 broadcasts to the world and deploys a PlayerNPC, which only real play should do
    /** Per branch: first job, then its second-job lines (the 3rd and 4th job follow as +1, +2). */
    private static final int[][] BRANCHES = {{100, 110, 120, 130}, {200, 210, 220, 230}, {300, 310, 320}, {400, 410, 420}, {500, 510, 520}};
    /** Cygnus lines: Noblesse's first job and the 2nd-job one (3rd and 4th follow as +1, +2); every line is as likely as any other. */
    private static final int[][] CYGNUS_BRANCHES = {{1100, 1110}, {1200, 1210}, {1300, 1310}, {1400, 1410}, {1500, 1510}};
    /** Aran: Legend's first job and the 2nd-job line (3rd and 4th follow as +1, +2). */
    private static final int[][] ARAN_BRANCHES = {{2100, 2110}};
    // owner mix of the class family of a new character, per mille; Evan gets the rest
    static final int EXPLORER_PER_MILLE = 820, CYGNUS_PER_MILLE = 90, ARAN_PER_MILLE = 45;

    /** The owner's class mix for a new character; a family the bots cannot play yet falls back to Explorer. */
    static JobFamily.Family family(Random r) {
        return family(r, BotAttack.LIVE);
    }

    static JobFamily.Family family(Random r, java.util.Set<JobFamily.Family> live) {
        int roll = r.nextInt(1000);
        JobFamily.Family f = roll < EXPLORER_PER_MILLE ? JobFamily.Family.EXPLORER
                : roll < EXPLORER_PER_MILLE + CYGNUS_PER_MILLE ? JobFamily.Family.CYGNUS
                : roll < EXPLORER_PER_MILLE + CYGNUS_PER_MILLE + ARAN_PER_MILLE ? JobFamily.Family.ARAN : JobFamily.Family.EVAN;
        return live.contains(f) ? f : JobFamily.Family.EXPLORER;
    }

    /** A random class line of the family (not the one `avoidLine`, a JobFamily.line; 0 = any): {first job, 2nd, 3rd, 4th}. */
    static int[] path(Random r, JobFamily.Family family, int avoidLine) {
        if (family == JobFamily.Family.EVAN) {
            return new int[]{2200, 2210, 2211, 2212, 2213, 2214, 2215, 2216, 2217, 2218};
        }
        int[][] lines = family == JobFamily.Family.CYGNUS ? CYGNUS_BRANCHES : family == JobFamily.Family.ARAN ? ARAN_BRANCHES : BRANCHES;
        int[][] open = java.util.Arrays.stream(lines).filter(l -> JobFamily.line(l[0]) != avoidLine).toArray(int[][]::new);
        open = open.length == 0 ? lines : open;
        int[] line = open[r.nextInt(open.length)];
        int second = line[1 + r.nextInt(line.length - 1)];
        return new int[]{line[0], second, second + 1, second + 2};
    }

    /** Owner: new bots fill the party quests' gaps: a line of this branch (1-5). */
    static int[] path(Random r, int branch) {
        int[] line = BRANCHES[branch - 1];
        int second = line[1 + r.nextInt(line.length - 1)];
        return new int[]{line[0], second, second + 1, second + 2};
    }

    private static final int TIERS = 5; // beginner, 1st, 2nd, 3rd, 4th job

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
        if (i >= FIRST_ROSTER) {
            int n = RESIDENTS - FIRST_ROSTER, slot = (int) ((long) (i - FIRST_ROSTER) * 7919 % n); // 7919 is prime to n: the lines interleave
            for (int[][] line : POPULAR) {
                if (slot < line[1][0]) {
                    return new Plan(0, 1, line[0].clone());
                }
                slot -= line[1][0];
            }
            return new Plan(0, 1, POPULAR[0][0].clone());
        }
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
                        BotSeed.place(chr, plan.path()[0]);
                    }
                    chr.saveCharToDB(); // a DB save never under the roster lock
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

    /** A new resident: the next account bot<n>, a level-1 Beginner on a random branch path (no seeding). Returns {character id, account id}. fill: made to reach ONLINE_MAX, outside the daily quota. */
    static int[] newcomer(boolean fill) throws SQLException {
        if (!fill && !take()) {
            return null;
        }
        int n = RESIDENTS + 1;
        while (scalar("SELECT id FROM accounts WHERE name = ?", ACCOUNT + n) >= 0) {
            n++;
        }
        Random r = new Random();
        int scarce = BotWorld.scarce;
        JobFamily.Family family = scarce > 0 ? JobFamily.Family.EXPLORER : family(r);
        int[] path = scarce > 0 ? path(r, scarce) : path(r, family, 0);
        String name = freshName();
        int[] made = create(ACCOUNT + n, name, WORLD, BotWorld.lessCrowded(), family);
        writePlan(made[0], path);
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
        Set<Integer> known = knownToPlayers();
        List<Integer> all = new ArrayList<>(); // residents, newcomers and alts alike
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT c.id FROM characters c JOIN accounts a ON a.id = c.accountid WHERE a.name LIKE '" + ACCOUNT + "%'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                all.add(rs.getInt(1));
            }
        }
        for (int id : all) {
            rename(id, known.contains(id));
        }
        for (int i : numbers) {
            String account = ACCOUNT + (i + 1);
            int accId = scalar("SELECT id FROM accounts WHERE name = ?", account);
            int id = accId < 0 ? -1 : scalar("SELECT id FROM characters WHERE accountid = ? ORDER BY id LIMIT 1", accId);
            if (id >= 0) {
                if (i >= FIRST_ROSTER) {
                    replan(id, plan(i).path());
                }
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

    /** A resident made before the popular mix who is still a Beginner takes his line from it; perma-beginners and advanced ones keep theirs. */
    /** Bots a real player has talked with or buddied: their names stay. */
    private static Set<Integer> knownToPlayers() throws SQLException {
        Set<Integer> out = new HashSet<>();
        String real = "SELECT c.id FROM characters c JOIN accounts a ON a.id = c.accountid WHERE a.name NOT LIKE '" + ACCOUNT + "%'";
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT buddyid FROM buddies WHERE characterid IN (" + real + ") UNION SELECT characterid FROM buddies WHERE buddyid IN (" + real + ")"
                     + " UNION SELECT char_id FROM bot_talk WHERE partner IN (" + real + ") UNION SELECT partner FROM bot_talk WHERE char_id IN (" + real + ")");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getInt(1));
            }
        }
        return out;
    }

    /** A resident with numbers for letters (owner: known to a player or not) or a made-up name no player knows gets a fresh one; at boot, before any login, so he is offline. */
    private static void rename(int charId, boolean known) {
        String old = Character.getNameById(charId);
        if (old != null && (BotNames.styled(old) || !known && BotNames.madeUp(old))) {
            String n = freshName();
            Character.doNameChange(charId, old, n, -1);
            log.info("bots: renamed {} to {}", old, n);
        }
    }

    private static void replan(int charId, int[] path) throws SQLException {
        String notes = BotData.notes(charId);
        if (notes == null || notes.contains("plan: 0\n") || scalarJob(charId) != 0) {
            return;
        }
        StringBuilder want = new StringBuilder("plan:");
        for (int j : path) {
            want.append(' ').append(j);
        }
        StringBuilder out = new StringBuilder();
        boolean had = false;
        for (String l : notes.split("\n", -1)) {
            if (l.startsWith("plan:") && !had) {
                had = true;
                if (l.equals(want.toString())) {
                    return;
                }
                l = want.toString();
            }
            out.append(l).append('\n');
        }
        if (had) {
            BotData.notes(charId, out.substring(0, out.length() - 1));
        }
    }

    private static int scalarJob(int charId) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT job FROM characters WHERE id = ?")) {
            ps.setInt(1, charId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    private static void writePlan(int charId, int[] path) {
        StringBuilder b = new StringBuilder("plan:");
        for (int j : path) {
            b.append(' ').append(j);
        }
        String notes = b.append('\n').toString();
        BotData.notes(charId, path[0] < 1000 && BotBuild.permaRoll(charId) ? BotBuild.withPerma(notes, charId) : notes);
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
        return BotNames.idea(r, n -> Character.getIdByName(n) >= 0);
    }

    /** The account (made when missing, with a password nobody knows) and a level-1 Beginner on it through the real creation path; returns {character id, account id}. */
    /** A bot never logs in with a password: one hash of a secret nobody keeps locks every account. BCrypt 12 per account took 0.23 s each. */
    private static final class Locked {
        static final String HASH;

        static {
            byte[] secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            HASH = BCrypt.hashpw(HexFormat.of().formatHex(secret), BCrypt.gensalt(12));
        }
    }

    static int[] create(String account, String name, int world, int channel) throws SQLException {
        return create(account, name, world, channel, JobFamily.Family.EXPLORER);
    }

    /** As above; a Cygnus family makes a Noblesse and Aran a Legend with the real creators (BotSeed.place gives him his first job). */
    static int[] create(String account, String name, int world, int channel, JobFamily.Family family) throws SQLException {
        int accId = scalar("SELECT id FROM accounts WHERE name = ?", account);
        if (accId < 0) {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO accounts (name, password, birthday, tempban) VALUES (?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, account);
                ps.setString(2, Locked.HASH);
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
        boolean playerFemale = BotPersona.playerFemale(r);
        int gender = BotPersona.characterGender(playerFemale, r);
        boolean noblesse = family == JobFamily.Family.CYGNUS, legend = family == JobFamily.Family.ARAN, evan = family == JobFamily.Family.EVAN;
        int[] l = (noblesse ? MakeCharInfoValidator.premium(gender == 0) : legend ? MakeCharInfoValidator.orient(gender == 0) : evan ? MakeCharInfoValidator.evan(gender == 0) : MakeCharInfoValidator.explorer(gender == 0)).randomLook(r);
        int skin = skin(r.nextInt(100));
        int status = noblesse ? NoblesseCreator.createCharacter(bc, name, l[0], l[1], skin, l[3], l[4], l[5], l[6], gender)
                : legend ? LegendCreator.createCharacter(bc, name, l[0], l[1], skin, l[3], l[4], l[5], l[6], gender)
                : evan ? EvanCreator.createCharacter(bc, name, l[0], l[1], skin, l[3], l[4], l[5], l[6], gender)
                : BeginnerCreator.createCharacter(bc, name, l[0], l[1], skin, l[3], l[4], l[5], l[6], gender);
        if (status != 0) {
            throw new IllegalStateException("Character creation failed (" + status + ").");
        }
        int id = Character.getIdByName(name);
        BotData.life(id, BotPersona.newborn(playerFemale) + "\n"); // who plays him; BotLife.Pace keeps the rest
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("UPDATE characters SET gm = 0 WHERE id = ?")) { // creation gives every new character gm 2
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        return new int[]{id, accId};
    }
}
