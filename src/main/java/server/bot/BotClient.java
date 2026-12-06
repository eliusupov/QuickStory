package server.bot;

import client.Client;
import net.packet.Packet;

public class BotClient extends Client {
    public BotClient(int world, int channel) {
        super(Type.CHANNEL, -1, "bot", null, world, channel);
    }

    @Override
    public void sendPacket(Packet packet) {
    }

    @Override
    public void closeSession() {
    }

    @Override
    public void disconnectSession() {
    }

    @Override
    public long getLastPacket() {
        return System.currentTimeMillis(); // keeps TimeoutTask from kicking it
    }
}
