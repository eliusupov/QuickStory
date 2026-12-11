# Potion shop (!potionshop)

`!potionshop` (GM 2, like `!scrollshop`) opens shop 9000070 (NPC 1012001 Dr. Squint, placed on no map, so no NPC and no bot visits it). Data: changeSet 191, `db/data/191-potion-shop.sql`. 92 items, all USE items present in v84 `Item.wz/Consume` + `String.wz/Consume`. Test: `PotionShopCommandTest`.

## Rules

- Sold by a regular NPC shop (not 1337, 9999992-9999999, Inkwell, Tulcus): the lowest NPC price, unchanged. 75 rows.
- Not NPC-sold: priced from the NPC rows. HP 1.0 mesos/HP (White 304/300, Reindeer Milk 5000/5000), MP 1.95 mesos/MP (Blue 190/100, Mana Elixir 589/300, Sunset Dew 9690/5000). Percent items use a level-70 pool (my estimate, not game data). Buffs scale the nearest NPC buff linearly by stat and minutes.
- Left out: junk below White Potion level (Apple, Egg, Meat, Salad ...), event/GM/Cassandra/Onyx Apple (Inkwell has it at 10M), auto-consume-on-pickup fruits, `notSale` items, items no v84 source gives (Canned Peach, Bellflower Soup), and quest-collect items: Drake's Blood (quests 2012, 10054), Sap of Ancient Tree (2013, 3049, 8084), Dumpling, Rice Cookie, Fire Grill Skewer, Nependeath's Honey, Peach, Concentrates.
- Elixir is also a requirement of quest 9322, a 2006 event quest (end date 2006020100); kept.
- Sources: WZ effects (this repo's `wz/`), NPC prices from the live `shopitems` table. Wiki use-ranking not verified: StrategyWiki (`strategywiki.org/wiki/MapleStory/Food_and_potions`) returned 403 to the fetcher and no dated AyumiLove potion page was found; only a modern MapleStory Classic db (meowdb.com/msclassic/item-db/275) was reachable, and it is not v84-era. Usefulness here is by WZ effect vs NPC anchors.

## Items

| id | item | effect | price | anchor |
|---|---|---|---|---|
| 2000000 | Red Potion | hp=50 | 47 | NPC 2040049 |
| 2000001 | Orange Potion | hp=150 | 152 | NPC 2040049 |
| 2000002 | White Potion | hp=300 | 304 | NPC 2040049 |
| 2000003 | Blue Potion | mp=100 | 190 | NPC 2040049 |
| 2000006 | Mana Elixir | mp=300 | 589 | NPC 2040049 |
| 2000007 | Red Pill | hp=50 | 50 | NPC 2040049 |
| 2000008 | Orange Pill | hp=150 | 160 | NPC 2040049 |
| 2000009 | White Pill | hp=300 | 320 | NPC 2040049 |
| 2000010 | Blue Pill | mp=100 | 200 | NPC 2040049 |
| 2000011 | Mana Elixir Pill | mp=300 | 620 | NPC 2040049 |
| 2022000 | Pure Water | mp=800 | 1567 | NPC 2051000 |
| 2022003 | Unagi | hp=1000 | 1045 | NPC 2051000 |
| 2022017 | Ramen | hp=1000 | 1100 | NPC 9110007 |
| 2022018 | Kinoko Ramen(roasted pork) | hp=1500 | 1600 | NPC 9110007 |
| 2020012 | Melting Cheese | hp=4000 | 4500 | NPC 2022001 |
| 2020013 | Reindeer Milk | hp=5000 | 5000 | NPC 9201099 |
| 2020014 | Sunrise Dew | mp=4050 | 7695 | NPC 2051000 |
| 2020015 | Sunset Dew | mp=5000 | 9690 | NPC 2051000 |
| 2001001 | Ice Cream Pop | hp=2000 | 2185 | NPC 2040049 |
| 2001002 | Red Bean Sundae | mp=2000 | 3800 | NPC 2040049 |
| 2001000 | Watermelon | hp=1000, mp=1000 | 3040 | NPC 2051000 |
| 2020028 | Chocolate | hp=1000, mp=1000 | 2850 | NPC 2041006 |
| 2022204 | Hokkien Mee | hp=1200 | 1200 | NPC 9270027 |
| 2022205 | Carrot Cake | hp=1800 | 1800 | NPC 9270027 |
| 2022206 | Chicken Rice | hp=2200 | 2200 | NPC 9270027 |
| 2022207 | Satay | hp=2600 | 2600 | NPC 9270027 |
| 2022209 | Rambutan | mp=800 | 1600 | NPC 9270027 |
| 2022210 | Dragon Fruit | mp=1600 | 3200 | NPC 9270027 |
| 2022211 | Durian | mp=3200 | 6400 | NPC 9270027 |
| 2022476 | Chicken Kapitan | hp=4000 | 4200 | NPC 9270065 |
| 2022477 | Mee Siam | mp=4000 | 9200 | NPC 9270065 |
| 2022478 | Rojak | hp=1000, mp=1000 | 3200 | NPC 9270065 |
| 2002024 | Sorcerer Elixir | mp=1500 | 1500 | NPC 9201060 |
| 2002025 | Barbarian Elixir | hp=1500 | 1500 | NPC 9201060 |
| 2002020 | Mana Bull | MP 60 | 2800 | NPC 9201060 |
| 2002021 | Honster | HP 60 | 2800 | NPC 9201060 |
| 2002022 | Ginseng Root | HP 40, MP 40 | 2100 | NPC 9201060 |
| 2002023 | Ginger Ale | HP 75, MP 75 | 3800 | NPC 9201060 |
| 2022015 | Mushroom Miso Ramen | HP 80, MP 80 | 12000 | NPC 9270021 |
| 2022195 | Mapleade | pad=2, t=1800000, HP 80, MP 90 | 15000 | NPC 9201060 |
| 2022189 | Grilled Cheese | hp=500, mp=500, pdd=20, t=1800000 | 1000 | NPC 9201060 |
| 2022190 | Cherry Pie | t=480000, mp=2000, hp=2000, pad=2 | 3000 | NPC 9201060 |
| 2000004 | Elixir | HP 50, MP 50 | 3000 | 50% HP+MP of a lv70 pool (warrior ~4500 HP/800 MP, mage ~1400/2400 = ~6000 mesos of restore at NPC rates) = 3000 |
| 2000005 | Power Elixir | HP 100, MP 100 | 6000 | 100% HP+MP, same pool = 6000. Inkwell sells it at 10000 (owner set) |
| 2020008 | Fat Sausage | hp=1200 | 1200 | 1200 HP x 1.0 (White Potion 304/300) |
| 2020010 | Grape Juice | mp=900 | 1750 | 900 MP x 1.95 (Blue 190/100, Mana Elixir 589/300, Sunset Dew 9690/5000) |
| 2020016 | Cheesecake | hp=1200, mp=1200 | 3500 | 1200 HP + 1200 MP x 1.95 (anchor Chocolate 1000/1000 = 2850) |
| 2020017 | Strawberry Cream Cake | hp=1400, mp=1400 | 4100 | 1400 + 1400 x 1.95 |
| 2020018 | Chocolate Cream Cake | hp=1600, mp=1600 | 4700 | 1600 + 1600 x 1.95 |
| 2020019 | Chocolate Cake | hp=1800, mp=1800 | 5300 | 1800 + 1800 x 1.95 |
| 2020020 | Wedding Cake | hp=2000, mp=2000 | 5900 | 2000 + 2000 x 1.95 |
| 2022004 | Song Pyun | hp=1500 | 1500 | 1500 HP x 1.0 (Unagi 1000 HP = 1045) |
| 2022005 | Han Gwa | mp=1500 | 2900 | 1500 MP x 1.95 |
| 2022180 | Amorian Rice Cookie | hp=3000, mp=3000 | 8850 | 3000 + 3000 x 1.95 |
| 2002015 | Elpam Elixir | HP 90, MP 90, pad=5, pdd=40, t=900000 | 7000 | 90% HP+MP = 5400, + Warrior Pill rate (500 per 5 att x 10 min) for 5 att x 15 min = 750, + Pain Reliever rate (1200 per 30 pdd x 30 min) for 40 pdd x 15 min = 800 |
| 2050000 | Antidote | poison=1 | 200 | NPC 1011100 |
| 2050001 | Eyedrop | darkness=1 | 200 | NPC 1011100 |
| 2050002 | Tonic | weakness=1 | 300 | NPC 1011100 |
| 2050003 | Holy Water | seal=1, curse=1 | 500 | NPC 1031100 |
| 2050004 | All Cure Potion | poison=1, seal=1, darkness=1, weakness=1, curse=1 | 400 | NPC 9201099 |
| 2022001 | Red Bean Porridge | thaw=10, t=300000 | 400 | NPC 2022001 |
| 2022186 | Soft White Bun | thaw=10, t=1800000 | 2400 | NPC 2022001 |
| 2002000 | Dexterity Potion | eva=5, t=180000 | 475 | NPC 2051000 |
| 2002001 | Speed Potion | speed=8, t=180000 | 380 | NPC 2051000 |
| 2002002 | Magic Potion | mad=5, t=180000 | 475 | NPC 2051000 |
| 2002004 | Warrior Potion | pad=5, t=180000 | 475 | NPC 2051000 |
| 2002005 | Sniper Potion | acc=5, t=300000 | 475 | NPC 2051000 |
| 2002010 | Speed Pill | speed=10, t=600000 | 475 | NPC 2040049 |
| 2002006 | Warrior Pill | pad=5, t=600000 | 500 | NPC 2041006 |
| 2002007 | Magic Pill | mad=5, t=600000 | 500 | NPC 2041006 |
| 2002008 | Sniper Pill | acc=10, t=600000 | 500 | NPC 2041006 |
| 2002009 | Dexterity Pill | eva=10, t=600000 | 500 | NPC 2041006 |
| 2002011 | Pain Reliever | pdd=30, t=1800000 | 1200 | NPC 2051000 |
| 2002016 | Thief Elixir | eva=15, acc=9, t=480000 | 5000 | NPC 9201060 |
| 2002017 | Warrior Elixir | pad=12, t=480000 | 5000 | NPC 9201060 |
| 2002018 | Wizard Elixir | mad=20, t=480000 | 5000 | NPC 9201060 |
| 2002019 | Archer Elixir | eva=20, t=480000 | 5000 | NPC 9201060 |
| 2022002 | Cider | acc=-5, t=300000, pad=20 | 1000 | NPC 9120002 |
| 2022024 | Takoyaki (Octopus Ball) | pad=8, t=300000 | 2000 | NPC 9110005 |
| 2022025 | Takoyaki (jumbo) | pad=8, t=600000 | 4200 | NPC 9110005 |
| 2022026 | Yakisoba | mad=10, t=300000 | 1800 | NPC 9110006 |
| 2022027 | Yakisoba (x2) | mad=10, t=600000 | 3800 | NPC 9110006 |
| 2022212 | Nasi Lemak | mad=8, t=300000 | 3200 | NPC 9270065 |
| 2022213 | Roti Prata | mad=8, t=600000 | 6800 | NPC 9270065 |
| 2022214 | Pepper Crab | pad=8, t=300000 | 3200 | NPC 9270027 |
| 2022215 | Chili Crab | pad=8, t=600000 | 6800 | NPC 9270027 |
| 2022479 | Kangkung belacan | t=600000, pad=8, mad=8 | 3800 | NPC 9270065 |
| 2022480 | Kuih | t=1800000, speed=10 | 12000 | NPC 9270065 |
| 2002003 | Wizard Potion | mad=10, t=180000 | 950 | Magic Potion (+5 matt, 3 min, 475) x 2 stat |
| 2022143 | Mastery Medicine | mad=10, t=900000 | 1500 | Magic Pill (+5 matt, 10 min, 500) x 2 stat x 1.5 time |
| 2022144 | Body & Physics Medicine | pad=8, t=900000 | 1200 | Warrior Pill (+5 att, 10 min, 500) x 1.6 stat x 1.5 time, rounded |
| 2022142 | Mind & Heart Medicine | acc=10, t=900000 | 750 | Sniper Pill (+10 acc, 10 min, 500) x 1.5 time |
