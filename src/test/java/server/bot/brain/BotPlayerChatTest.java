package server.bot.brain;

import client.Character;
import client.Job;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.Server;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotSim;
import server.bot.party.BotRecruit;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a real player says to bots on a map, no network: the model is a stub that counts its calls. */
class BotPlayerChatTest {
    static final int TOWN = 100000000;
    private static BotLlmGateway wasGw;
    private static BotBrainLlm.Backend wasBackend;
    BotSim s;
    Character me;
    final AtomicInteger llm = new AtomicInteger();
    final List<Bot> bots = new ArrayList<>();

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        wasGw = BotBrainLlm.gateway;
        wasBackend = BotBrainLlm.backend;
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotBrainLlm.gateway = wasGw;
        BotBrainLlm.backend = wasBackend;
        BotVoice.live = true;
    }

    @BeforeEach
    void setUp() throws Exception {
        s = new BotSim(true, TOWN, new Point(100, 274), new Point(0, 274), Job.BOWMAN, 25);
        s.self.leader = null;
        bots.add(s.self);
        me = s.player(2, new Point(0, 274));
        me.setLevel(25);
        var c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        var world = Server.getInstance().getWorld(0);
        Mockito.when(world.createParty(Mockito.any())).thenAnswer(i -> new Party(50 + ((PartyCharacter) i.getArgument(0)).getId(), i.getArgument(0)));
        BotConvo.clear();
        BotRecruit.clear();
        BotBrainLlm.gateway = new BotLlmGateway(System::currentTimeMillis);
        BotBrainLlm.backend = (sys, user, tokens, ms) -> {
            llm.incrementAndGet();
            return "{\"action\":\"say\",\"arg\":\"\",\"say\":\"yo wassup\"}";
        };
    }

    @AfterEach
    void tearDown() throws Exception {
        if (s == null || me == null) {
            return;
        }
        for (Bot b : bots) {
            InviteCoordinator.removeInvite(InviteType.PARTY, b.bot().getId());
        }
        InviteCoordinator.removeInvite(InviteType.PARTY, me.getId());
        s.close();
    }

    Bot bot(int id, String name, int x, int level) throws Exception {
        Bot b = s.addBot(id, name, new Point(x, 274), Job.BOWMAN, level);
        b.leader = null;
        bots.add(b);
        return b;
    }

    void say(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
    }

    List<byte[]> packets() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(Packet::getBytes).toList();
    }

    String text(byte[] p) {
        return new String(p, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    /** Ids of the characters that spoke in map chat to the player. */
    Set<Integer> speakers() {
        Set<Integer> out = new TreeSet<>();
        for (byte[] p : packets()) {
            if (BotSim.opcode(p) == SendOpcode.CHATTEXT.getValue()) {
                out.add((p[2] & 0xFF) | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24);
            }
        }
        return out;
    }

    boolean heard(String part) {
        return packets().stream().anyMatch(p -> text(p).contains(part));
    }

    boolean invited() {
        return InviteCoordinator.hasInvite(InviteType.PARTY, me.getId());
    }

    void waitFor(java.util.function.BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 100 && !ok.getAsBoolean(); i++) {
            Thread.sleep(30);
        }
    }

    @Test
    void recruitCallIsAnsweredByTwoSuitableBotsOnlyAndOneInvitesWithNoModelCall() throws Exception {
        Bot a = bot(11, "BotAlpha", 60, 27);
        Bot b = bot(12, "BotBravo", 90, 22);
        Bot tooHigh = bot(13, "BotHigh", 30, 70);
        Bot busy = bot(14, "BotBusy", 40, 25);
        Party p = new Party(5, new PartyCharacter(busy.bot()));
        busy.bot().setParty(p);
        s.self.bot().setLevel(70);
        say("who wants parrty?");
        Set<Integer> who = speakers();
        assertEquals(Set.of(a.bot().getId(), b.bot().getId()), who, "only the two suitable bots answer");
        assertTrue(invited(), "one of them sent a party request");
        assertEquals(0, llm.get(), "a recruit call costs no model call");
    }

    @Test
    void lfPqAndPartyQuestionAreRecruitCallsToo() {
        for (String t : new String[]{"lf pq", "lf party", "party?", "anyone wanna party", "need party for kpq"}) {
            assertTrue(BotRecruit.read(t) != null, t);
        }
        for (String t : new String[]{"hi", "S> work gloves", "where do i train", "buying maple staff", "how do i get to perion"}) {
            assertTrue(BotRecruit.read(t) == null, t);
        }
    }

    @Test
    void callWithNobodyOnScreenReachesTheNearestBotOnTheMap() throws Exception {
        s.self.bot().setPosition(new Point(2600, 274));
        say("hi anyone around?");
        waitFor(() -> heard("yo wassup"));
        assertEquals(1, llm.get(), "one model call");
        assertTrue(heard("yo wassup"), "the far bot still answered");
    }

    @Test
    void bareGreetingIsScriptedAndCostsNoModelCall() throws Exception {
        bot(11, "BotAlpha", 60, 27);
        say("hi");
        Thread.sleep(300);
        assertEquals(0, llm.get());
    }

    @Test
    void greetingOnScreenGetsOneAnswerFromOneBot() throws Exception {
        bot(11, "BotAlpha", 60, 27);
        bot(12, "BotBravo", 90, 22);
        say("hi anyone around?");
        waitFor(() -> heard("yo wassup"));
        Thread.sleep(300);
        assertEquals(1, llm.get());
        assertEquals(1, speakers().size());
    }

    @Test
    void unsuitableBotStaysQuietOnACallAndSaysWhyWhenNamed() throws Exception {
        s.self.bot().setLevel(70);
        say("who wants party?");
        assertTrue(speakers().isEmpty(), "level 70 next to a level 25: quiet");
        say("SimBot party?");
        assertTrue(heard("im way higher lvl than u"), "named: says why");
        assertFalse(invited());
        assertEquals(0, llm.get());
    }

    @Test
    void inviteMeMakesTheBotSendTheRequest() {
        say("SimBot invite me pls");
        assertTrue(invited());
        assertEquals(Set.of(s.self.bot().getId()), speakers());
    }

    @Test
    void okAfterABotAskedPartyIsAYesButAloneItIsChat() throws Exception {
        say("ok");
        waitFor(() -> llm.get() == 1);
        assertEquals(1, llm.get(), "no offer: plain chat");
        assertFalse(invited());
        BotRecruit.offered(s.self.bot().getId(), me.getId(), BotClock.now());
        say("ok");
        assertTrue(invited());
    }

    @Test
    void ksComplaintGetsAnApologyNoModel() {
        say("stop ksing me");
        assertEquals(1, speakers().size());
        assertEquals(0, llm.get());
    }

    @Test
    void aStrangerAsksForABuffAndIsToldToPartyFirst() throws Exception {
        s.self.bot().setLevel(5);
        bots.add(s.addBot(15, "BotCleric", new Point(40, 274), Job.CLERIC, 40));
        bots.get(1).leader = null;
        me.setLevel(40);
        say("BotCleric heal me pls");
        assertTrue(heard("party") || heard("inv"), "needs party: " + speakers());
        assertEquals(0, llm.get());
    }

    @Test
    void aPartyLineCostsOneModelCallNotOnePerBot() throws Exception {
        Bot a = bot(11, "BotAlpha", 60, 27);
        Bot b = bot(12, "BotBravo", 90, 22);
        Party p = new Party(1, new PartyCharacter(me));
        for (Character c : new Character[]{me, s.bot, a.bot(), b.bot()}) {
            if (c != me) {
                p.addMember(new PartyCharacter(c));
            }
            c.setParty(p);
        }
        BotHooks.onChat(me, "hello everyone", BotBrain.Chat.PARTY, null);
        waitFor(() -> llm.get() >= 1);
        Thread.sleep(300);
        assertEquals(1, llm.get());
    }

    @Test
    void guildInviteToABotIsTurnedDown() throws Exception {
        var c = me.getClient();
        var ch = Mockito.mock(net.server.channel.Channel.class);
        var ps = Mockito.mock(net.server.PlayerStorage.class);
        Mockito.when(c.getChannelServer()).thenReturn(ch);
        Mockito.when(ch.getPlayerStorage()).thenReturn(ps);
        Mockito.when(ps.getCharacterByName("SimBot")).thenReturn(s.bot);
        BotSim.setField(me, "guildid", 9);
        assertEquals(null, net.server.guild.Guild.sendInvitation(c, "SimBot"));
        assertFalse(InviteCoordinator.hasInvite(InviteType.GUILD, s.bot.getId()), "no pending invite left on the bot");
        assertTrue(heard("guild"), "he whispered why");
    }

    @Test
    void familyInviteToABotIsTurnedDown() throws Exception {
        var c = me.getClient();
        var ch = Mockito.mock(net.server.channel.Channel.class);
        var ps = Mockito.mock(net.server.PlayerStorage.class);
        Mockito.when(c.getChannelServer()).thenReturn(ch);
        Mockito.when(ch.getPlayerStorage()).thenReturn(ps);
        Mockito.when(ps.getCharacterByName("SimBot")).thenReturn(s.bot);
        var out = new net.packet.ByteBufOutPacket();
        out.writeString("SimBot");
        new net.server.channel.handlers.FamilyAddHandler().handlePacket(server.bot.BotPackets.in(out), c);
        assertFalse(InviteCoordinator.hasInvite(InviteType.FAMILY, s.bot.getId()));
        assertTrue(heard("family"), "he whispered why");
    }

    @Test
    void abandonedPartyClosesAfterTheWait() {
        Party p = new Party(1, new PartyCharacter(s.bot));
        p.addMember(new PartyCharacter(s.bot));
        assertFalse(BotRecruit.abandoned(p, 1000, 1000 + 60_000));
        assertTrue(BotRecruit.abandoned(p, 1000, 1000 + 91_000));
    }

    @Test
    void joiningABotsPartyMakesThePlayerLeader() throws Exception {
        Party p = new Party(7, new PartyCharacter(s.bot));
        p.addMember(new PartyCharacter(s.bot));
        p.addMember(new PartyCharacter(me));
        s.bot.setParty(p);
        me.setParty(p);
        var world = Server.getInstance().getWorld(0);
        List<Object> got = new ArrayList<>();
        Mockito.doAnswer(i -> got.add(i.getArgument(1)) ? null : null).when(world).updateParty(Mockito.eq(7), Mockito.any(), Mockito.any());
        BotRecruit.joined(me);
        assertEquals(List.of(net.server.world.PartyOperation.CHANGE_LEADER), got);
    }

    private Party invite(Bot b) {
        Party p = new Party(9, new PartyCharacter(me));
        p.addMember(new PartyCharacter(me));
        me.setParty(p);
        var world = Server.getInstance().getWorld(0);
        Mockito.when(world.getParty(9)).thenReturn(p);
        Mockito.doAnswer(i -> {
            p.addMember(i.getArgument(2));
            return null;
        }).when(world).updateParty(Mockito.eq(9), Mockito.eq(net.server.world.PartyOperation.JOIN), Mockito.any());
        InviteCoordinator.createInvite(InviteType.PARTY, me, 9, b.bot().getId());
        return p;
    }

    @Test
    void aPlayersPartyInviteIsAcceptedWhateverTheLevels() {
        s.self.bot().setLevel(70);
        Party p = invite(s.self);
        BotHooks.acceptPartyInvite(s.bot, 9);
        assertTrue(p.getMembers().stream().anyMatch(m -> m.getId() == s.bot.getId()), "he joined");
    }

    @Test
    void aPlayersPartyInviteIsDeclinedWithAReasonInAPartyQuest() {
        s.bot.setEventInstance(Mockito.mock(scripting.event.EventInstanceManager.class));
        Party p = invite(s.self);
        BotHooks.acceptPartyInvite(s.bot, 9);
        assertFalse(p.getMembers().stream().anyMatch(m -> m.getId() == s.bot.getId()));
        assertTrue(heard("pq"), "he said why");
        assertFalse(InviteCoordinator.hasInvite(InviteType.PARTY, s.bot.getId()));
        s.bot.setEventInstance(null);
    }

    private void buddyRequest(Bot b) throws Exception {
        var c = me.getClient();
        var ch = Server.getInstance().getWorld(0).getChannel(1);
        Mockito.when(Server.getInstance().getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
        var ps = Mockito.mock(net.server.PlayerStorage.class);
        var world = Server.getInstance().getWorld(0);
        Mockito.when(c.getChannelServer()).thenReturn(ch);
        Mockito.when(c.getWorldServer()).thenReturn(world);
        Mockito.when(ch.getPlayerStorage()).thenReturn(ps);
        Mockito.when(ps.getCharacterByName(b.bot().getName())).thenReturn(b.bot());
        Mockito.when(ps.getCharacterById(me.getId())).thenReturn(me);
        Mockito.when(world.requestBuddyAdd(Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyInt(), Mockito.anyInt())).thenReturn(client.BuddyList.BuddyAddResult.OK);
        var out = new net.packet.ByteBufOutPacket();
        out.writeByte(1);
        out.writeString(b.bot().getName());
        out.writeString("Default Group");
        new net.server.channel.handlers.BuddylistModifyHandler().handlePacket(server.bot.BotPackets.in(out), c);
        assertTrue(b.bot().getBuddylist().containsVisible(me.getId()), "he accepted");
    }

    @Test
    void aBuddyRequestIsAcceptedByTheBot() throws Exception {
        buddyRequest(s.self);
    }

    @Test
    @org.junit.jupiter.api.Tag("sim")
    void aPlayerScriptAgainstAMapOfBotsGetsAnAnswerOrAnActionEachTime() throws Exception {
        java.lang.reflect.Field pool = server.bot.party.BotParty.class.getDeclaredField("pool");
        pool.setAccessible(true);
        pool.set(null, (java.util.concurrent.Executor) Runnable::run);
        me.setLevel(22);
        Bot a = bot(11, "BotAlpha", 60, 24);
        Bot b = bot(12, "BotBravo", 90, 20);
        Bot c3 = bot(13, "BotCharlie", 120, 26);

        BotHooks.onChat(me, "how are you", BotBrain.Chat.WHISPER, c3.bot());
        waitFor(() -> llm.get() >= 1);
        assertTrue(llm.get() >= 1, "whisper question reached the model");
        int base = llm.get();
        say("hi anyone around?");
        waitFor(() -> llm.get() > base);
        assertEquals(base + 1, llm.get(), "hi: one bot answered");

        say("who wants party?");
        assertTrue(invited() && !speakers().isEmpty(), "party call: a request and a line");
        InviteCoordinator.removeInvite(InviteType.PARTY, me.getId());

        Bot free = bots.stream().filter(x -> x.bot().getParty() == null).findFirst().orElseThrow();
        Party p = invite(free);
        BotHooks.acceptPartyInvite(free.bot(), 9);
        assertTrue(p.getMembers().stream().anyMatch(m -> m.getId() == free.bot().getId()), "invite a bot: he joined");
        free.bot().setParty(p);

        BotHooks.onChat(me, "stay", BotBrain.Chat.PARTY, null);
        assertTrue(free.stay, "leader command: he stays");

        buddyRequest(b);

    }
}
