package server.bot.life;

import client.Character;

import java.util.Locale;
import java.util.Random;
import java.util.stream.Stream;

/** Player-style names (IGNs) for the residents. A resident is made a Beginner and picks his job later, so a name never holds a job word. */
final class BotNames {
    /** Job words that must not appear in a name, however it is cased or written in leet. */
    private static final String[] JOB = {"warrior", "fighter", "page", "spearman", "crusader", "knight", "paladin", "hero", "dk", "swordsman",
            "magician", "mage", "magic", "wizard", "cleric", "priest", "bishop", "archer", "bowman", "bowmaster", "marksman", "hunter", "ranger",
            "sniper", "crossbow", "thief", "assassin", "rogue", "bandit", "hermit", "nightlord", "shadower", "chief", "pirate", "brawler",
            "gunslinger", "gunner", "buccaneer", "corsair", "marauder", "outlaw", "viper", "captain", "ninja", "beginner", "novice", "noblesse",
            "cygnus", "nightwalker", "thunderbreaker"};
    private static final String[] SQUEEZED = Stream.of(JOB).map(BotNames::squeeze).toArray(String[]::new);
    private static final String[] ADJ = {"Dark", "Silent", "Shadow", "Crimson", "Lazy", "Sleepy", "Pink", "Tiny", "Mad", "Holy", "Frozen", "Lucky",
            "Fluffy", "Evil", "Sweet", "Wild", "Lost", "Cute", "Angry", "Blue", "Golden", "Hidden", "Crazy", "Lone", "Silver", "Sugar", "Mystic",
            "Toxic", "Epic", "Fallen", "Royal", "Kawaii", "Noob", "Iron", "Storm", "Fire", "Ice", "Moon", "Sky", "Night", "Star", "Salty", "Spicy",
            "Sour", "Bubbly", "Sparkly", "Grumpy", "Sneaky", "Dizzy", "Cosmic", "Neon", "Pixel", "Turbo", "Hyper", "Ultra", "Mega", "Cursed", "Feral",
            "Rusty", "Frosty", "Sunny", "Rainy", "Cloudy", "Velvet", "Wicked", "Bitter", "Cheesy", "Chunky", "Crispy", "Cranky", "Dusty", "Foggy",
            "Gloomy", "Giga", "Jolly", "Mellow", "Moody", "Nerdy", "Prickly", "Quiet", "Rowdy", "Shy", "Sleek", "Snowy", "Soggy", "Stormy", "Sassy",
            "Toasty", "Wobbly", "Zesty", "Chill", "Savage", "Fierce", "Brave", "Swift", "Lunar", "Solar", "Astral", "Void", "Ember", "Pale", "Faded"};
    private static final String[] ANIMAL = {"Wolf", "Fox", "Bunny", "Panda", "Kitty", "Cat", "Tiger", "Bear", "Owl", "Raven", "Phoenix", "Yeti",
            "Penguin", "Koala", "Otter", "Hamster", "Lynx", "Falcon", "Panther", "Cobra", "Shark", "Dolphin", "Whale", "Turtle", "Frog", "Duck",
            "Chick", "Puppy", "Doggo", "Lizard", "Moth", "Beetle", "Crow", "Swan", "Sparrow", "Deer", "Fawn", "Lion", "Cub", "Mouse", "Ferret",
            "Squid", "Octopus", "Crab", "Seal", "Slime", "Mushroom", "Pig", "Snail", "Stump", "Dragon", "Gecko", "Moose", "Llama", "Alpaca",
            "Badger", "Weasel", "Sloth", "Bat", "Eagle", "Hawk", "Jackal", "Mantis", "Wasp", "Spider", "Kraken", "Hydra", "Griffin", "Pegasus"};
    private static final String[] FOOD = {"Cookie", "Mochi", "Boba", "Taco", "Noodle", "Pickle", "Muffin", "Pudding", "Tofu", "Sushi", "Ramen",
            "Kimchi", "Waffle", "Pancake", "Cupcake", "Donut", "Bacon", "Pizza", "Nacho", "Mango", "Peach", "Cherry", "Lemon", "Berry", "Melon",
            "Toast", "Bagel", "Candy", "Cocoa", "Latte", "Honey", "Sugar", "Pocky", "Onigiri", "Bulgogi", "Churro", "Gummy", "Jelly", "Mint",
            "Sauce", "Cheese", "Butter", "Pepper", "Pretzel", "Biscuit", "Brownie", "Cinnamon", "Wasabi", "Tempura", "Dumpling", "Bun", "Soda",
            "Cola", "Milo", "Marshmallow", "Smores", "Popcorn", "Yogurt", "Peanut", "Walnut", "Almond", "Coconut", "Banana", "Apple", "Grape"};
    private static final String[] FANTASY = {"Elysian", "Zenith", "Ember", "Frost", "Blaze", "Specter", "Wraith", "Phantom", "Reaper", "Demon",
            "Angel", "Seraph", "Eclipse", "Nova", "Astral", "Rune", "Fang", "Talon", "Claw", "Blade", "Saber", "Lance", "Shade", "Nyx", "Vex",
            "Zephyr", "Onyx", "Obsidian", "Aether", "Chaos", "Havoc", "Rift", "Warden", "Slayer", "Hex", "Doom", "Fury", "Venom", "Storm",
            "Thunder", "Spirit", "Soul", "Dream", "Petal", "Lord", "Queen", "King", "Prince", "Princess", "Raider", "Titan", "Golem", "Imp",
            "Sprite", "Pixie", "Fairy", "Gnome", "Elf", "Orc", "Goblin", "Siren", "Wyrm", "Ghost", "Banshee", "Lich", "Necro", "Valkyrie"};
    private static final String[] KAWAII = {"Kawaii", "Senpai", "Chibi", "Neko", "Inu", "Kitsune", "Sakura", "Hana", "Yuki", "Akira", "Ryu",
            "Kenji", "Sora", "Riku", "Zero", "Naru", "Goku", "Zenkai", "Saiyan", "Kirby", "Pika", "Mario", "Zelda", "Sonic", "Cloud", "Tifa",
            "Luffy", "Zoro", "Ichigo", "Jinx", "Ahri", "Oppa", "Unnie", "Maknae", "Aegyo", "Daebak", "Hyung", "Noona", "Jjang", "Bias", "Idol",
            "Kuma", "Nyan", "Uwu", "Mimi", "Nana", "Momo", "Kiki", "Lulu", "Pipi", "Mochibun", "Tofuu", "Bubu", "Cutie", "Bae", "Bestie", "Sunbae",
            "Hoobae", "Kimi", "Tomo", "Haru", "Natsu", "Aki", "Fuyu", "Shiro", "Kuro", "Aka", "Ao"};
    private static final String[] SHORT = {"Kai", "Zed", "Rin", "Luna", "Echo", "Ivy", "Axel", "Zane", "Kira", "Mika", "Yuna", "Ruka", "Sasha",
            "Blitz", "Pixel", "Glitch", "Spark", "Fizz", "Zippy", "Bubbles", "Jinx", "Nyx", "Ryu", "Zen", "Koi", "Rex", "Dax", "Fin", "Jax",
            "Kix", "Lex", "Max", "Nix", "Pax", "Rio", "Sky", "Tux", "Vex", "Wyn", "Yin", "Zip", "Zoe", "Elysian", "Mochibun", "Tofuu", "Zenkai",
            "SourPatch", "KoreanBBQ", "RawrSauce", "NoobPwner", "SilentFang", "DaRkAnGeL", "Kirby123", "xXSlayerXx", "iiCupcake", "xLilMochix",
            "oOFrostOo", "4everAlone"};
    private static final String[] GAMER = {"Pwnage", "Pwned", "Owned", "Lagging", "NoLife", "Wh0Cares", "IDKLOL", "TrollFace", "LolWut", "GGEZ",
            "Rekt", "Noobie", "N00bSauce", "Nerfed", "BuffMe", "AFKForever", "BRB", "OMGWTF", "Sup3rN00b", "Fail", "Epicfail", "Winning",
            "Respawn", "Checkpoint", "ComboBreaker", "Headshot", "Lootgoblin", "Grindr0ck", "Potion", "MesoMe", "Dropped", "Laggy"};
    private static final String[] VERB = {"Pwn", "Rawr", "Nom", "Smash", "Crush", "Slay", "Yeet", "Boop", "Bonk", "Zap", "Poke", "Kick", "Chase",
            "Hug", "Spam", "Snack", "Munch", "Bounce", "Dance", "Sing"};
    private static final String[] PREFIX = {"Lil", "Big", "Mr", "Miss", "Its", "Im", "iAm", "The", "Sir", "Lady", "Baby", "Mini", "Mega", "Super",
            "My", "Ur", "Your", "Not", "Just", "Only", "Real", "Dr", "Uncle", "Auntie"};
    private static final String[] SUFFIX = {"chan", "kun", "sama", "ie", "y", "z", "xD", "oo", "ii", "zz", "kins", "pie", "uwu", "owo", "x3", "bun",
            "bee", "ito", "ina", "san", "ster", "bit", "bot", "ley", "ish", "ness"};
    private static final String[] TAIL = {"Jr", "Alt", "Chan", "Kun", "Baby", "Mini", "Bae", "Two", "XD", "Too", "Lite", "II"};
    private static final String[] ROOT = Stream.of(ANIMAL, FOOD, FANTASY, KAWAII, ADJ).flatMap(Stream::of).toArray(String[]::new);
    private static final String[] NOUN = Stream.of(ANIMAL, FOOD, FANTASY, KAWAII).flatMap(Stream::of).toArray(String[]::new);
    private static final String[] ONSET = {"b", "d", "f", "g", "h", "j", "k", "l", "m", "n", "p", "r", "s", "t", "v", "z", "ch", "sh", "ky", "ry", "my", "ny"};
    private static final String[] VOWEL = {"a", "e", "i", "o", "u", "a", "i", "o", "ae", "ai", "ou", "ia"};

    private BotNames() {
    }

    /** 4-12 letters or digits, nothing the server blocks, no job word. */
    static boolean ok(String n) {
        return n.length() >= 4 && n.length() <= 12 && Character.nameAllowed(n) && !jobWord(n);
    }

    static boolean jobWord(String name) {
        String s = name.toLowerCase(Locale.ROOT).replace('0', 'o').replace('3', 'e').replace('4', 'a').replace('5', 's').replace('7', 't').replace('@', 'a').replace('$', 's');
        for (String variant : new String[]{s.replace('1', 'i'), s.replace('1', 'l')}) {
            String squeezed = squeeze(variant);
            for (int i = 0; i < JOB.length; i++) {
                if (variant.contains(JOB[i]) || squeezed.contains(SQUEEZED[i])) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String squeeze(String s) {
        return s.replaceAll("(.)\\1+", "$1");
    }

    /** A valid made-up name; the database is not asked. */
    static String idea(Random r) {
        while (true) {
            String n = raw(r);
            if (ok(n)) {
                return n;
            }
        }
    }

    /** The word an alt can share with his main (DarkWolf: Wolf), else the whole name. */
    static String root(String main) {
        for (String w : NOUN) {
            if (w.length() >= 4 && main.contains(w)) {
                return w;
            }
        }
        return main;
    }

    static String tail(Random r) {
        return pick(TAIL, r);
    }

    private static String pick(String[] a, Random r) {
        return a[r.nextInt(a.length)];
    }

    private static String num(Random r) {
        return switch (r.nextInt(6)) {
            case 0 -> String.valueOf(80 + r.nextInt(20));
            case 1 -> "123";
            case 2 -> String.valueOf(r.nextInt(10));
            case 3 -> String.valueOf(r.nextInt(100));
            case 4 -> String.valueOf(r.nextInt(1000));
            default -> r.nextBoolean() ? "007" : "1337";
        };
    }

    private static String syllables(Random r) {
        StringBuilder b = new StringBuilder();
        for (int i = 2 + r.nextInt(2); i > 0; i--) {
            b.append(pick(ONSET, r)).append(pick(VOWEL, r));
        }
        if (r.nextInt(3) == 0) {
            b.append(pick(new String[]{"n", "k", "x", "r", "s", "l"}, r));
        }
        return b.substring(0, 1).toUpperCase() + b.substring(1);
    }

    private static String leet(String s, Random r) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            int at = "aeiost".indexOf(java.lang.Character.toLowerCase(c));
            b.append(at >= 0 && r.nextInt(3) != 0 ? "431057".charAt(at) : c);
        }
        return b.toString();
    }

    private static String altCaps(String s, Random r) {
        StringBuilder b = new StringBuilder();
        boolean up = r.nextBoolean();
        for (char c : s.toCharArray()) {
            b.append(up ? java.lang.Character.toUpperCase(c) : java.lang.Character.toLowerCase(c));
            up = !up;
        }
        return b.toString();
    }

    private static String raw(Random r) {
        String adj = pick(ADJ, r), noun = pick(NOUN, r), word = r.nextInt(5) == 0 ? pick(SHORT, r) : noun;
        String s = switch (r.nextInt(100)) {
            case 0, 1, 2, 3, 4, 5, 6, 7 -> adj + noun;
            case 8, 9, 10 -> adj + noun + num(r);
            case 11, 12, 13, 14 -> "xX" + noun + "Xx";
            case 15, 16 -> "xX" + adj + noun + "Xx";
            case 17 -> "Xx" + noun + "xX";
            case 18 -> "xx" + noun + "xx";
            case 19, 20, 21, 22 -> "ii" + noun;
            case 23, 24 -> "oO" + noun + "Oo";
            case 25 -> "oo" + noun.toLowerCase() + "oo";
            case 26, 27 -> "i" + noun;
            case 28, 29 -> "x" + pick(PREFIX, r) + noun + "x";
            case 30, 31, 32, 33, 34 -> pick(PREFIX, r) + noun;
            case 35, 36 -> "x" + adj + noun + "x";
            case 37, 38, 39 -> adj + noun + pick(SUFFIX, r);
            case 40, 41, 42 -> word + num(r);
            case 43, 44 -> syllables(r) + noun;
            case 45, 46 -> noun + noun.charAt(noun.length() - 1) + (r.nextBoolean() ? "" : String.valueOf(noun.charAt(noun.length() - 1)));
            case 47 -> pick(PREFIX, r) + noun + num(r);
            case 48, 49 -> altCaps(adj + noun, r);
            case 50, 51 -> altCaps(noun, r);
            case 52, 53, 54 -> (adj + noun).toLowerCase();
            case 55, 56, 57 -> noun.toLowerCase() + pick(NOUN, r).toLowerCase();
            case 58, 59, 60, 61 -> leet(adj + noun, r);
            case 62 -> leet(noun, r);
            case 63, 64, 65 -> pick(GAMER, r);
            case 66 -> leet(pick(GAMER, r), r);
            case 67 -> "4ever" + noun;
            case 68 -> noun + "4ever";
            case 69, 70, 71, 72 -> noun + pick(NOUN, r);
            case 73, 74, 75, 76, 77 -> noun + pick(SUFFIX, r);
            case 78, 79 -> noun + pick(SUFFIX, r) + num(r);
            case 80, 81, 82, 83, 84, 85 -> syllables(r);
            case 86, 87 -> syllables(r) + num(r);
            case 88, 89 -> syllables(r) + pick(SUFFIX, r);
            case 90, 91 -> (char) ('a' + r.nextInt(26)) + noun;
            case 92, 93 -> pick(VERB, r) + noun;
            case 94 -> pick(SHORT, r);
            case 95 -> syllables(r).toLowerCase();
            case 96 -> altCaps(syllables(r), r);
            case 97 -> noun + (char) ('A' + r.nextInt(26));
            case 98 -> adj.toLowerCase() + noun.toLowerCase() + num(r);
            default -> pick(PREFIX, r) + adj + noun;
        };
        return s;
    }
}
