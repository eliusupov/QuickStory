/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
		       Matthias Butz <matze@odinms.de>
		       Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package net.server.channel.handlers;

import client.Character;
import client.Client;
import net.AbstractPacketHandler;
import net.packet.InPacket;
import server.bot.party.BotLpq;
import server.maps.Portal;

/**
 * @author BubblesDev
 */
public final class InnerPortalHandler extends AbstractPacketHandler {
    @Override
    public final void handlePacket(InPacket p, Client c) {
        p.readByte();
        String name = p.readString(); // then the portal's x, y and its target's x, y (logs/client-truth.log)
        Character chr = c.getPlayer();
        if (chr != null && chr.getMapId() == BotLpq.STAGE_SIX && chr.getEventInstance() != null) {
            Portal from = chr.getMap().getPortal(name);
            Portal to = from == null ? null : chr.getMap().getPortal(from.getTarget());
            if (to != null) {
                BotLpq.boxUsed(chr.getEventInstance(), chr.getMap(), from, to);
            }
        }
    }
}