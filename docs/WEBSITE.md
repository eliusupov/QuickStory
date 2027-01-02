# QuickStory Library (website)

Player-facing site: drops, monsters, maps, NPCs, quests, items, and one leaderboard of players and
bots (tagged BOT) with how each character looks, its pets and its equipped gear.
Code, how to run it, refresh rates and the data contract: [`website/README.md`](../website/README.md).

It only reads (`wz/`, MySQL `SELECT`, `config.yaml`, scripts). `launch.bat` starts it with the game server, port 8090.
Only this PC and Hamachi addresses can connect.

## Map streets

A region page lists its streets with map counts under Maps in the sidebar (a dropdown on phones); `/maps?region=2&street=Dungeon` shows one.
Map pages link back to their street.

## Item window

Worn gear is shown in the client's own item window: labels, order, art and colours are read from the v84 client
(name and colour `0x9223C9`, grade `0x5DB92D`, fonts `0x91A417`, texts from its string table).

- Name: `Name (+N)`, N = successful upgrades; male/female gear adds the word.
- Colour: points = stats above the base item, HP and MP count a tenth, HANDS not at all. Below 0 gray, 0-5 white
  (orange once upgraded), 6-22 blue, 23-39 violet, 40+ yellow. Cash items and mounts are never graded.
- Layout: the client's own pixel positions, drawn 1:1 and enlarged as one piece with `zoom`. Gear 236 px wide
  (`0x91DEB0`): name x 18 y 10, icon 2x in a 68 px box at 10,32, requirements every 12 px from 94,32, jobs y 141,
  line y 160, stats every 15 px from y 167 (`0x92A4F3`). Other items 290 px wide, text at 92,32 (`0x9239A0`).
- Fonts are pixel sizes (`Canvas.dll` `0x50004F6B`): Arial 12 bold name, Arial 12 text on 16 px lines, Tahoma 9 stats.
  Windows spaces Tahoma 9 about 0.8 px a letter wider than a browser, hence the `letter-spacing`.
- ITEM LEV / ITEM EXP are lit only for the 81 items that grow in the client (`level/case` in the wz).
- `node website/test_color.js` checks every border.
