package net.server;

import client.Character;
import client.Client;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlayerStorageShutdownTest {
    @Test
    void disconnectAllSavesEveryoneInParallel() {
        PlayerStorage ps = new PlayerStorage();
        Set<Integer> saved = ConcurrentHashMap.newKeySet();
        CountDownLatch together = new CountDownLatch(4); // all four saves must be in flight at once
        boolean[] parallel = {true};
        for (int id = 1; id <= 4; id++) {
            final int cid = id;
            Character chr = mock(Character.class);
            Client c = mock(Client.class);
            when(chr.getId()).thenReturn(cid);
            when(chr.getName()).thenReturn("bot" + cid);
            when(chr.getClient()).thenReturn(c);
            doAnswer(inv -> {
                together.countDown();
                if (!together.await(5, TimeUnit.SECONDS)) {
                    parallel[0] = false;
                }
                saved.add(cid);
                return null;
            }).when(c).forceDisconnect();
            ps.addPlayer(chr);
        }

        ps.disconnectAll();

        assertEquals(4, saved.size());
        assertTrue(parallel[0]);
    }
}
