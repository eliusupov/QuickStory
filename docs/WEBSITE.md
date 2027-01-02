# QuickStory Library (website)

Player-facing site: drops, monsters, maps, NPCs, quests, items, and one leaderboard of players and
bots (tagged BOT) with how each character looks, its pets and its equipped gear.
Code, how to run it, refresh rates and the data contract: [`website/README.md`](../website/README.md).

It only reads (`wz/`, MySQL `SELECT`, `config.yaml`, scripts). `launch.bat` starts it with the game server, port 8090.
Only this PC and Hamachi addresses can connect.
