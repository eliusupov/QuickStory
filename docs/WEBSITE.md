# QuickStory Library (website)

Player-facing site: drops, monsters, maps, NPCs, quests, items, and one leaderboard of players and
bots (tagged BOT) with how each character looks, its pets and its equipped gear.
Code, how to run it, refresh rates and the data contract: [`website/README.md`](../website/README.md).

It only reads (`wz/`, MySQL `SELECT`, `config.yaml`, scripts). `launch.bat` starts it with the game server, port 8090.
Only this PC and Hamachi addresses can connect.

## Item window

Worn gear is shown in the client's own item window: labels, order, art and colours are read from the v84 client
(name and colour `0x9223C9`, grade `0x5DB92D`, fonts `0x91A417`, texts from its string table).

- Name: `Name (+N)`, N = successful upgrades; male/female gear adds the word.
- Colour: points = stats above the base item, HP and MP count a tenth, HANDS not at all. Below 0 gray, 0-5 white
  (orange once upgraded), 6-22 blue, 23-39 violet, 40+ yellow. Cash items and mounts are never graded.
- `node website/test_color.js` checks every border.
