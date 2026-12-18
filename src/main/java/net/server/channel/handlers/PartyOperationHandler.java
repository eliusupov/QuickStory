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
import config.YamlConfig;
import net.AbstractPacketHandler;
import net.packet.InPacket;
import server.bot.BotHooks;
import server.bot.BotClient;
import server.bot.BotTalk;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteResult;
import net.server.coordinator.world.InviteCoordinator.InviteResultType;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import net.server.world.PartyOperation;
import net.server.world.World;
import tools.PacketCreator;

import java.util.List;

public final class PartyOperationHandler extends AbstractPacketHandler {

    @Override
    public final void handlePacket(InPacket p, Client c) {
        int operation = p.readByte();
        Character player = c.getPlayer();
        World world = c.getWorldServer();
        Party party = player.getParty();
        switch (operation) {
            case 1: { // create
                Party.createParty(player, false);
                break;
            }
            case 2: { // leave/disband
                if (party != null) {
                    List<Character> partymembers = player.getPartyMembersOnline();

                    Party.leaveParty(party, c);
                    player.updatePartySearchAvailability(true);
                    player.partyOperationUpdate(party, partymembers);
                }
                break;
            }
            case 3: { // join
                int partyid = p.readInt();

                InviteResult inviteRes = InviteCoordinator.answerInvite(InviteType.PARTY, player.getId(), partyid, true);
                InviteResultType res = inviteRes.result;
                if (res == InviteResultType.ACCEPTED) {
                    Party.joinParty(player, partyid, false);
                    server.bot.party.BotRecruit.joined(player);
                    BotTalk.emit(player, world.getParty(partyid) == null ? null : world.getParty(partyid).getLeader().getPlayer(), BotTalk.Kind.PARTY_ANSWER, BotTalk.Chan.PARTY, 1, 0, 0, "joined the party", null);
                } else {
                    c.sendPacket(PacketCreator.serverNotice(5, "You couldn't join the party due to an expired invitation request."));
                }
                break;
            }
            case 4: { // invite
                String name = p.readString();
                Character invited = world.getPlayerStorage().getCharacterByName(name);
                if (invited != null) {
                    if (invited.getLevel() < 10 && (!YamlConfig.config.server.USE_PARTY_FOR_STARTERS || player.getLevel() >= 10)) { //min requirement is level 10
                        BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused by the server", "level requirement");
                        c.sendPacket(PacketCreator.serverNotice(5, "The player you have invited does not meet the requirements."));
                        return;
                    }
                    if (YamlConfig.config.server.USE_PARTY_FOR_STARTERS && invited.getLevel() >= 10 && player.getLevel() < 10) {    //trying to invite high level
                        BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused by the server", "level requirement");
                        c.sendPacket(PacketCreator.serverNotice(5, "The player you have invited does not meet the requirements."));
                        return;
                    }

                    if (invited.getParty() == null) {
                        if (party == null) {
                            if (!Party.createParty(player, false)) {
                                return;
                            }

                            party = player.getParty();
                        }
                        if (party.getMembers().size() < 6) {
                            if (InviteCoordinator.createInvite(InviteType.PARTY, player, party.getId(), invited.getId())) {
                                BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "invites to the party", null);
                                if (invited.getClient() instanceof BotClient) {
                                    BotHooks.acceptPartyInvite(invited, party.getId());
                                } else {
                                    invited.sendPacket(PacketCreator.partyInvite(player));
                                }
                            } else {
                                BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused", "he is already handling an invite");
                                c.sendPacket(PacketCreator.partyStatusMessage(22, invited.getName()));
                            }
                        } else {
                            BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused", "party is full");
                            c.sendPacket(PacketCreator.partyStatusMessage(17));
                        }
                    } else {
                        BotTalk.emit(player, invited, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused", "he is already in a party");
                        c.sendPacket(PacketCreator.partyStatusMessage(16));
                    }
                } else {
                    c.sendPacket(PacketCreator.partyStatusMessage(19));
                }
                break;
            }
            case 5: { // expel
                int cid = p.readInt();
                Party.expelFromParty(party, c, cid);
                break;
            }
            case 6: { // change leader
                int newLeader = p.readInt();
                PartyCharacter newLeadr = party.getMemberById(newLeader);
                world.updateParty(party.getId(), PartyOperation.CHANGE_LEADER, newLeadr);
                break;
            }
        }
    }
}