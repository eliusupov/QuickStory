package server.bot;

/** The classic GMS v84 training maps (every id is in Map.wz, named in String.wz), with the level range each one is for: mob level -8 .. +12. One "id lo hi name" per line. */
final class BotTrainingMaps {
    static final String TABLE = """
            100010000 1 17 The Hill East of Henesys
            100030000 1 21 The Forest East of Henesys
            100030001 13 33 The Blue Mushroom Forest
            100040000 1 20 The Forest South of Ellinia
            100040100 1 18 The Forest of Wisdom
            100040101 31 51 Monkey Forest I
            100040103 31 51 Monkey Forest II
            100040105 40 60 The Forest of Evil I
            100040106 40 60 The Forest of Evil II
            100050000 2 22 The Field South of Ellinia
            101010000 1 17 The Field Up North of Ellinia
            101010100 1 17 The Tree That Grew I
            101010101 1 20 The Tree That Grew II
            101010102 5 25 The Tree That Grew III
            101020000 1 20 The Forest North of Ellinia
            101020002 1 18 Tree Dungeon, Forest Up North I
            101020004 13 33 Tree Dungeon, Forest Up North III
            101020005 15 35 Tree Dungeon, Forest Up North IV
            101020008 14 34 Tree Dungeon, Forest Up North VII
            101020010 27 47 Tree Dungeon, Forest Up North IX
            101030000 1 19 East Domain of Perion
            101030001 16 36 The Land of Wild Boar II
            101030100 2 22 Rocky Road III
            101030102 14 34 Excavation Site II
            101030103 16 36 Excavation Site III
            101030105 38 58 Remains <Tomb> I
            101030106 43 63 Remains <Tomb> II
            101030107 43 63 Remains <Tomb> III
            101030110 52 72 Camp 1
            101030111 52 72 Camp 2
            101030112 52 72 Camp 3
            101030200 1 19 Rocky Road II
            101030300 1 19 Rocky Road I
            101030400 1 16 East Rocky Mountain I
            101040000 1 15 Perion Street Corner
            101040001 21 41 Land of Wild Boar
            101040002 5 25 Over the Wall
            101040003 27 47 Iron Boar Land
            102010000 1 19 West Street Corner of Perion
            102020000 1 19 West Rocky Mountain I
            102020100 8 28 West Rocky Mountain II
            102020200 12 32 West Rocky Mountain III
            102020300 15 35 West Rocky Mountain IV
            102030000 2 22 West Domain of Perion
            102040000 1 21 Construction Site North of Kerning City
            102050000 1 18 Sunset Sky
            103000101 7 27 Line 1 <Area 1>
            103000103 20 40 Line 1 <Area 2>
            103000104 26 46 Line 1 <Area 3>
            103000105 40 60 Line 1 <Area 4>
            103000200 20 40 Line 2 <Area 1>
            103000201 27 47 Line 2 <Area 2>
            103000202 40 60 Line 2 <Area 3>
            103010000 1 20 Kerning City Construction Site
            103020000 1 19 L Forest I
            103020100 1 21 L Forest II
            103020200 1 21 L Forest III
            103030000 5 25 Kerning City Middle Forest I
            103030100 7 27 Kerning City Middle Forest II
            103030200 13 33 Kerning City Middle Forest III
            103040100 27 47 1st Floor 2nd Floor Area A
            103040101 28 48 1st Floor 2nd Floor Area B
            103040102 29 49 1st Floor 2nd Floor Area C
            103040103 28 48 1st Floor 2nd Floor Area D
            103040200 31 51 3rd Floor 4th Floor Area A
            103040201 32 52 3rd Floor 4th Floor Area B
            103040202 33 53 3rd Floor 4th Floor Area C
            103040203 33 53 3rd Floor 4th Floor Area D
            103040300 35 55 5th Floor 6th Floor Area A
            103040301 36 56 5th Floor 6th Floor Area B
            103040302 37 57 5th Floor 6th Floor Area C
            103040303 36 56 5th Floor 6th Floor Area D
            104000100 1 14 Right Around Lith Harbor
            104000200 1 15 Thicket Around the Beach I
            104000300 1 15 Thicket Around the Beach II
            104000400 1 15 Thicket Around the Beach III
            104010000 1 18 3-Way Road-Split
            104010001 17 37 The Pig Beach
            104010002 1 21 Beach Hunting Ground
            104020000 1 19 Forest West of Henesys
            104030000 1 18 A Hill West of Henesys 
            104040000 1 17 Henesys Hunting Ground I
            104040001 3 23 Henesys Hunting Ground II
            104040002 4 24 Henesys Hunting Ground III
            105030000 15 35 Deep Forest
            105040000 19 39 Swampy Land in a Deep Forest
            105040100 23 43 Hunting Ground in the Deep Forest I
            105040200 27 47 Hunting Ground in the Deep Forest II
            105040301 29 49 Sleepy Dungeon I
            105040302 32 52 Sleepy Dungeon II
            105040303 32 52 Sleepy Dungeon III
            105040304 49 69 Sleepy Dungeon IV
            105040305 49 69 Sleepy Dungeon V
            105040306 51 71 The forest of Golem
            105050000 15 35 Ant Tunnel I
            105050100 15 35 Ant Tunnel II
            105050200 15 35 Ant Tunnel III
            105050300 15 35 Ant Tunnel IV
            105050400 14 34 Dark Cave
            105060000 14 34 Dangerous Steam
            105060100 21 41 Deep Ant Tunnel I
            105070000 17 37 Deep Ant Tunnel II
            105070001 17 37 Ant Tunnel Park
            105070100 23 43 The Cave of Evil Eye I
            105070200 23 43 The Cave of Evil Eye II
            105070300 23 43 The Cave of Evil Eye III
            105070400 23 43 The Cave of Evil Eye IV
            105080000 35 55 Drake Hunting Ground
            105090000 40 60 The Tunnel That Lost Light I
            105090100 47 67 The Tunnel That Lost Light II
            105090300 24 44 Drake's Meal Table
            105090301 43 63 Wild Cargo's Area
            105090311 58 78 Cold Cradle
            105090312 58 78 Drake's Nest
            106000000 10 30 Deep Valley I
            106000100 10 30 Deep Valley II
            106000101 21 41 The Burnt Land I
            106000110 29 49 The Burnt Land II
            106000120 36 56 The Burnt Land III
            106000130 36 56 The Burnt Land IV
            106000140 37 57 The Burnt Land V
            106000200 13 33 Deep Valley III
            106000300 14 34 Perion Dungeon Entrance
            106010000 13 33 The Road to the Dungeon
            106010100 14 34 Henesys Dungeon Entrance
            107000000 19 39 The Swamp of Despair I
            107000100 19 39 The Swamp of Despair II
            107000200 19 39 The Swamp of Despair III
            107000300 29 49 Dangerous Croko I
            107000400 29 49 Dangerous Croko II
            107000401 21 41 Monkey Swamp I
            107000402 23 43 Monkey Swamp II
            107000403 23 43 Monkey Swamp III
            107000500 15 35 Damp Tree-Forest
            107000501 15 35 Damp Forest
            200010000 27 47 Cloud Park I
            200010100 25 45 The Road to Garden of 3 Colors
            200010110 25 45 Garden of Red I
            200010111 45 65 Garden of Red II
            200010120 25 45 Garden of Yellow I
            200010121 45 65 Garden of Yellow II
            200010130 25 45 Garden of Green I
            200010131 45 65 Garden of Green II
            200010200 45 65 Stairway to the Sky I
            200020000 30 50 Cloud Park II
            200030000 30 50 Strolling Path
            200040000 30 50 Cloud Park III
            200050000 30 50 Cloud Park IV
            200060000 33 53 Strolling Path II
            200070000 33 53 Cloud Park V
            200080000 33 53 Cloud Park VI
            200080500 19 39 Orbis Tower <17th Floor>
            200081200 22 42 Orbis Tower <10th Floor>
            200081700 25 45 Orbis Tower <5th Floor>
            200082000 26 46 Orbis Tower <2nd Floor>
            211010000 45 65 Watch Out for Icy Path I
            211020000 45 65 Watch Out for Icy Path II
            211030000 49 69 Cold Field I
            211040000 49 69 Cold Field II
            211040100 50 70 Ice Valley I
            211040200 64 84 Ice Valley II
            220010100 27 47 Cloud Terrace<4>
            220010200 27 47 Cloud Terrace<3>
            220010300 25 45 Cloud Terrace<2>
            220010400 23 43 Cloud Terrace<1>
            220010500 23 43 Terrace Hall
            220010600 23 43 Sky Terrace<1>
            220010700 27 47 Sky Terrace<2>
            220010800 28 48 Sky Terrace<3>
            220010900 25 45 Sky Terrace<4>
            220011000 27 47 Sky Terrace<5>
            220020000 36 56 Toy Factory <Process 1> Zone 1
            220020100 32 52 Toy Factory <Process 1> Zone 2
            220020200 28 48 Toy Factory <Process 1> Zone 3
            220020300 28 48 Toy Factory <Main Process 1>
            220020400 31 51 Toy Factory <Process 1> Zone 5
            220020500 31 51 Toy Factory <Process 1> Zone 6
            220030000 36 56 Toy Factory <Process 2> Zone 1
            220030100 35 55 Toy Factory <Process 2> Zone 2
            220030200 28 48 Toy Factory <Main Process 2>
            220030300 31 51 Toy Factory <Process 2> Zone 3
            220030400 31 51 Toy Factory <Process 2> Zone 4
            220040000 33 53 The Path of Time <1>
            220040100 29 49 The Path of Time <2>
            220040200 29 49 Crossroad of Time
            220040300 29 49 The Path of Time <3>
            220040400 38 58 The Path of Time <4>
            220050000 33 53 Lost Time <1>
            220050100 32 52 Whirlpool of Time
            220050200 38 58 Lost Time <2>
            220060000 56 76 Warped Path of Time<1>
            220060100 68 88 Warped Path of Time<2>
            220060200 71 91 Warped Path of Time<3>
            220060300 85 105 Warped Path of Time<4>
            220070000 57 77 Forgotten Path of Time<1>
            220070100 65 85 Forgotten Path of Time<2>
            220070200 77 97 Forgotten Path of Time<3>
            220070300 87 107 Forgotten Path of Time<4>
            221020500 27 47 Eos Tower 6th Floor
            221020600 27 47 Eos Tower 7th Floor
            221021100 31 51 Eos Tower 21st Floor
            221021400 26 46 Eos Tower 24th Floor
            221021500 26 46 Eos Tower 25th Floor
            221022400 26 46 Eos Tower 57th Floor
            221022500 26 46 Eos Tower 58th Floor
            221022600 26 46 Eos Tower 59th Floor
            221022700 25 45 Eos Tower 60th Floor
            221023200 25 45 Eos Tower 74th Floor
            221023300 25 45 Eos Tower 75th Floor
            221023500 26 46 Eos Tower 91st Floor
            221023600 26 46 Eos Tower 92nd Floor
            221030000 33 53 Off-Limits
            221030100 35 55 Boswell Field I
            221030200 35 55 Boswell Field II
            221030300 36 56 Boswell Field III
            221030400 37 57 Boswell Field IV
            221030500 37 57 Boswell Field V
            221030600 37 57 Boswell Field VI
            221040000 32 52 Kulan Field I
            221040100 33 53 Kulan Field II
            221040200 33 53 Kulan Field III
            221040300 38 58 Kulan Field IV
            221040400 39 59 Kulan Field V
            222010000 26 46 Entrance to Black Mountain
            222010001 28 48 Black Mountain <Corner>
            222010002 28 48 A Small Well
            222010100 30 50 Around the Pond
            222010101 30 50 Tiger Forest I
            222010102 30 50 Tiger Forest II
            222010200 44 64 Tiger Ridge
            222010201 47 67 Black Mountain <Valley>
            222010300 48 68 Fox Ridge
            222010400 52 72 Top of Black Mountain
            240010100 65 85 Minar Forest : West Border
            240010101 64 84 Peach Monkey Forest
            240010200 67 87 Cranky Forest
            240010300 69 89 Steep Hill
            240010400 79 99 Forest : Crossroad
            240010500 79 99 Valley of the Antelope
            240010900 68 88 Minar Forest : East Border
            240010901 66 86 Beetle Forest
            240011000 64 84 Leafre : East Forest
            240020000 80 100 The Area of Red Kentaurus
            240020100 80 100 Battlefield of Fire and Darkness
            240020200 80 100 The Area of Black Kentaurus
            240020300 80 100 Battlefield of Water and Darkness
            240020400 80 100 The Area of Blue Kentaurus
            240020500 80 100 Battlefield of Fire and Water
            240030000 84 104 Entrance to Dragon Forest
            240030100 90 200 Dragon Forest I
            240030200 90 200 Dragon Forest II
            240030300 93 200 Dragon Forest III
            240040000 91 200 The Dragon Canyon
            240040100 91 200 Canyon : Crossroad
            240040200 95 200 Canyon : East Road
            240040300 95 200 Canyon : West Road
            240040400 92 200 Wyvern Canyon
            240040510 104 200 Nest of a Dead Dragon
            240040511 104 200 The Dragon Nest Left Behind
            240040520 97 200 Destroyed Dragon Nest
            240040521 100 200 Dangerous Dragon Nest
            250010000 33 53 Entrance to Sky Forest
            250010100 34 54 Sky Forest : The Train
            250010200 34 54 Deep in the Sky Forest
            250010300 36 56 Snake Area
            250010301 48 68 Wild Bear Area 1
            250010302 50 70 Wild Bear Area 2
            250010303 50 70 Wild Bear Area 3
            250010400 37 57 Where the Sky Forest Ends
            250010500 52 72 Peach Farm1
            250010501 49 69 Foggy Forest
            250010502 53 73 Virtuous Forest
            250010503 53 73 Goblin Forest 1
            250010600 52 72 Peach Farm 2
            250010700 52 72 Peach Farm 3
            250020100 43 63 Practice Field : Easy Level
            250020200 43 63 Practice Field : Normal Level
            250020300 43 63 Practice Field : Advanced Level
            251010100 40 60 50-Year-Old Herb Garden
            251010101 43 63 60-Year-Old Herb Garden
            251010102 43 63 80-Year-Old Herb Garden
            251010200 46 66 100-Year-Old Herb Garden
            251010300 46 66 Bellflower Valley
            251010400 58 78 Old Swamp
            251010401 59 79 Red-Nose Pirate Den 1
            251010402 61 81 Red-Nose Pirate Den 2
            251010403 61 81 Red-Nose Pirate Den 3
            251010500 56 76 Isolated Swamp
            260010100 17 37 Cactus Desert 1
            260010200 19 39 Cactus Desert 2
            260010300 16 36 White Rock Desert
            260010400 16 36 The Scorching Desert
            260010500 18 38 Dry Desert
            260020300 23 43 The Desert of Red Sand
            260020400 27 47 The Ruins of Desert Nomads
            260020500 16 36 Sahel 3
            260020600 19 39 Sahel 2
            260020610 20 40 The Desert of Serenity
            260020620 23 43 The Desert of Dreams
            260020700 21 41 Sahel 1
            261010001 26 46 Lab - Unit 101
            261010002 27 47 Lab - Unit 102
            261010003 29 49 Lab - Unit 103
            261010101 59 79 Lab - Unit 201
            261010103 63 83 Lab - Unit 203
            261020100 41 61 Lab - Area A-1
            261020200 39 59 Lab - Area B-1
            261020300 46 66 Lab - Area C-1
            261020400 48 68 Lab - Area C-2
            261020500 59 79 Lab - Area C-3
            261020600 34 54 Lab - Area B-3
            270010100 78 98 Memory Lane1
            600010100 15 35 Jungle Clearing
            600010200 22 42 Krakian Jungle Basin
            600010300 18 38 Jungle Valley 
            600010400 29 49 Mountain Slopes
            600020100 23 43 Deity Room
            600020200 17 37 Soul Corridor
            600020300 72 92 Wolf Spider Cavern
            600020400 36 56 Fire Chamber
            600020500 38 58 Ice Chamber
            """;

    private BotTrainingMaps() {
    }
}
