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
            "SourPatch", "KoreanBBQ", "RawrSauce", "NoobPwner", "SilentFang", "DarkAngel", "ForeverAlone"};
    private static final String[] GAMER = {"Pwnage", "Pwned", "Owned", "Lagging", "NoLife", "WhoCares", "TrollFace", "LolWut", "GGEZ",
            "Rekt", "Noobie", "NoobSauce", "Nerfed", "BuffMe", "AFKForever", "Fail", "Epicfail", "Winning",
            "Respawn", "Checkpoint", "ComboBreaker", "Headshot", "Lootgoblin", "Grindrock", "Potion", "MesoMe", "Dropped", "Laggy"};
    private static final String[] VERB = {"Pwn", "Rawr", "Nom", "Smash", "Crush", "Slay", "Yeet", "Boop", "Bonk", "Zap", "Poke", "Kick", "Chase",
            "Hug", "Spam", "Snack", "Munch", "Bounce", "Dance", "Sing"};
    private static final String[] PREFIX = {"Lil", "Big", "Mr", "Miss", "Its", "Im", "iAm", "The", "Sir", "Lady", "Baby", "Mini", "Mega", "Super",
            "My", "Ur", "Your", "Not", "Just", "Only", "Real", "Dr", "Uncle", "Auntie"};
    private static final String[] TAIL = {"Jr", "Alt", "Chan", "Kun", "Baby", "Mini", "Bae", "Two", "Too", "Lite"};
    private static final String[] ROOT = Stream.of(ANIMAL, FOOD, FANTASY, KAWAII, ADJ).flatMap(Stream::of).toArray(String[]::new);
    private static final String[] NOUN = Stream.of(ANIMAL, FOOD, FANTASY, KAWAII).flatMap(Stream::of).toArray(String[]::new);

    /** The joke names real players picked: crude, cocky, meme, self-roasting. */
    private static final String[] FUNNY = {"IAteUrMom", "UrMomsBF", "PoopyPants", "LagMaster", "MesoBeggar", "BuyMyStuff", "FreeMesosPls",
            "NoobSlayer", "HugeMistake", "SnailKiller", "KSerKing", "ImNotAFK", "AFKDad", "MyMomSaysNo", "HomeworkLater", "SkipSchool",
            "BigBoss", "SirFartsALot", "LilPoop", "StinkyFeet", "SweatyGamer", "TouchGrass", "NoMesosLOL", "BrokeAsHeck", "PayMeLOL",
            "StealYourDrop", "KSmeAgain", "DontKSme", "BlameLag", "WhoDisNoob", "UrNotPro", "ProAtFailing", "CantAim", "MissMissMiss",
            "SlimeHater", "ShroomRage", "IHateSnails", "PigFarmer", "OrangeShroom", "StumpLover", "BoredAtWork", "MomsCreditCard",
            "WaitForMe", "LeechMePls", "WhitescrollMe", "BoomedMyGear", "ChaosFailed", "FailScrolled", "DrinkPots", "PotionAddict",
            "SweatyPalms", "NerfMe", "OopsIDied", "DiedToSlime", "JumpQuestRage", "PQorDie", "LudiAddict", "KerningKid", "HenesysHobo",
            "FMBeggar", "ShopOnly", "HobbitFeet", "TacoBellLuv", "PizzaNinja", "CheezitKing", "DoritoDust", "BaconFreak", "HotPocket",
            "LunchLady", "GymTeacher", "MrMuscles", "FatCat", "BaldEagle", "BigNoseJoe", "HairyLegs", "ChunkyMonkey", "TinyTim",
            "GrandmasBoy", "ImmaFiringLazor", "ChuckNorris", "Leeroy", "OverNineThousand", "AllYourBase", "ZergRush",
            "TheCakeIsALie", "NumaNuma", "RickRolled", "Kekeke", "LolHax", "HaxorPwn", "UrMom", "YourDad", "SoBored",
            "NeedAGF", "NeedABF", "WifeBeater", "DrunkUncle", "BeerBelly", "SmellyPits", "BoogerEater", "ToiletLicker", "NippleTwist", "BigBallz", "SirPoopsAlot", "ButtScratcher", "Wedgie", "HairyNipples", "MoistTowel", "CrustySock", "LonelyOne", "SingleNReady", "MarryMePls", "NoGfLOL", "HatesMondays", "CoffeeBreath", "SleepyHead"};

    /** Characters players named themselves after, twisted to get past a taken name. */
    private static final String[] ANIME = {"Naruto", "Sasuke", "Itachi", "Kakashi", "Gaara", "Hinata", "Shikamaru", "Kyuubi", "Jiraiya", "Neji",
            "Vegeta", "Gohan", "Trunks", "Piccolo", "Frieza", "Rukia", "Renji", "Byakuya", "Inuyasha", "Kagome", "Sesshomaru", "Kenshin",
            "Elric", "Alphonse", "Mustang", "Ryuk", "Lelouch", "Haruhi", "Spike", "Vash", "Sephiroth", "Squall", "Tidus", "Auron", "Vivi",
            "Pikachu", "Mewtwo", "Charizard", "Gengar", "Ash", "Misty", "Kenpachi", "Hitsugaya", "Sanji", "Nami", "Ace", "Shanks", "Totoro",
            "Kirito", "Light", "Misa", "Alucard", "Dante", "Raiden", "Ryu", "Akuma", "Kratos", "Yoda", "Vader", "Eren", "Mikasa", "Levi",
            "Armin", "Tanjiro", "Nezuko", "Zenitsu", "Inosuke", "Rengoku", "Deku", "Bakugo", "Todoroki", "Gojo", "Yuji", "Megumi", "Sukuna",
            "Saitama", "Genos", "Killua", "Gon", "Hisoka", "Kurapika", "Asta", "Yuno", "Usagi", "Sailor", "Ranma", "Yusuke", "Kurama", "Hiei",
            "Edward", "Winry", "Chihiro", "Haku", "Ponyo", "Kiki", "Jiji", "Shinji", "Asuka", "Rei", "Kaneda", "Tetsuo", "Lupin",
            "Goemon", "Jotaro", "Dio", "Giorno", "Lain", "Mob", "Reigen", "Anya", "Loid", "Yor", "Frieren", "Himmel", "Mario", "Luigi", "Peach",
            "Yoshi", "Bowser", "Link", "Samus", "Megaman", "Sonic", "Tails", "Knuckles", "Shrek", "Gandalf", "Frodo", "Bilbo", "Gollum",
            "Batman", "Robin", "Joker", "Groot", "Thanos", "Loki", "Thor", "Hulk", "Elsa", "Olaf", "Simba", "Nala", "Nemo", "Dory", "Stitch",
            "Mulan", "Aladdin", "Genie", "Woody", "Buzz", "Garfield", "Snoopy", "Scooby", "Shaggy", "Homer", "Bart", "Spongebob", "Patrick",
            "Gizmo", "Yoshimitsu", "Pacman", "Tetris", "Zelda", "Ganon", "Epona", "Navi", "Kirby", "Waddle", "Jigglypuff", "Snorlax", "Eevee",
            "Vulpix", "Togepi", "Psyduck", "Bulbasaur", "Squirtle", "Lucario", "Gardevoir", "Mudkip", "Totodile", "Cyndaquil", "Chikorita"};

    /** Plain words players took as a whole name: moods, brands, snacks, things. */
    private static final String[] GENERIC = {"Happy", "Classic", "Legend", "Champ", "Doritos", "Cheetos", "Oreo", "Skittles", "Twix", "Nutella",
            "Pringles", "Snickers", "Kitkat", "Tictac", "Pepsi", "Fanta", "Sprite", "Gatorade", "Redbull", "Lego", "Nintendo", "Gameboy", "Tamagotchi",
            "Pokeball", "Joystick", "Arcade", "Pixel", "Bubblegum", "Lollipop", "Rainbow", "Sunshine", "Starlight", "Moonlight", "Twilight",
            "Thunder", "Lightning", "Blizzard", "Tornado", "Volcano", "Galaxy", "Comet", "Meteor", "Rocket", "Orbit", "Cosmo", "Nebula", "Breeze",
            "Clover", "Maple", "Willow", "Aspen", "Cedar", "Daisy", "Lily", "Rose", "Tulip", "Poppy", "Jasmine", "Ginger", "Pepper", "Basil",
            "Sage", "Olive", "Coco", "Biscuit", "Peanut", "Muffin", "Pumpkin", "Button", "Pebble", "Marble", "Crystal", "Diamond", "Ruby",
            "Sapphire", "Emerald", "Amber", "Jade", "Pearl", "Topaz", "Opal", "Onyx", "Cobalt", "Scarlet", "Indigo", "Violet", "Azure", "Ivory",
            "Samurai", "Ronin", "Shogun", "Viking", "Spartan", "Gladiator", "Pharaoh", "Sultan", "Rebel", "Maverick",
            "Ace", "Joker", "Wildcard", "Jackpot", "Lucky", "Dizzy", "Giggles", "Sparkle", "Twinkle", "Snuggles", "Cuddles", "Wiggles", "Noodles",
            "Sprinkles", "Smiley", "Grumpy", "Sleepy", "Bashful", "Dopey", "Sneezy", "Goofy", "Pluto", "Mickey", "Minnie", "Daffy", "Bugs",
            "Tweety", "Sylvester", "Felix", "Tom", "Jerry", "Spike", "Tyke", "Wally", "Waldo", "Elmo", "Grover", "Oscar", "Bert", "Ernie",
            "Kermit", "Gonzo", "Fozzie", "Animal", "Beaker", "Phoenix", "Pegasus", "Unicorn", "Mermaid", "Sorcery", "Enigma",
            "Mystery", "Riddle", "Puzzle", "Paradox", "Echo", "Mirage", "Oasis", "Sahara", "Tundra", "Glacier", "Avalanche", "Tsunami",
            "Typhoon", "Monsoon", "Zephyr", "Sirocco", "Aurora", "Solstice", "Equinox", "Midnight", "Dawn", "Dusk", "Sunset", "Sunrise", "Horizon"};

    private BotNames() {
    }

    private static final String[] WORDS = Stream.of(ADJ, ANIMAL, FOOD, FANTASY, KAWAII, SHORT, GAMER, VERB, PREFIX, FUNNY, ANIME, GENERIC).flatMap(Stream::of)
            .map(BotNames::plain).filter(w -> w.length() >= 4).toArray(String[]::new);

    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replace('0', 'o').replace('3', 'e').replace('4', 'a').replace('5', 's').replace('1', 'i').replace('7', 't');
    }

    /** No real word in it, only made-up syllables (Chogokyo, myulaeryo): no real player picks that, so an old one is replaced. */
    static boolean madeUp(String name) {
        String s = plain(name);
        for (String w : WORDS) {
            if (s.contains(w)) {
                return false;
            }
        }
        return true;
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
        return idea(r, n -> false);
    }

    /** One word first (Naruto, Doritos, Panda); when the tries are taken, two (StormGoblin, LazyGoku). Never numbers for letters or xX..Xx. */
    static String idea(Random r, java.util.function.Predicate<String> taken) {
        for (int i = 0; ; i++) {
            String n = i < ONE_WORD_TRIES ? one(r) : two(r);
            if (ok(n) && !madeUp(n) && !taken.test(n)) {
                return n;
            }
        }
    }

    private static final int ONE_WORD_TRIES = 3;

    private static String one(Random r) {
        int roll = r.nextInt(100);
        return roll < 30 ? pick(ANIME, r) : roll < 55 ? pick(GENERIC, r) : roll < 80 ? pick(NOUN, r) : roll < 92 ? pick(FUNNY, r) : roll < 96 ? pick(GAMER, r) : pick(SHORT, r);
    }

    private static String two(Random r) {
        String noun = pick(NOUN, r);
        return switch (r.nextInt(20)) {
            case 0, 1, 2, 3, 4, 5, 6, 7 -> pick(ADJ, r) + noun;
            case 8, 9, 10 -> pick(ADJ, r) + pick(ANIME, r);
            case 11, 12, 13 -> noun + pick(NOUN, r);
            case 14, 15 -> pick(PREFIX, r) + noun;
            case 16, 17 -> pick(VERB, r) + noun;
            default -> pick(ADJ, r) + pick(GENERIC, r);
        };
    }

    /** Numbers for letters or a twist (xXNarutoXx, iiPikachu, Frieza45, DaRkAnGeL): a resident with one is renamed. */
    static boolean styled(String n) {
        return n.matches(".*\\d.*") || n.startsWith("xX") || n.startsWith("oO") || n.startsWith("ii") || n.matches("x[A-Z].*x") || n.matches(".*([a-z][A-Z]){3}.*");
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
}
