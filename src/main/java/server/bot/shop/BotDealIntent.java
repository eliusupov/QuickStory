package server.bot.shop;

import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.Slots;
import server.bot.shop.BotDealFsm.Standing;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static server.bot.shop.BotDealFsm.Intent.*;

/** The one reader: a line of chat becomes one Intent and its slots. Rules first; byRule false = the model read it. */
public final class BotDealIntent {
    /** What the reader needs from the session: windowItemId and adItemId are 0 when none; botName (may be null) is cut out of the line. */
    public record Ctx(Phase phase, Role role, Standing standing, int windowItemId, int adItemId, String botName) {
        public static final Ctx NONE = new Ctx(null, null, null, 0, 0, null);

        public Ctx(Phase phase, Role role, Standing standing, int windowItemId, int adItemId) {
            this(phase, role, standing, windowItemId, adItemId, null);
        }
    }

    /** needsModel: the rules gave UNCLEAR, or CHITCHAT over two words; the later READ call may overrule only those. */
    public record Reading(Intent intent, Slots slots, boolean byRule, boolean needsModel) {
        public Reading(Intent intent, Slots slots, boolean byRule) {
            this(intent, slots, byRule, intent == UNCLEAR);
        }
    }

    private BotDealIntent() {
    }

    private static final Pattern MESOS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(million|mill|mil|k|m)?(?![a-z])", Pattern.CASE_INSENSITIVE);

    /** First amount in the text ("50k", "1.5m", "4m5", "half mil", "50,000"), -1 if none. */
    static long mesosIn(String text) {
        String t = text.replace(",", "").replaceAll("(?i)\\b\\d+\\s?(?:sec|secs|seconds?)\\b", " ").replaceAll("(?i)\\bhalf\\s*(?:a\\s*)?(?:mil|mill|million|m)\\b", "500k").replaceAll("(?i)\\b(\\d+)m(\\d{1,3})\\b", "$1.$2m");
        Matcher m = MESOS.matcher(t);
        if (!m.find()) {
            return -1;
        }
        double n = Double.parseDouble(m.group(1));
        String u = m.group(2);
        return Math.round(n * (u == null ? 1 : u.equalsIgnoreCase("k") ? 1_000 : 1_000_000));
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    private static final String AMT = "\\d+(?:[.,]\\d+)?\\s?(?:k|m|mil|mill|million|b)?";
    private static final Pattern SIGNED = p("(?:^|\\s)([+-])\\s?(" + AMT + ")(?=\\s|$)");
    private static final Pattern LESS = p("(" + AMT + ")\\s?(?:less|lower|off|down|cheaper|under|below)\\b|\\b(?:minus|knock off|take off|cut|drop|less)\\s(" + AMT + ")");
    private static final Pattern MORE = p("\\b(?:add|plus|extra|another)\\s(" + AMT + ")|(" + AMT + ")\\s?(?:more|extra|higher|up|over)\\b");
    private static final Pattern QTY = p("(?<![\\w.])x\\s?(\\d+)\\b|(?<![\\w.])(\\d+)\\s?x\\b|(?<![\\w.])(\\d+)\\s?(?:pcs?|pieces?|stacks?|of them|of those|of it)\\b|\\bqty\\s?(\\d+)");
    private static final Pattern CTXN = p("\\b(?:lv|lvl|level|fm|ch|cc|channel|room|rm|req|map)\\s?\\d+\\b|\\b\\d+\\s?(?:min|mins|minutes?|sec|secs|seconds?|hrs?)\\b");
    private static final Pattern ALL = p("\\b(?:take|buy|get|for|want|need|of|have|got)\\s(?:all|everything|the lot)\\b|\\ball of (?:them|it|those|that)\\b|\\bwhole stack\\b|^all$|\\beverything\\b|\\b(?:take|buy|get) (?:em|them|it) all\\b");
    private static final Pattern FIN = p("\\b(?:final|finals|thats it|thats all|thats my (?:max|final|limit)|max|min|last offer|last price|lowest|rock bottom|bottom price|firm|fixed|nn|nonego|no nego|no haggle\\w*|non ?negotiable|cant go (?:any )?(?:higher|lower|up|down|more)|wont go (?:any )?(?:higher|lower)|not going (?:higher|lower)|no (?:higher|lower)|all i (?:have|got)|take it or leave it|or no deal|or nothing|my limit|top price|thats the most|most i can)\\b");
    private static final Pattern EACH = p("\\b(?:ea|each|per|apiece|per pc|a piece)\\b");
    private static final Pattern NET = p("\\b(?:after tax|aftertax|after fee|plus tax|net|with tax|incl tax|net of tax|post tax)\\b");
    private static final Pattern SPLIT = p("\\b(?:meet in (?:the )?middle|halfway|half way|split(?: the difference)?|in the middle|middle|fifty fifty)\\b|\\b50/50\\b");
    private static final Pattern SUFFIX = p("k|m|b|mil|mill|million|bil");
    private static final Pattern DECIMAL = p("\\d+(?:\\.\\d+)?");
    private static final Set<String> BARE_FILL = Set.of("ok", "okay", "obo", "final", "mesos", "meso", "pls", "plz", "ill", "do", "give", "offer", "is", "it", "for", "how", "about",
            "hows", "whats", "what", "at", "deal", "max", "min", "ea", "each", "a", "my", "no", "nah", "sure", "yes", "k", "firm", "lowest", "last", "price",
            "more", "please", "least", "atleast", "i", "want", "need", "then");
    private static final Set<String> BARE_AFTER = Set.of("mesos", "meso", "mes", "final", "ea", "each", "obo", "max", "min", "firm");
    private static final Set<String> BARE_BEFORE = Set.of("offer", "give", "pay", "do", "about", "at", "is", "offering", "ill", "final", "max", "min", "for", "to", "of", "nn");
    private static final Pattern PRICE_TALK = p("\\b(?:how much|price|pc|cost|take|buy|got|have|any)\\b");

    private static final Set<String> STOP = Set.copyOf(List.of("the", "a", "an", "ur", "your", "yours", "my", "mine", "me", "u", "you", "ya", "i", "im", "ill", "id", "ive", "its", "it", "thats", "that",
            "this", "these", "those", "one", "of", "for", "to", "too", "in", "on", "at", "is", "are", "was", "be", "do", "does", "did", "would", "will", "can", "could", "may", "should",
            "wanna", "wana", "want", "need", "have", "has", "got", "get", "buy", "buying", "sell", "selling", "wts", "wtb", "wtt", "s>", "b>", "t>", "w>", "lf>", "lf", "looking", "bought",
            "how", "much", "many", "what", "whats", "wat", "wut", "which", "where", "who", "when", "why", "any", "some", "anything", "something", "anyone", "any1", "anybody", "more", "less",
            "lower", "higher", "cheaper", "pls", "plz", "please", "show", "see", "lemme", "let", "look", "put", "take", "give", "gimme", "spare", "free", "gift", "also", "add", "plus",
            "and", "or", "but", "then", "so", "if", "only", "just", "still", "really", "very", "about", "ok", "okay", "k", "kk", "yes", "yep", "yea", "yeah", "sure", "fine", "deal", "done",
            "sold", "accept", "ty", "thx", "thanks", "no", "nah", "nope", "not", "dont", "cant", "wont", "final", "firm", "fixed", "nn", "max", "min", "lowest", "last", "price", "prices",
            "pc", "co", "obo", "bo", "nego", "negotiable", "ea", "each", "per", "net", "tax", "after", "mesos", "meso", "mes", "hi", "hey", "hello", "yo", "sup", "there", "here", "now",
            "again", "trade", "invite", "inv", "open", "use", "stats", "stat", "slots", "slot", "all", "everything", "come", "go", "cc", "fm", "ch", "ad", "shop", "stall", "mil", "mill",
            "million", "m", "b", "sb", "aw", "x", "pcs", "pc", "tell", "link", "got", "gots", "with", "from", "by", "up", "out", "off", "down", "over", "same", "other", "another",
            "thi", "plu", "ye", "nice", "funny", "cool", "great", "lol", "lmao", "haha", "omg", "wow", "was", "such", "noob", "ones", "stuff", "things", "item", "items", "offer", "swap", "even", "straight", "exchange", "half", "middle", "split", "me", "us", "we"));
    private static final Set<String> INNER_STOP = Set.of("pls", "plz", "please", "ok", "okay", "thx", "ty", "hi", "hey", "hello", "trade", "me", "u", "ur", "my", "i", "im", "ill", "ya", "you");

    private static final Pattern AD = p("(?:^|\\s)(?:[sbtw]|lf)\\s?>|\\b(?:wts|wtb|wtt|wtts)\\b|\\b(?:anyone|any1|anybody|who)\\s+(?:selling|sell|got|have|buying|buy|has)\\b|^(?:selling|buying|lf|looking for)\\b");
    private static final Pattern PC = p("^(?:pc|price check)\\b");
    private static final Pattern BARE_OFFERS = p("^(?:(?:any|got any|no|so|hm+|pls|plz|ok|hey|hi) )*(?:offers?|c/o|co|bids?)(?: (?:pls|plz|anyone|anybody|any|ppl|people|now|here|me|u))?$");
    /** A bare "u first": at a seller whose item is already in, it asks for the mesos. */
    static final String MESOS_FIRST = "mesos_first";
    /** "show me the item first", "put it in first": who puts in first, which a window makes safe; no trust, loan, test or GM talk. */
    static final String SHOW_FIRST = "show_first";
    private static final Pattern SCAMMY = p("\\b(?:trust|pay|drop|give|lend|loan|borrow|test|try|hold|check|return|back|double|half|gm|admin|staff|moderator|won|win|winner)\\b");
    private static final Pattern U_FIRST = p("(?:(?:ok|so|then) )?(?:u|you|ur) (?:go )?(?:first|1st)(?: (?:pls|plz|please|then|ok|bro))?");
    private static final Pattern TRUST_RE = p("\\b(?:trust|(?:u|you|ur) (?:go )?(?:first|1st)|go first|give first|send first|pay (?:u |you )?(?:after|later)|ill pay (?:u |you )?(?:after|later)|drop (?:the )?(?:trade|first)|(?:put|drop|send|trade|item|items|mesos?) .*\\bfirst\\b|half now|half first|lend|loan|borrow|let me (?:test|try|check|hold|borrow)|lemme (?:test|try|check)|test it|give (?:it |u |you )?back|return|double|im (?:a )?(?:gm|admin|staff|moderator)|admin|u won|you won|u win|you win|winner)\\b");
    private static final Set<String> ACCEPT_CORE = Set.of("ok", "okay", "k", "kay", "okie", "yes", "yep", "yup", "ya", "yea", "yeah", "ye", "sure", "fine", "alright", "aight", "deal", "done", "sold", "accept", "accepted", "agreed", "bet");
    private static final Set<String> ACCEPT_TAIL = Set.of("pls", "plz", "please", "thx", "ty", "thanks", "then", "now", "gl", "bro", "m8", "np", "sir", "it", "its", "a", "go", "ahead", "lets", "do", "i", "u");
    private static final Pattern ACCEPT_PHRASE = p("^(?:(?:ok|okay|k|yes|ya|sure|alright|deal)\\s+)?(?:(?:ill|i will) (?:take|buy) (?:it|that)|lets (?:do it|go|deal)|sounds (?:good|fair|fine|ok|okay)|go ahead|do it|take it|its a deal|i take it|take that|buy it|ill buy|(?:i )?(?:want|need) (?:that|it|this|one)|(?:ill|i will|i ll|ima|id) (?:take|buy|get) (?:this|them|one)|(?:buying|taking) (?:that|it|this))$");
    private static final Set<String> THANKS_CORE = Set.of("ty", "thx", "thanks", "thank", "tyvm", "tysm", "thnx", "thankyou", "cheers", "np", "tyy");
    private static final Set<String> THANKS_TAIL = Set.of("you", "u", "so", "much", "very", "a", "lot", "alot", "gl", "bro", "m8", "mate", "man", "sir", "again", "for", "the", "trade", "deal", "bye", "cya", "nice", "good", "pls");
    private static final Pattern CANCEL_RE = p("\\b(?:cancel|nvm|nevermind|never mind|nm|forget it|forget about it|fgt|nty|no ty|no thx|no thanks|no thank you|bye|byee|cya|gtg|g2g|gotta go|got to go|not interested|dont want it|changed my mind|im out|im done|dont need it|leave it|nah im good|no im good)\\b");
    private static final Pattern WAIT_RE = p("\\b(?:sec|secs|wait|wait up|hold on|hold up|hold it|brb|afk|one moment|moment|hang on|hang tight|bear with me|just a (?:sec|min)|a (?:sec|min|moment)|\\d+ ?(?:sec|secs|min|mins|minutes)|dont sell|dont go|dont leave|dont log|stay there|coming|omw|on my way|ill get)\\b");
    private static final Pattern COME_SHOP_RE = p("\\b(?:come|go) (?:(?:to |at |in )?(?:ch|channel|fm|cc|room) ?\\d+ ?){0,3}(?:and |n )?(?:buy|get|take|pick)\\b|\\bbuy (?:it )?(?:from|at|in) my (?:shop|store|stall)\\b|\\bcome to my (?:shop|store|stall)\\b");
    private static final Pattern IN_SHOP_RE = p("\\b(?:in|at|from) my (?:shop|store|stall)\\b|\\b(?:i have|ive got|i got|ive) (?:a |my )?(?:shop|store|stall)\\b|\\bmy (?:shop|store|stall) (?:is )?open\\b");
    private static final Pattern ASK_PAY_RE = p("\\bwheres?(?: is)? (?:the |ur |my )?(?:money|mesos?|pay(?:ment)?)\\b|\\b(?:u|you) (?:gonna|going to|gunna|will) pay\\b|\\bpay (?:me|up)\\b|^(?:money|mesos?|pay)\\s?\\?$");
    private static final Pattern WHERE_RE = p("\\b(?:where|wher|whr|wheres)\\b.*\\b(?:u|you|r u|are u|ur)\\b|\\bwheres? (?:the|ur)\\b|\\b(?:which|what|wat) (?:ch|channel|fm|room|map|cc)\\b|\\b(?:come|meet|go|join|cc|come to) (?:to |at |in |me )?(?:fm|ch|channel|room|here|there|cc|map)\\b|^cc\\b|\\bcc \\d|\\bfm ?\\d|\\bch ?\\d|\\bchannel ?\\d|\\broom ?\\d|\\bmeet (?:me )?(?:in|at)\\b(?! (?:the )?middle)|\\bcome here\\b|\\bcome to me\\b|^where$|^wher$");
    private static final Pattern INVITE_RE = p("\\b(?:trade|invite|inv|trademe)\\b");
    private static final Pattern SWAP_RE = p("\\b(?:swap|swaps|1:1|1 ?for ?1|1 to 1|exchange|trade (?:u|you)|trade for|even swap|straight swap|straight up)\\b|\\b(?:ur|your)\\b.*\\bfor (?:my|mine)\\b|\\bmy\\b.*\\bfor (?:ur|your)\\b");
    private static final Pattern EVEN = p("^(?:even|straight|evens)$");
    private static final Pattern GIFT_V = p("\\b(?:gimme|give me|give us|^give|can i have|could i have|may i have|(?:can|could|may) i get|give (?:some|a|an|my|ur)|spare|donate|for free|free|gift|send me|can u give|pls give|(?:need|want) (?:some )?(?:mesos?|money|mil))\\b");
    private static final Pattern MONEYW = p("\\b(?:mesos?|money|cash|mil|bucks)\\b");
    private static final Pattern WHAT = p("\\b(?:what|wat|wut|whats|whatcha)\\b.*\\b(?:sell|selling|got|have|buy|buying|need|looking for|lf)\\b|\\b(?:got|have|any) (?:anything|something|stuff|items?|good stuff)\\b|\\banything (?:for me|to sell|good|for sale)\\b|\\bwhat(?:s| is) for sale\\b|\\b(?:u|you) (?:need|want) (?:anything|something)\\b|\\blooking for anything\\b|\\bur (?:list|stock)\\b");
    private static final Pattern WHAT_BOT_SELLS = p("\\b(?:sell|selling|got|have)\\b");
    private static final Pattern SHOW = p("^(?:pls |plz )?(?:can u |could u |can you |lemme |let me )?(?:show|put|link|see|look)\\b|^(?:lemme|let me|can i|could i) (?:see|look)\\b|\\bstats?\\b|^(?:any |what |wat |whats |what is the |whats the )?(?:lvl|level|lv|req|job|slots?|scrolled|white scrolled|hammer\\w*|chaos\\w*|clean)$|\\b(?:how many|what) slots\\b|\\bwho made\\b");
    /** The spec of an ASK_STATS: which part of the item he asks about (anything else = the stats). */
    static final String SLOTS = "slots", LEVEL = "level";
    private static final Pattern SHOW_LEAD = p("^(?:pls |plz )?(?:can u |could u |can you |lemme |let me )?(?:show|put|link|see|look)\\b|^(?:lemme|let me|can i|could i) (?:see|look)\\b");
    private static final Pattern STATS_Q = p("\\bstats?\\b|^(?:any |what |wat |whats |what is the |whats the |is it )?(?:lvl|level|lv|req|job|slots?|scrolled|clean)$|\\b(?:how many|what) slots\\b|\\bslots? left\\b|\\bhow many att\\b");
    private static final Pattern FACT_Q = p("\\bwhat (?:%|percent)\\b|%\\s?did\\b|\\bchaos ?d\\b|\\bwhite scrolled\\b|\\bhammer(?:ed|d)\\b|\\bwho made\\b");
    private static final Pattern MORE_Q = p("\\b(?:any ?more|anymore|(?:got|have) more|more left)\\b");
    private static final Pattern PRICEW = p("\\b(?:how much|hw much|price|prices|cost|pc|c/o|co|obo|b/o|bo|offer|what (?:do )?(?:u|you) want|whats (?:ur|the) (?:price|offer|c/o|co)|ur price)\\b");
    private static final Pattern STOCK = p("\\bhow many\\b|\\bany ?more\\b|\\bgot more\\b|\\bhave more\\b|\\bstill (?:selling|have|got|there|avail\\w*|for sale|up)\\b|\\bstock\\b|^got any$|^any$|\\bgot any\\b");
    private static final Pattern TAKE = p("\\b(?:take|buy|get|need|want|only|just|make it|change to|qty)\\b");
    private static final Pattern ADD = p("^(?:also|and|plus|add)\\b|\\b(?:also|and also) (?:the|ur|my|a|an|add)\\b|\\badd (?:the|ur|my|a|an)\\b");
    private static final Pattern DROP = p("\\b(?:drop|remove|take out|without|skip|forget)\\s+(?:the |that |ur |it )|\\b(?:the )?other one\\b|\\bwrong (?:one|item)\\b|\\bnot (?:that|this) one\\b|\\bnot (?:the |ur )");
    private static final Pattern REJECT_RE = p("^(?:no|nah|nope|naw|pass)\\b|\\bno deal\\b|\\btoo (?:much|expensive|dear|high|low|cheap|little|pricey|poor)\\b|\\boverpriced\\b|\\brip ?off\\b|\\b(?:lower|less|cheaper|discount|nego|negotiable|lowest|last price|best price|cant afford|thats a lot|thats alot|not enough|meh|too much)\\b|\\bnot ok\\b");
    private static final Pattern SELLER = p("\\b(?:i|ive|ill|im|we)\\s+(?:got|have|selling|sell|gonna sell|am selling)\\b|^(?:got|have) \\w+ (?:for|at)\\b|\\bmy \\w+");
    private static final Pattern BUYER = p("\\b(?:i|ill|im|id)\\s+(?:want|need|buy|buying|looking|wanna buy|take)\\b|\\b(?:u|you) (?:got|have|sell|selling)\\b|\\bdo u have\\b|^(?:got|any|have) ");

    /** The rule reading of one line; needsModel marks what the model may reread. */
    public static Reading read(String text, Ctx ctx) {
        Ctx c = ctx == null ? Ctx.NONE : ctx;
        String t = unname(text == null ? "" : text, c);
        Reading r = once(t, c);
        if (r.intent() == UNCLEAR || r.intent() == CHITCHAT) {
            String rest = t.trim().replaceFirst("^\\S+\\s+", "");
            if (!rest.isBlank() && !rest.equals(t.trim())) {
                Reading r2 = once(rest, c);
                if (r2.intent() != UNCLEAR && r2.intent() != CHITCHAT) {
                    r = r2;
                }
            }
        }
        boolean model = r.intent() == UNCLEAR || r.intent() == CHITCHAT && t.trim().split("\\s+").length > 2;
        return new Reading(r.intent(), r.slots(), true, model);
    }

    private static String unname(String text, Ctx ctx) {
        if (ctx.botName() != null && !ctx.botName().isBlank()) {
            return text.replaceAll("(?i)\\b" + Pattern.quote(ctx.botName()) + "\\b[,:]?", " ").trim();
        }
        String[] f = text.trim().split("\\s+", 2);
        return f.length == 2 && f[0].matches("[A-Za-z0-9_]*[a-z][A-Z][A-Za-z0-9_]*[,:]?") ? f[1] : text;
    }

    /** One line cut into its slots; the intent comes from the cascade in once. */
    private static final class V {
        final String raw;
        final boolean ad; // an ad's bare numbers are quantities
        final String p;
        final boolean q;
        long amount, delta;
        int qty;
        boolean all, each, net, split, fin;
        List<String> spec;
        String item;
        final List<String> words = new ArrayList<>();

        V(String raw, boolean ad) {
            this.raw = raw;
            this.ad = ad;
            this.q = raw.contains("?");
            String s = BotTradeParse.toBot(raw).replaceAll("[<>]{2,}", " ").replaceAll("[^a-z0-9.,%+\\-/>:@_ ]", " ");
            s = s.replaceAll("(?<!\\d)[.,]|[.,](?!\\d)", " ").replaceAll("\\+(?!\\d)", " plus ").replaceAll("-(?!\\d)|(?<=\\w)-(?=\\d)", " ");
            this.p = s.replaceAll("\\s+", " ").trim();
            this.words.addAll(Arrays.asList(p.isEmpty() ? new String[0] : p.split(" ")));
            cut();
        }

        private void cut() {
            String rest = " " + p + " ";
            Matcher m = SIGNED.matcher(rest);
            while (m.find() && delta == 0) {
                long v = money(m.group(2));
                if (v > 0) {
                    delta = m.group(1).equals("-") ? -v : v;
                    rest = rest.substring(0, m.start()) + " " + rest.substring(m.end());
                }
            }
            if (delta == 0) {
                delta = -relative(LESS, rest);
                if (delta != 0) {
                    rest = LESS.matcher(rest).replaceFirst(" ");
                }
            }
            if (delta == 0) {
                delta = relative(MORE, rest);
                if (delta != 0) {
                    rest = MORE.matcher(rest).replaceFirst(" ");
                }
            }
            fin = FIN.matcher(rest).find();
            each = EACH.matcher(rest).find();
            net = NET.matcher(rest).find();
            split = SPLIT.matcher(rest).find();
            all = ALL.matcher(rest).find();
            spec = BotTradeParse.spec(rest);
            rest = SPLIT.matcher(CTXN.matcher(rest).replaceAll(" ")).replaceAll(" ");
            Matcher q = QTY.matcher(rest);
            while (q.find()) {
                for (int i = 1; i <= 4; i++) {
                    if (q.group(i) != null && qty == 0) {
                        qty = Integer.parseInt(q.group(i));
                    }
                }
            }
            rest = BotTradeParse.SPEC.matcher(QTY.matcher(rest).replaceAll(" ")).replaceAll(" ");
            List<String> tk = BotTradeParse.tokens(rest);
            List<String> left = new ArrayList<>();
            List<Integer> bare = new ArrayList<>();
            for (int i = 0; i < tk.size(); i++) {
                String t = tk.get(i), next = i + 1 < tk.size() ? tk.get(i + 1) : "";
                long v = BotTradeParse.price(t, next);
                if (v > 0) {
                    amount = amount == 0 ? v : amount;
                    i += t.equals("half") || DECIMAL.matcher(t).matches() && SUFFIX.matcher(next).matches() ? 1 : 0;
                } else if (t.matches("\\d{1,9}")) {
                    bare.add(left.size());
                    left.add(t);
                } else if (!t.matches("[+-]?\\d.*") && !t.startsWith("_") && !t.equals(",") && !t.equals("plus") && !t.matches(SUFFIX.pattern())) {
                    left.add(t);
                }
            }
            bare(left, bare);
            List<String> w = new ArrayList<>();
            for (String t : left) {
                if (!t.matches("\\d+")) {
                    w.add(t);
                }
            }
            item = itemText(w);
        }

        private void bare(List<String> left, List<Integer> bare) {
            boolean priceTalk = PRICE_TALK.matcher(p).find();
            boolean onlyNum = bare.size() == 1 && left.stream().filter(t -> !t.matches("\\d+")).allMatch(BARE_FILL::contains);
            for (int idx : bare) {
                long n = Long.parseLong(left.get(idx));
                String prev = idx > 0 ? left.get(idx - 1) : "", next = idx + 1 < left.size() ? left.get(idx + 1) : "";
                boolean money = amount == 0 && delta == 0 && n > 0 && (!ad && onlyNum || n >= 1000 || BARE_AFTER.contains(next) || !ad && BARE_BEFORE.contains(prev) && !(prev.equals("for") && priceTalk));
                if (money) {
                    amount = mesosIn(left.get(idx));
                } else if (qty == 0 && n > 0) {
                    qty = (int) Math.min(n, Integer.MAX_VALUE);
                }
            }
        }

        private static long money(String a) {
            List<String> t = BotTradeParse.tokens(a);
            for (int i = 0; i < t.size(); i++) {
                long v = BotTradeParse.price(t.get(i), i + 1 < t.size() ? t.get(i + 1) : "");
                if (v > 0) {
                    return v;
                }
                if (t.get(i).matches("\\d{4,9}")) {
                    return mesosIn(t.get(i));
                }
            }
            return 0;
        }

        private static long relative(Pattern re, String rest) {
            Matcher m = re.matcher(rest);
            while (m.find()) {
                for (int i = 1; i <= m.groupCount(); i++) {
                    if (m.group(i) != null && money(m.group(i)) > 0) {
                        return money(m.group(i));
                    }
                }
            }
            return 0;
        }

        /** The item words between the first and last word that is not filler. */
        private static String itemText(List<String> w) {
            int a = 0, b = w.size();
            while (a < b && STOP.contains(w.get(a))) {
                a++;
            }
            while (b > a && STOP.contains(w.get(b - 1))) {
                b--;
            }
            List<String> out = new ArrayList<>();
            for (String t : w.subList(a, b)) {
                if (!INNER_STOP.contains(t)) {
                    out.add(t);
                }
            }
            return out.isEmpty() ? null : String.join(" ", out);
        }

        boolean money() {
            return amount > 0 || delta != 0;
        }

        /** Pronouns and "the one in ur ad": the window item, else the ad's item (ad first when he says ad / shop). */
        String itemOr(Ctx c) {
            return itemOr(c, false);
        }

        /** any: no pronoun needed, a question about the deal's one item without naming it. */
        String itemOr(Ctx c, boolean any) {
            if (item != null) {
                return item;
            }
            boolean ref = p.matches(".*\\b(?:it|that|this|these|those|one|ones|ad|shop|stall)\\b.*");
            boolean ad = p.matches(".*\\b(?:ad|shop|stall)\\b.*");
            int id = ad ? (c.adItemId() != 0 ? c.adItemId() : c.windowItemId()) : (c.windowItemId() != 0 ? c.windowItemId() : c.adItemId());
            return (ref || any) && id != 0 ? String.valueOf(id) : null;
        }

        String specText(String itemText) {
            return !spec.isEmpty() ? String.join(",", spec) : itemText != null ? Slots.ANY : null;
        }

        Slots slots(String itemText, Side side, long amt) {
            return new Slots(itemText, all ? 0 : qty, all, amt, each, net, fin, split, delta, side, specText(itemText));
        }

        Slots slots(Ctx c, Side side) {
            return slots(itemOr(c), side, amount);
        }

        Slots ask(Ctx c) {
            return slots(itemOr(c, true), null, amount);
        }
    }

    private static Reading r(Intent intent, Slots s) {
        return new Reading(intent, s, true);
    }

    private static Reading r(Intent intent) {
        return new Reading(intent, Slots.NONE, true);
    }

    private static boolean words(V v, Set<String> core, Set<String> tail, int max) {
        boolean hit = false;
        if (v.words.isEmpty() || v.words.size() > max) {
            return false;
        }
        for (String w : v.words) {
            String c = w.replaceAll("(.)\\1+", "$1");
            if (core.contains(w) || core.contains(c)) {
                hit = true;
            } else if (!tail.contains(c)) {
                return false;
            }
        }
        return hit;
    }

    private static Reading once(String text, Ctx c) {
        V v = new V(text, false);
        String p = v.p;
        if (!p.matches(".*[a-z0-9].*") || p.matches("[a-z]{4,}") && !p.matches(".*[aeiouy].*")) {
            return r(UNCLEAR);
        }
        if (PC.matcher(p).find()) {
            return r(ASK_PRICE, v.slots(v.itemOr(c, true), Side.PRICE_CHECK, v.amount));
        }
        if (BARE_OFFERS.matcher(p).matches()) {
            return r(WANT_OFFERS, v.ask(c));
        }
        String plain = BotTradeParse.normalize(text);
        boolean prefixed = plain.matches("^(?:[sbtw]|lf) ?>.*|^(?:wts|wtb|wtt)\\b.*");
        if (!prefixed && TRUST_RE.matcher(plain).find()) {
            String spec = U_FIRST.matcher(plain).matches() ? MESOS_FIRST : SCAMMY.matcher(plain).find() ? null : SHOW_FIRST;
            return spec == null ? r(TRUST_FIRST) : r(TRUST_FIRST, new Slots(null, 0, false, 0, false, false, false, false, 0, null, spec));
        }
        if (AD.matcher(p).find()) {
            return ad(text, v, c);
        }
        if (!v.money() && (words(v, ACCEPT_CORE, ACCEPT_TAIL, 3) || ACCEPT_PHRASE.matcher(p).matches())) {
            return r(ACCEPT);
        }
        if (words(v, THANKS_CORE, THANKS_TAIL, 5)) {
            return r(THANKS);
        }
        if (!v.money() && WAIT_RE.matcher(p).find()) {
            return r(WAIT);
        }
        if (GIFT_V.matcher(p).find()) {
            if (MONEYW.matcher(p).find() || v.money() && v.item == null) {
                return r(BEG_MESOS, v.slots(null, null, v.amount));
            }
            if (!v.money()) {
                return r(ASK_GIFT, v.slots(v.itemOr(c), null, 0));
            }
        }
        if (CANCEL_RE.matcher(p).find()) {
            return r(CANCEL);
        }
        if (COME_SHOP_RE.matcher(p).find() || !v.money() && IN_SHOP_RE.matcher(p).find()) {
            return r(COME_SHOP, v.slots(c, null));
        }
        if (ASK_PAY_RE.matcher(p).find()) {
            return r(ASK_PAY);
        }
        if (WHERE_RE.matcher(p).find()) {
            return r(WHERE);
        }
        if (!v.money() && !p.startsWith("put ") && (p.matches(".*\\btrade me\\b.*") || INVITE_RE.matcher(p).find() && v.words.size() <= 5 && !p.contains(" for ") && !SWAP_RE.matcher(p).find())) {
            return r(INVITE_ME);
        }
        boolean offersHis = v.item != null && p.matches(".*\\b(?:i have|i got|ive got|my)\\b.*") && p.matches(".*\\b(?:trade|swap)\\b.*"); // "i have a work glove, trade + 200k?": his item (and mesos) for mine
        if (SWAP_RE.matcher(p).find() || EVEN.matcher(p).matches() || p.matches(".*\\btrade\\b.* for .*") && v.words.size() >= 4 || offersHis) {
            long top = v.delta > 0 ? v.delta : v.amount >= 1000 ? v.amount : 0;
            return r(SWAP, v.slots(v.itemOr(c), null, top));
        }
        if (WHAT.matcher(p).find() && !v.money()) {
            return r(ASK_WHAT, v.slots(null, WHAT_BOT_SELLS.matcher(p).find() ? Side.BUY : Side.SELL, 0));
        }
        if (!v.money() && v.words.size() <= 7 && FACT_Q.matcher(p).find()) {
            return r(ASK_FACT, v.ask(c));
        }
        if (!v.money() && v.words.size() <= 6 && !SHOW_LEAD.matcher(p).find() && STATS_Q.matcher(p).find()) {
            String kind = p.contains("slot") ? SLOTS : p.matches(".*\\b(?:lvl|level|lv|req|job)\\b.*") ? LEVEL : null;
            return r(ASK_STATS, new Slots(v.itemOr(c, true), 0, false, 0, false, false, false, false, 0, null, kind));
        }
        if (!v.money() && SHOW.matcher(p).find()) {
            return r(ASK_SHOW, v.ask(c));
        }
        if (v.money() || v.split) { // "meet in the middle" alone is an offer at his last number
            return r(OFFER, v.slots(c, null));
        }
        if (v.all || v.qty > 0 && TAKE.matcher(p).find() && !PRICEW.matcher(p).find()) {
            return r(PRICEW.matcher(p).find() || STOCK.matcher(p).find() ? ASK_PRICE : SET_QTY, v.slots(c, null));
        }
        if (ADD.matcher(p).find() && v.item != null) {
            return r(ADD_ITEM, v.slots(v.item, null, 0));
        }
        if (DROP.matcher(p).find()) {
            return r(DROP_ITEM, v.slots(c, null));
        }
        if (REJECT_RE.matcher(p).find() && (v.words.size() <= 6 || p.matches("^(?:no|nah|nope)\\b.*"))) {
            return r(REJECT);
        }
        if (MORE_Q.matcher(p).find()) {
            return r(ASK_MORE, v.ask(c));
        }
        if (PRICEW.matcher(p).find() || STOCK.matcher(p).find()) {
            return r(ASK_PRICE, v.ask(c));
        }
        if (v.item == null && v.words.size() <= 6 && v.spec.stream().anyMatch(t -> t.endsWith(" att") || t.endsWith(" slots") || t.equals("clean"))) {
            return r(CLAIM, new Slots(null, 0, false, 0, false, false, false, false, 0, null, String.join(",", v.spec)));
        }
        Reading named = named(v, c);
        if (named != null) {
            return named;
        }
        return r(CHITCHAT);
    }

    /** S> B> T> wts wtb lines: the first item of the line, priced or not. */
    private static Reading ad(String text, V whole, Ctx c) {
        V v = whole;
        for (String part : BotTradeParse.toBot(text).split("[,;]")) {
            V one = new V(part, true);
            if (one.item != null) {
                v = one;
                break;
            }
        }
        List<Order> os = BotTradeParse.parse(text, false);
        Order o = os.isEmpty() ? null : os.get(0);
        Side side = o != null ? o.side() : whole.p.matches(".*(?:^|\\s)b>.*|.*\\b(?:wtb|buying|lf|looking for)\\b.*") ? Side.BUY : whole.p.matches(".*(?:^|\\s)t>.*|.*\\bwtt\\b.*") ? Side.TRADE : Side.SELL;
        long amount = v.amount > 0 ? v.amount : o != null ? o.price() : 0;
        if (o != null && o.target().percent() > 0 && v.spec.stream().noneMatch(s -> s.endsWith("%"))) {
            v.spec.add(o.target().percent() + "%");
        }
        v.each |= o != null && o.each();
        if (v.qty == 0 && o != null) {
            v.qty = o.qty();
        }
        return r(NAME_ITEM, v.slots(v.item != null ? v.item : v.itemOr(c), side, amount));
    }

    private static final Pattern ABOUT_YOU = p("\\b(?:are|r)\\s+(?:you|u|ya)(?:\\s+(?:btw|now|rn|anyway))?\\s*\\??$");

    /** A line that names an item and nothing else: "i got ilbis", "got ilbi?", "ur gfa", "i want a spear". */
    private static Reading named(V v, Ctx c) {
        String item = v.itemOr(c);
        if (item != null && ABOUT_YOU.matcher(v.p).find()) { // "what level are you": a question about him, not a hat called Level
            return null;
        }
        if (item == null) {
            return !v.spec.isEmpty() && p("\\bones?\\b").matcher(v.p).find() ? r(NAME_ITEM, v.slots(null, null, 0)) : null;
        }
        Side side = SELLER.matcher(v.p).find() ? Side.SELL : BUYER.matcher(v.p).find() || v.q ? Side.BUY : null;
        boolean ref = item.matches("\\d+");
        if (!ref && !resolves(item)) {
            return null;
        }
        return r(NAME_ITEM, v.slots(item, side, 0));
    }

    /** Every word is one the lexicon knows (no typo fixing: chat must not become an item) and the parser reads a target from it. */
    private static boolean resolves(String item) {
        for (String w : item.split(" ")) {
            if (w.length() < 2 || !BotTradeParse.known(w)) {
                return false;
            }
        }
        for (Order o : BotTradeParse.parse("wtb " + item, true)) {
            if (o.target().cat() == BotOrders.Cat.SCROLL || o.target().ids().size() > 0 && o.target().ids().size() <= 8 || o.target().cat() != BotOrders.Cat.UNKNOWN && (o.target().cat() != BotOrders.Cat.NONE || !item.contains(" ") && !o.target().ids().isEmpty())) {
                return true;
            }
        }
        return false;
    }
}
