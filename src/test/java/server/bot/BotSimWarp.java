package server.bot;

import client.Character;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.matcher.ElementMatchers;
import server.maps.MapleMap;
import server.maps.Portal;

import java.awt.Point;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Lets a sim bot change maps without the channel server. Advice on Character.changeMap only, not a Mockito spy: an
 * inline-mocked Character pays a Class.getMethod lookup on every call of every method, a third of a sim's time.
 */
public final class BotSimWarp {
    private static final Map<Character, BotSim> SIMS = Collections.synchronizedMap(new IdentityHashMap<>());
    private static boolean installed;

    static synchronized void install(Character bot, BotSim sim) {
        if (!installed) {
            // retransform, not redefine: a redefine from the class file drops Mockito's inline hooks on Character mocks
            new AgentBuilder.Default()
                    .disableClassFormatChanges()
                    .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                    .type(ElementMatchers.is(Character.class))
                    .transform((b, type, loader, module, domain) -> b.visit(Advice.to(Hook.class).on(ElementMatchers.named("changeMap").and(
                            ElementMatchers.takesArguments(MapleMap.class, Point.class)
                                    .or(ElementMatchers.takesArguments(MapleMap.class, Portal.class))
                                    .or(ElementMatchers.takesArguments(int.class))))))
                    .installOn(ByteBuddyAgent.install());
            installed = true;
        }
        SIMS.put(bot, sim);
    }

    static void remove(Character bot) {
        SIMS.remove(bot);
    }

    public static final class Hook {
        @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
        public static boolean enter(@Advice.This Character self, @Advice.AllArguments Object[] args) {
            return BotSimWarp.warp(self, args);
        }
    }

    public static boolean warp(Character self, Object[] args) {
        BotSim s = SIMS.get(self);
        if (s == null) {
            return false;
        }
        try {
            int target = args[0] instanceof Integer id ? id : ((MapleMap) args[0]).getId();
            if (self.getEventInstance() != null) {
                self.getEventInstance().changedMap(self, target); // as Character.changeMap does: the event may drop him here
            }
            if (args[0] instanceof Integer id) {
                MapleMap to = s.mapOf(id);
                s.warp(self, to, to.getRandomPlayerSpawnpoint().getPosition());
            } else {
                MapleMap to = (MapleMap) args[0];
                s.warp(self, to, args[1] instanceof Portal p ? p.getPosition() : args[1] == null ? to.getPortal(0).getPosition() : (Point) args[1]);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return true;
    }
}
