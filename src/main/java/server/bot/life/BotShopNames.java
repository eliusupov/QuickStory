package server.bot.life;

import client.Character;
import server.ItemInformationProvider;
import server.bot.shop.BotTrade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BotShopNames {
    /** Shop title cap; the v83 client's title box holds about 30 characters, the server enforces none. */
    static final int MAX_LEN = 30;

    static final String[] TITLES = {
            // serious traders
            "Cheap Pots & Scrolls", "All 1M or less", "W> Steely B> Ilbi", "Fair prices, no lowball",
            "Selling cheap, pm for offers", "Pots 50% off", "Scrolls 60% 10% 30%", "Best prices in FM",
            "Quality gear, fair price", "Buying+Selling, ask me", "Legit seller, 100+ trades", "Cheap equips lv 30-70",
            "W> Maple Warrior scroll", "Clean 2h swords", "Bulk ores, bulk prices", "Mining ores + jewels",
            "W> Cape for Int", "Overall scrolls cheap", "Glove atk scrolls here", "B> Zakum helmet pt",
            "Selling Maple items", "Cheap ammo stars", "Arrows + bolts bulk", "Elixirs, bulk discount",
            "Mana Elixir cheap", "Power Elixirs 4 sale", "Sell: Dark Crystal Sword", "HP/MP pots, all sizes",
            "FM 3 trader, check me", "Weapons for all jobs", "Cheap armor for lowbies", "Lowbie gear 100% free pm",
            "No lowballs plz", "Price firm, no haggle", "Price negotiable, pm me", "Accepting offers",
            "Selling all my loot", "Hunting drops, selling", "Zakum drops, cheap", "Horntail loot sale",
            "Etc items for crafting", "Mineral ores 4 sale", "Gem ores, cheap cheap", "Crafting mats here",
            "Selling spare equips", "Cleaned out my storage", "Storage sale, all cheap", "Alt storage cleanup",
            "Rare stuff, pm first", "Rare items, check it", "Scroll shop open 24/7", "Open 24/7, afk shopkeeper",
            "Best scrolls in the FM", "Lowest price guarantee", "I match any price", "Cheaper than room 1",
            "Cheaper than everyone", "Buy 5 get 1 free", "Bulk sale, bring mesos", "Mesos only, no trades",
            "Trade or buy, ask", "Accept trades, pm me", "Not a hired merchant, lol", "Real shop, real prices",
            "Selling Maple Leaf stuff", "Cygnus gear cheap", "Hero gear pieces here", "Pirate stuff 4 sale",
            "Bowman gear, all lvls", "Mage robes + wands", "Thief claws and daggers", "Warrior weapons cheap",
            "Spear and polearm sale", "Staff sale, all elements", "Gloves for every class", "Shields cheap lv 30+",
            "Hats and helms 4 sale", "Shoes shoes shoes", "Capes cheap, many colors", "Earrings and rings",
            "Pendants cheap", "Overalls half price", "Tops and bottoms sale", "Belt and medal sale",
            // hype
            "!!! CHEAPEST IN FM !!!", "CLEARANCE SALE", "everything must go", "GOING OUT OF BUSINESS",
            "HUGE SALE TODAY", "BEST DEALS IN FM!!", "LOWEST PRICES EVER", "SALE SALE SALE",
            "!!!CHEAP CHEAP CHEAP!!!", "MEGA DISCOUNT NOW", "FLASH SALE 5 MIN", "LAST CHANCE EVERYTHING",
            "50% OFF EVERYTHING", "BUY NOW OR CRY LATER", "ONE DAY ONLY!!", "WORLD'S CHEAPEST SHOP",
            "DONT MISS THIS!!!", "BEST SHOP, PERIOD", "GET IN HERE!!!", "CHEAPEST. PERIOD.",
            "SUPER SALE!!!", "HOT HOT HOT DEALS", "COME LOOK ITS CHEAP", "ALL ITEMS CHEAPER",
            "NEW STOCK, LOOK!!", "RESTOCKED, BUY NOW", "LIMITED STOCK!!", "SELLING FAST, HURRY",
            "FM'S BEST KEPT SECRET", "YOU WONT BELIEVE PRICES", "INSANE PRICES!!!", "PRICES SO LOW LOL",
            "Shop of the Year", "Best Shop in Victoria", "Number 1 Shop in Maple", "Welcome to the BEST shop",
            "THE SHOP YOU NEED", "ALL ON SALE", "SALE: everything", "GRAND OPENING!!!",
            // lazy / unserious
            "stuff", "buy my junk", "idk", "shop",
            "my shop", "things", "items", "sell stuff",
            "random stuff", "misc", "whatever", "just buy",
            "look", "come in", "have fun", "sup",
            "stuff i found", "junk shop", "yard sale", "garage sale",
            "buy pls", "pls buy", "buy it", "just stuff",
            "no idea what to put", "shop name here", "title", "untitled",
            "i dont know", "hello", "hi", "hey u",
            "hmmm", "ok", "its a shop", "stuff n things",
            "bored", "afk shop", "afk, back soon", "brb",
            "just here for fun", "dunno", "random loot", "free?? jk",
            "my stuff", "old stuff", "junk drawer", "leftovers",
            // leetspeak and memes
            "pwnd prices", "u kno u want it", "noob friendly prices", "elite deals",
            "ur welcome", "buy or go away", "teh best shop", "omg so cheap",
            "OMG BUY THIS", "wtb ur mesos", "gimme ur mesos", "mesos pls",
            "this is fine", "much cheap, very wow", "so sale, much deal", "all ur base r belong 2 us",
            "i can haz mesos", "i can haz sale", "shop of doom", "shop of awesome",
            "epic deals lol", "epic loot 4 sale", "lolwut cheap", "rofl cheap",
            "ROFLCOPTER SALE", "lmao buy", "pwn noobs w/ my gear", "hacker prices",
            "noob prices", "pro prices", "gg ez prices", "ez money",
            "ez buy", "ez sale", "get rekt prices", "rekt by prices",
            "no scrubs", "scrubs welcome", "scrub tier shop", "u mad bro?",
            "buy me maybe", "call me maybe", "never gonna sell u up", "do a barrel roll buy",
            "the cake is a lie", "over 9000 deals", "its over 9000!", "chuck norris approves",
            "shopzilla", "shopinator", "sellmaster 3000", "mesos magnet",
            "mesos machine", "money printer", "cha-ching", "gimme gimme",
            // swearing, mild to moderate
            "cheap af", "wtf cheap", "damn good deals", "shit's cheap",
            "f*** it 50% off", "holy crap cheap", "so damn cheap", "crazy cheap wtf",
            "wtf is this price", "what da hell cheap", "hell yeah cheap", "bloody cheap",
            "bullshit prices, jk", "no bullshit prices", "no bs, just cheap", "f*cking cheap",
            "badass gear cheap", "badass deals", "kickass prices", "ass cheap",
            "damn son cheap", "dayum cheap", "damn it buy", "oh crap sale",
            "buy it dammit", "just buy it ffs", "ffs buy my stuff", "wtf buy it",
            "screw it all cheap", "screw it, sale", "screw the price", "whatever, cheap as hell",
            "pissed, selling all", "pissed off, selling", "f it all must go", "cheaper than ur mom",
            "hell of a deal", "hell of a sale", "sh*t cheap", "cheap as sh*t",
            "who cares, buy", "dont be a dick, buy", "dont be cheap, buy", "dont lowball me",
            "lowballers can go f off", "no lowball, f off", "lowball me and ill cry", "lowballers = blocked",
            // begging
            "plz buy need mesos 4 wings", "saving for steely", "need mesos pls", "need 1m for scroll",
            "pls buy poor noob", "poor student, pls buy", "need mesos for rent lol", "broke, pls buy",
            "i need ur mesos", "help me buy a cape", "saving 4 Zhelm", "saving for Maple Weapon",
            "pls i need armor $$", "help a noob out", "please buy something", "anyone buy? plz",
            "pls buy my stuff :(", "pls buy T_T", "buy plz im poor", "mesos 4 my little sis",
            "need mesos 4 AP reset", "need mesos for pet food", "saving for a pet", "pls buy, pet is hungry",
            "got no mesos, pls buy", "mesos for potions pls", "need mesos for mount", "saving for black hat",
            "pls i got no money", "help, im broke", "send help, buy stuff", "homeless noob, buy",
            // jokes
            "not a scam :)", "my mom said i can sell", "totally not a scam", "100% legit no scam",
            "trust me bro", "trust me, im a doctor", "its not stolen, promise", "not hacked, i swear",
            "ask my mom first", "mom said no cheaters", "my dog is the owner", "my cat typed this",
            "ur mom shops here", "yo mama shops here", "dad's credit card sale", "sold by a ninja",
            "ninja shop, shh", "secret shop psst", "psst wanna buy?", "hey kid, wanna buy?",
            "buy from a pro lol", "a very good shop", "free hugs w/ purchase", "free smile w/ purchase",
            "free air w/ purchase", "buy 1 get 0 free", "warranty: none", "no refunds, no regrets",
            "money back, jk lol", "satisfaction not 100%", "might be a scam", "definitely a scam, jk",
            "i hate this shop", "this shop sucks, buy", "worst shop ever", "worst prices ever, jk",
            "ur future shop", "the shop that sells", "shop shop revolution", "no cheese here",
            // kpop / anime / emoticons / caps / typos
            "oppa buy my stuff", "oppa saranghae", "BTS army shop", "SNSD shop ^^",
            "Naruto shop dattebayo", "believe it! cheap", "sasuke fan shop", "goku sells here",
            "kawaii shop ^^", "kawaii stuff :D", "sugoi deals", "sugoi cheap",
            "senpai notice me", "senpai buy pls", "onii-chan buy", "nyaa~ cheap",
            "desu desu sale", "ichigo's shop", "naruto's shop", "luffy shop, buy meat",
            "cheap ^^", "cheap :D", "cheap -_-", "cheap T_T",
            "sale ^_^", "buy pls ^^;", "xD cheap", "lol cheap xD",
            "lolz buy", "lawl cheap", "hehe cheap", "haha buy it",
            "CAPS LOCK SHOP", "CAPS LOCK IS CRUISE", "Sale!!!!11", "cheap!!1!1!",
            "cheep sale", "cheapp sale", "chepa deals", "sael sael sael",
            "slae slae", "buy meh stuf", "purchaes now", "oh noes, sale",
            "gud prices", "gud stuff cheap", "prces so low", "cheapest in da FM",
            "wen u buy, i smile", "buy buy buy buy", "buuuuy", "cheeeeap",
            "sleepy shop zzz", "tired, buy stuff", "T_T buy", "-_- buy",
            // job-flavored, name-free
            "mage stuff, cheap", "warrior gear sale", "bowman gear cheap", "thief stuff, no steal",
            "pirate loot, arrr", "arrr cheap loot", "ninja gear, ninja prices", "wizard sale, abra cadabra",
    };

    private BotShopNames() {
    }

    public static String pick(Character c, Random rng) {
        String s = rng.nextInt(100) < 15 ? personal(c, rng) : TITLES[rng.nextInt(TITLES.length)];
        return s.length() > MAX_LEN ? s.substring(0, MAX_LEN) : s;
    }

    /** The shop's title from what he is about to list, the dearest kinds first, short as players wrote it ("Wolbi stars, Glove ATT 60%"); the old list when nothing can be named. */
    public static String pick(Character c, Random rng, List<BotTrade.Priced> stock) {
        String s = fromStock(BotTrade.trader(c.getId()), rng, stock, ItemInformationProvider.getInstance());
        return s != null ? s : pick(c, rng);
    }

    static String fromStock(BotTrade.Trader trader, Random rng, List<BotTrade.Priced> stock, ItemInformationProvider ii) {
        Map<String, Long> worth = new LinkedHashMap<>();
        for (BotTrade.Priced p : stock) {
            String tag = tag(p.item().getItemId(), ii);
            if (tag != null) {
                worth.merge(tag, p.price(), Long::sum);
            }
        }
        List<String> tags = new ArrayList<>(worth.keySet());
        tags.sort(Comparator.comparingLong((String t) -> worth.get(t)).reversed().thenComparing(Comparator.naturalOrder()));
        String sep = rng.nextBoolean() ? ", " : " + ";
        StringBuilder sb = new StringBuilder();
        for (String t : tags) {
            if (sb.length() + (sb.length() == 0 ? 0 : sep.length()) + t.length() <= MAX_LEN) {
                sb.append(sb.length() == 0 ? "" : sep).append(t);
            }
        }
        if (sb.length() == 0) {
            return null;
        }
        String[] flavour = switch (trader) {
            case GENEROUS -> new String[]{"cheap", "pm offers"};
            case GREEDY -> new String[]{"price firm", "no lowball"};
            case FAIR -> new String[]{};
        };
        if (flavour.length > 0 && rng.nextInt(100) < FLAVOUR_PCT) {
            String f = flavour[rng.nextInt(flavour.length)];
            if (sb.length() + 1 + f.length() <= MAX_LEN) {
                sb.append(' ').append(f);
            }
        }
        return sb.toString();
    }

    // behaviour, not game data: how often a title carries his trading manner after the stock
    private static final int FLAVOUR_PCT = 40;
    private static final int SHORT_NAME = 14;
    // "Scroll for Gloves for ATT 60%", "Dark scroll for Gloves for DEX" (the percent is in some names only)
    private static final Pattern SCROLL = Pattern.compile("(?i)(dark )?scroll for (.+?) for ([^%]+?)(?: (\\d+)%)?");
    // equip type (itemId / 10000) -> the plural players wrote
    private static final Map<Integer, String> GEAR = Map.ofEntries(
            Map.entry(100, "hats"), Map.entry(101, "face acc"), Map.entry(102, "eye acc"), Map.entry(103, "earrings"),
            Map.entry(104, "tops"), Map.entry(105, "overalls"), Map.entry(106, "bottoms"), Map.entry(107, "shoes"),
            Map.entry(108, "gloves"), Map.entry(109, "shields"), Map.entry(110, "capes"), Map.entry(111, "rings"),
            Map.entry(112, "pendants"), Map.entry(113, "belts"), Map.entry(114, "medals"),
            Map.entry(130, "1H swords"), Map.entry(131, "1H axes"), Map.entry(132, "1H BWs"), Map.entry(133, "daggers"),
            Map.entry(137, "wands"), Map.entry(138, "staves"), Map.entry(140, "2H swords"), Map.entry(141, "2H axes"),
            Map.entry(142, "2H BWs"), Map.entry(143, "spears"), Map.entry(144, "polearms"), Map.entry(145, "bows"),
            Map.entry(146, "xbows"), Map.entry(147, "claws"), Map.entry(148, "knuckles"), Map.entry(149, "guns"));

    /** One item's short name from the WZ strings, or null when it has none: stars by their first word, scrolls as "Glove ATT 60%", pots, ammo, ores, equips as a short name or "Lv30 claws". */
    static String tag(int id, ItemInformationProvider ii) {
        String name = ii.getName(id);
        if (name == null) {
            return null;
        }
        int type = id / 10000;
        if (type == 207) {
            return name.substring(0, name.indexOf(' ') < 0 ? name.length() : name.indexOf(' ')) + (name.contains("Knives") ? " knives" : " stars");
        }
        if (type == 206) {
            return id / 1000 == 2060 ? "arrows" : "bolts";
        }
        if (type == 233) {
            return "bullets";
        }
        Matcher scroll = type == 204 ? SCROLL.matcher(name) : null;
        if (scroll != null && scroll.matches()) {
            String slot = scroll.group(2).replace("One-Handed", "1H").replace("Two-Handed", "2H").replace(" Armor", "");
            Integer pct = scroll.group(4) != null ? Integer.valueOf(scroll.group(4)) : ii.getEquipStats(id).get("success");
            return (scroll.group(1) == null ? "" : "Dark ") + slot + " " + scroll.group(3) + (pct == null || pct == 0 ? "" : " " + pct + "%");
        }
        if (type == 200 && (name.contains("Potion") || name.contains("Pill"))) {
            return "pots";
        }
        if (id / 1000 == 4010) {
            return "ores";
        }
        if (id / 1000 == 4020) {
            return "jewels";
        }
        if (type == 301) {
            return "chairs";
        }
        String gear = GEAR.get(type);
        if (gear != null && name.length() > SHORT_NAME) {
            Integer req = ii.getEquipLevelReq(id);
            return req == null || req <= 0 ? gear : "Lv" + req + " " + gear;
        }
        return name.length() <= SHORT_NAME ? name : null;
    }

    private static String personal(Character c, Random rng) {
        String name = c.getName();
        String job = server.bot.JobFamily.display(c.getJob()).replace('_', ' ').toLowerCase();
        job = job.substring(0, 1).toUpperCase() + job.substring(1);
        return switch (rng.nextInt(8)) {
            case 0 -> name + "'s stuff";
            case 1 -> name + "'s shop ^^";
            case 2 -> job + " stuff";
            case 3 -> job + " selling gear";
            case 4 -> "cheap from " + name;
            case 5 -> name + " sells cheap";
            case 6 -> "BUY FROM " + name.toUpperCase();
            default -> job + " " + name + " :D";
        };
    }
}
