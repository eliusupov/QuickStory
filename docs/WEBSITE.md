# QuickStory Library (website)

Player-facing site: drops, monsters, maps, NPCs, quests, items, and player/bot rankings with equipped gear.
Code, how to run it, refresh rates and the data contract: [`website/README.md`](../website/README.md).

It only reads (`wz/`, MySQL `SELECT`, `config.yaml`, scripts). It listens on `127.0.0.1:8090`; to let others in,
change `HOST` in `website/serve.py`.
