# Shop pricing by impact

Owner: price the Tulcus scroll shop (1052104, `!scrollshop`) and the Inkwell shop (9000069) by impact on damage and progression.
Applied by changeSet 192 (`db/data/192-shop-impact-prices.sql`); rollback restores every old price.

## Method

1. Item facts: v84 data (repo `wz/`): success, cursed, stat gain, tuc, reqLevel, NPC sell price.
2. Impact = relative gain for a typical character of the job, with the server's own damage math (BotFight/BotFightPhys/BotFightMagic: `u~U(main*f, main)`, `d=(u*mult+sec)*watk/100`, minus roll x PDD, hit chance `1.3p-eva`; mage `((0.058*MAD)^2 + INT/2 + 3.3u) x skill%`).
   Archetypes are real DB bots at level 30-40 (war STR132/watk53, bow DEX153/watk59, thief LUK157/watk55, pirate STR110/watk42, mage INT211/MAD54); mobs are Mob.wz medians (current L35: PDD85 eva15; next map L44: PDD150 eva20, acc144).
   `impact = damage + 0.5 x next-map hit chance + 0.25 x survival (PDD, EVA, HP, mage MP) + mobility (speed 0.25%/pt, jump 0.1%/pt)`. 0.25 is `BotGear.SURVIVAL_WEIGHT`.
   Scroll impact = `p x gain - (1-p) x cursed x E/K` where E = NPC price of the equip class, K as below.
3. Money: `price = C x K x impact`. K = 20,000,000 = `BotGear.MESOS_PER_FULL_DAMAGE` (mesos for +100% damage), so **1% damage = about 29,000 mesos**.
   C = 0.1452 is fixed by one real price: NPC weapon ATT 100% scroll (2044000 etc.) = **69,000** = C x K x mean ATT+1 impact (2.377%).
4. Gear (Inkwell): `price = NPC comparable's price + C x K x (impact - comparable's impact)` (impact includes the item's scroll slots, valued at the best 100% Tulcus scroll for that slot). Comparable = best same-class NPC-sold item at or below the use level; none sold = bare-item price 50,000 (median).
5. Caps: never above the NPC price when an NPC store sells the item; never above 50% of the median meso at its level band (L<40 4.1M -> 2.05M, else 18M -> 9M; `characters.meso`, thin above L50); floor 10,000; rounded to 2 significant digits.
6. Potions follow `docs/work-plan/POTION-SHOP.md` (Power Elixir 6,000). All Cure Potion is sold by NPC 9201099 at 400.

## Ranking sanity (written down)

- Scroll of the same slot: 100% < 60% < 30%/10% only by what p x gain says; dark scrolls (cursed 50%) sit near the clean 60%.
- Mage weapons by level, one comparable (NPC wand 1372000, MAD53, 400,000): Wand L70 1.3M < Staff L103 1.9M < Wand L130 2.2M < Staff L163 2.6M. Each is dearer than any NPC wand/staff and below the 9M cap.
- Chaos Scroll 60% 1,000,000 and White Scroll 2,500,000 stay (owner rulings, pinned by BotWorthTest): chaos has zero mean gain, white keeps a slot. Both above every scroll in Tulcus (max 230,000).
- Weapon ATT 100% (69,000) is the dearest 100% scroll; DEF/HP/MP scrolls ("defense less so") sit at the 10,000 floor, below their NPC price (34,000).

## Unsure

- Under the literal p x gain rule 10% scrolls cost less than 100% scrolls (a 10% scroll of +5 ATT is 0.5 expected). Slot burn would push them to the floor; a classic player expects 10% dearest. Kept the rule.
- Old prices were 5-10x higher (and 184 doubled them at the owner's request); new prices follow impact only.
- Wealth data above L50 is thin (6-13 characters).
- Onyx Apple: +100 ATT/MAD for 10 min. Valued as a one-hour-sixth of the average +230% (1/6 x impact), a judgement.
- Pendant of the Spirit (no stats in wz, only +10/20/30% EXP over time): valued as 30% damage-equivalent. `BotValue.CAP` (100,000,000) still names it as the dearest item; it is now only a ceiling.
- Chair 3010116 (HP60/MP30 per tick) and The Summoning Rock kept (no comparable).
- Existing tests that read the live DB (BotWorth*) see the new prices only after the jar is packaged and restarted. Brown Work Gloves fair 570k is pinned there.

## Tulcus scroll shop (1052104)

Use level: scrolls have none; the equip class is in the name. Impact = expected % damage-equivalent per scroll (p x gain). Reason: p = success, c = cursed, gain per success.

| id | name | impact | old | new | reason |
|---|---|---|---|---|---|
| 2040727 | Scroll for Spikes on Shoes 10% | 0.00% | 200000 | 10000 | p10% c0% ; floor |
| 2040229 | Dragon Glasses Special Scroll 30% | 0.72% | 2000000 | 21000 | p30% c0% PAD+1,MAD+2; impact |
| 2040212 | Dragon Glasses Special Scroll | 2.40% | 500000 | 70000 | p100% c0% PAD+1,MAD+2; impact |
| 2040211 | Dragon Glasses Scroll | 1.81% | 500000 | 53000 | p100% c0% STR+1,DEX+1,INT+1,LUK+1; impact |
| 2041029 | Dark scroll for Cape for Weapon Def. | 0.39% | 2000000 | 11000 | p30% c50% PDD+5,MDD+3,MHP+10; impact |
| 2041027 | Dark scroll for Cape for Magic Def. | 0.18% | 2000000 | 10000 | p30% c50% MDD+5,PDD+3,MMP+10; floor |
| 2041028 | Dark scroll for Cape for Weapon Def. | 0.57% | 1200000 | 17000 | p70% c50% PDD+3,MDD+1; impact |
| 2041026 | Dark scroll for Cape for Magic Def. | 0.17% | 1200000 | 10000 | p70% c50% MDD+2,PDD+1; floor |
| 2041003 | Scroll for Cape for Weapon Def. | 0.29% | 500000 | 10000 | p100% c0% PDD+1; floor |
| 2041000 | Scroll for Cape for Magic Def. | 0.00% | 500000 | 10000 | p100% c0% MDD+1; floor |
| 2040905 | Dark scroll for Shield for DEF | 0.39% | 2000000 | 11000 | p30% c50% PDD+5,MDD+3,MHP+10; impact |
| 2040904 | Dark scroll for Shield for DEF | 0.37% | 1200000 | 11000 | p70% c50% PDD+2,MDD+1; impact |
| 2040900 | Scroll for Shield for DEF | 0.29% | 500000 | 10000 | p100% c0% PDD+1; floor |
| 2040605 | Dark scroll for Bottomwear for DEF | 0.40% | 2000000 | 12000 | p30% c50% PDD+5,MDD+3,MHP+10; impact |
| 2040604 | Dark scroll for Bottomwear for DEF | 0.37% | 1200000 | 11000 | p70% c50% PDD+2,MDD+1; impact |
| 2040600 | Scroll for Bottomwear for DEF | 0.29% | 70000 | 10000 | p100% c0% PDD+1; floor |
| 2040511 | Dark scroll for Overall Armor for DEF | 0.28% | 2000000 | 10000 | p30% c50% PDD+5,MDD+3,MHP+10; floor |
| 2040510 | Dark scroll for Overall Armor for DEF | 0.32% | 1200000 | 10000 | p70% c50% PDD+2,MDD+2; floor |
| 2040503 | Scroll for Overall Armor for DEF | 0.29% | 500000 | 10000 | p100% c0% PDD+1; floor |
| 2040405 | Dark scroll for Topwear for DEF | 0.40% | 2000000 | 12000 | p30% c50% PDD+5,MDD+3,MHP+10; impact |
| 2040404 | Dark scroll for Topwear for DEF | 0.37% | 1200000 | 11000 | p70% c50% PDD+2,MDD+1; impact |
| 2040400 | Scroll for Topwear for DEF | 0.29% | 500000 | 10000 | p100% c0% PDD+1; floor |
| 2040309 | Dark Scroll for Earring for DEF | 0.40% | 2000000 | 12000 | p30% c50% PDD+3,MDD+3,ACC+1; impact |
| 2040308 | Dark Scroll for Earring for DEF | 0.17% | 1200000 | 10000 | p70% c50% PDD+1,MDD+1; floor |
| 2040312 | Scroll for Earring for DEF | 0.00% | 500000 | 10000 | p100% c0% ; floor |
| 2040009 | Dark Scroll for Helmet for DEF | 0.61% | 2000000 | 18000 | p30% c50% PDD+5,MDD+3,ACC+1; impact |
| 2040008 | Dark scroll for Helmet for DEF | 0.38% | 1200000 | 11000 | p70% c50% PDD+2,MDD+1; impact |
| 2040000 | Scroll for Helmet for DEF | 0.29% | 70000 | 10000 | p100% c0% PDD+1; floor |
| 2048003 | Scroll for Pet Equip. for Jump | 0.10% | 500000 | 10000 | p100% c0% Jump+1; floor |
| 2040715 | Dark scroll for Shoes for Jump | 0.94% | 2000000 | 27000 | p30% c50% Jump+5,DEX+3,Speed+1; impact |
| 2040714 | Dark scroll for Shoes for Jump | 0.45% | 1200000 | 13000 | p70% c50% Jump+2,DEX+1; impact |
| 2040703 | Scroll for Shoes for Jump | 0.10% | 70000 | 10000 | p100% c0% Jump+1; floor |
| 2040607 | Dark scroll for Bottomwear for Jump | 0.09% | 2000000 | 10000 | p30% c50% Jump+4,EVA+2; floor |
| 2040606 | Dark scroll for Bottomwear for Jump | 0.16% | 1200000 | 10000 | p70% c50% Jump+2,EVA+1; floor |
| 2040617 | Scroll for Bottomwear for Jump 100% | 0.10% | 500000 | 10000 | p100% c0% Jump+1; floor |
| 2048000 | Scroll for Pet Equip. for Speed | 0.25% | 500000 | 10000 | p100% c0% Speed+1; floor |
| 2040717 | Dark scroll for Shoes for Speed | 0.18% | 2000000 | 10000 | p30% c50% Speed+3; floor |
| 2040716 | Dark scroll for Shoes for Speed | 0.33% | 1200000 | 10000 | p70% c50% Speed+2; floor |
| 2040706 | Scroll for Shoes for Speed | 0.25% | 500000 | 10000 | p100% c0% Speed+1; floor |
| 2040108 | Dark Scroll for Face Accessory for Avoidability | 0.43% | 2000000 | 12000 | p30% c50% EVA+2,DEX+2; impact |
| 2040109 | Dark Scroll for Face Accessory for Avoidability | 0.35% | 1200000 | 10000 | p70% c50% EVA+1,DEX+1; impact |
| 2040107 | Scroll for Face Accessory for Avoidability | 0.07% | 500000 | 10000 | p100% c0% EVA+1; floor |
| 2044808 | Scroll for Knuckle for Accuracy 30% | 4.13% | 2000000 | 120000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044806 | Scroll for Knuckle for Accuracy 70% | 5.04% | 1200000 | 150000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044805 | Scroll for Knuckle for Accuracy 100% | 0.71% | 500000 | 21000 | p100% c0% ACC+1; impact |
| 2044413 | Scroll for Pole-Arm for Accuracy 30% | 6.20% | 2000000 | 180000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044411 | Scroll for Pole-Arm for Accuracy 70% | 7.66% | 1200000 | 220000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044410 | Scroll for Pole-Arm for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2044313 | Scroll for Spear for Accuracy 30% | 6.20% | 2000000 | 180000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044311 | Scroll for Spear for Accuracy 70% | 7.66% | 1200000 | 220000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044310 | Scroll for Spear for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2044213 | Scroll for Two-Handed BW for Accuracy 30% | 6.00% | 2000000 | 170000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044211 | Scroll for Two-Handed BW for Accuracy 70% | 7.48% | 1200000 | 220000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044210 | Scroll for Two-Handed BW for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2044113 | Scroll for Two-Handed Axe for Accuracy 30% | 6.00% | 2000000 | 170000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044111 | Scroll for Two-Handed Axe for Accuracy 70% | 7.48% | 1200000 | 220000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044110 | Scroll for Two-Handed Axe for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2044013 | Scroll for Two-Handed Sword for Accuracy 30% | 6.28% | 2000000 | 180000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2044011 | Scroll for Two-Handed Sword for Accuracy 70% | 7.71% | 1200000 | 220000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2044010 | Scroll for Two-Handed Sword for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2043213 | Scroll for One-Handed BW for Accuracy 30% | 6.35% | 2000000 | 180000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2043211 | Scroll for One-Handed BW for Accuracy 70% | 7.77% | 1200000 | 230000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2043210 | Scroll for One-Handed BW for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2043113 | Scroll for One-Handed Axe for Accuracy 30% | 6.35% | 2000000 | 180000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2043111 | Scroll for One-Handed Axe for Accuracy 70% | 7.77% | 1200000 | 230000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2043110 | Scroll for One-Handed Axe for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2043018 | Scroll for One-Handed Sword for Accuracy 30% | 6.52% | 2000000 | 190000 | p30% c50% ACC+5,DEX+3,PAD+3; impact |
| 2043016 | Scroll for One-Handed Sword for Accuracy 70% | 7.91% | 1200000 | 230000 | p70% c50% ACC+3,DEX+2,PAD+1; impact |
| 2043015 | Scroll for One-Handed Sword for Accuracy 100% | 2.21% | 500000 | 64000 | p100% c0% ACC+1; impact |
| 2040200 | Scroll for Eye Accessory for Accuracy | 0.33% | 2000000 | 10000 | p10% c0% ACC+3,DEX+1; floor |
| 2040203 | Dark Scroll for Eye Accessory for Accuracy | 0.91% | 2000000 | 26000 | p30% c50% ACC+3,DEX+1; impact |
| 2040201 | Scroll for Eye Accessory for Accuracy | 1.11% | 1000000 | 32000 | p60% c0% ACC+2; impact |
| 2040204 | Dark Scroll for Eye Accessory for Accuracy | 1.25% | 1200000 | 36000 | p70% c50% ACC+2; impact |
| 2040202 | Scroll for Eye Accessory for Accuracy | 0.93% | 500000 | 27000 | p100% c0% ACC+1; impact |
| 2040015 | Dark Scroll for Helmet for Accuracy | 1.56% | 2000000 | 45000 | p30% c50% DEX+2,ACC+4; impact |
| 2040014 | Dark Scroll for Helmet for Accuracy | 1.68% | 1200000 | 49000 | p70% c50% DEX+1,ACC+2; impact |
| 2040018 | Scroll for Helmet for Accuracy | 0.93% | 500000 | 27000 | p100% c0% ACC+1; impact |
| 2049211 | Dark Scroll for Accessory for MP 30% | -0.08% | 2000000 | 10000 | p30% c50% MMP+30; floor |
| 2049210 | Dark Scroll for Accessory for MP 70% | -0.03% | 1200000 | 10000 | p70% c50% MMP+10; floor |
| 2041033 | Dark scroll for Cape for MP | -0.08% | 2000000 | 10000 | p30% c50% MMP+20; floor |
| 2041032 | Dark scroll for Cape for MP | -0.03% | 1200000 | 10000 | p70% c50% MMP+10; floor |
| 2041009 | Scroll for Cape for MP | 0.00% | 500000 | 10000 | p100% c0% MMP+5; floor |
| 2049209 | Dark Scroll for Accessory for HP 30% | 0.04% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2049208 | Dark Scroll for Accessory for HP 70% | 0.06% | 1200000 | 10000 | p70% c50% MHP+10; floor |
| 2041031 | Dark scroll for Cape for HP | -0.00% | 2000000 | 10000 | p30% c50% MHP+20; floor |
| 2041030 | Dark scroll for Cape for HP | 0.06% | 1200000 | 10000 | p70% c50% MHP+10; floor |
| 2041006 | Scroll for Cape for HP | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040909 | Dark scroll for Shield for HP | 0.04% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040908 | Dark scroll for Shield for HP | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040926 | Scroll for Shield for HP 100% | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040813 | Dark scroll for Gloves for HP | 0.04% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040812 | Dark scroll for Gloves for HP | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040823 | Scroll for Gloves for HP 100% | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040609 | Dark scroll for Bottomwear for HP | 0.05% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040608 | Dark scroll for Bottomwear for HP | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040620 | Scroll for Bottomwear for HP 100% | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040409 | Dark scroll for Topwear for HP | 0.05% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040408 | Dark scroll for Topwear for HP | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040420 | Scroll for Topwear for HP 100% | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040327 | Scroll for Earring for HP 30% | 0.04% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040325 | Scroll for Earring for HP 70% | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040324 | Scroll for Earring for HP 100% | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040103 | Dark Scroll for Face Accessory for HP | 0.04% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040104 | Dark Scroll for Face Accessory for HP | 0.11% | 1200000 | 10000 | p70% c50% MHP+15; floor |
| 2040102 | Scroll for Face Accessory for HP | 0.07% | 500000 | 10000 | p100% c0% MHP+5; floor |
| 2040011 | Dark Scroll for Helmet for HP | 0.07% | 2000000 | 10000 | p30% c50% MHP+30; floor |
| 2040010 | Scroll for Helmet for HP | 0.07% | 1200000 | 10000 | p70% c50% MHP+10; floor |
| 2040003 | Scroll for Helmet for HP | 0.07% | 70000 | 10000 | p100% c0% MHP+5; floor |
| 2043802 | Scroll for Staff for Magic Att. | 0.64% | 1000000 | 19000 | p10% c0% MAD+5,INT+3,MDD+1; impact |
| 2043805 | Dark scroll for Staff for Magic Att. | 1.76% | 2000000 | 51000 | p30% c50% MAD+5,INT+3,MDD+1; impact |
| 2043801 | Scroll for Staff for Magic Att. | 1.50% | 500000 | 44000 | p60% c0% MAD+2,INT+1; impact |
| 2043804 | Dark scroll for Staff for Magic Att. | 1.68% | 1200000 | 49000 | p70% c50% MAD+2,INT+1; impact |
| 2043800 | Scroll for Staff for Magic Att. | 1.15% | 500000 | 33000 | p100% c0% MAD+1; impact |
| 2043702 | Scroll for Wand for Magic Att. | 0.64% | 1000000 | 19000 | p10% c0% MAD+5,INT+3,MDD+1; impact |
| 2043705 | Dark scroll for Wand for Magic Att. | 1.76% | 2000000 | 51000 | p30% c50% MAD+5,INT+3,MDD+1; impact |
| 2043701 | Scroll for Wand for Magic Att. | 1.50% | 500000 | 44000 | p60% c0% MAD+2,INT+1; impact |
| 2043704 | Dark scroll for Wand for Magic Att. | 1.68% | 1200000 | 49000 | p70% c50% MAD+2,INT+1; impact |
| 2043700 | Scroll for Wand for Magic Att. | 1.15% | 500000 | 33000 | p100% c0% MAD+1; impact |
| 2043007 | Dark Scroll for One-Handed Sword for Magic Att. | 0.00% | 2000000 | 10000 | p30% c50% MAD+2,INT+2,MDD+1; floor |
| 2043006 | Dark Scroll for One-Handed Sword for Magic Att. | 0.00% | 1200000 | 10000 | p70% c50% MAD+1,INT+1; floor |
| 2043010 | Scroll for One-Handed Sword for Magic Att. | 0.00% | 500000 | 10000 | p100% c0% MAD+1; floor |
| 2040920 | Scroll for Shield for Magic Att. | 0.39% | 1500000 | 11000 | p10% c0% MAD+3,INT+2; impact |
| 2040922 | Dark Scroll for Shield for Magic Att. | 1.07% | 2000000 | 31000 | p30% c50% MAD+3,INT+2; impact |
| 2040919 | Scroll for Shield for Magic Att. | 1.50% | 1000000 | 44000 | p60% c0% MAD+2,INT+1; impact |
| 2040921 | Dark Scroll for Shield for Magic Att. | 1.71% | 1200000 | 50000 | p70% c50% MAD+2,INT+1; impact |
| 2040918 | Scroll for Shield for Magic Att. | 1.15% | 500000 | 33000 | p100% c0% MAD+1; impact |
| 2040816 | Scroll for Gloves for Magic Att. | 0.41% | 1500000 | 12000 | p10% c0% INT+3,MAD+3,MDD+1; impact |
| 2040815 | Dark Scroll for Gloves for Magic Att. | 1.13% | 2000000 | 33000 | p30% c50% MAD+3,INT+3,MDD+1; impact |
| 2040817 | Scroll for Gloves for Magic Att. | 0.81% | 1000000 | 24000 | p60% c0% MAD+1,INT+1; impact |
| 2040814 | Dark Scroll for Gloves for Magic Att. | 0.91% | 1200000 | 26000 | p70% c50% MAD+1,INT+1; impact |
| 2040818 | Scroll for Gloves for Magic Att. | 1.15% | 500000 | 33000 | p100% c0% MAD+1; impact |
| 2044902 | Scroll for Gun for ATT | 1.28% | 1000000 | 37000 | p10% c0% PAD+5,ACC+3,DEX+1; impact |
| 2044904 | Scroll for Gun for Attack 30% | 3.68% | 2000000 | 110000 | p30% c50% PAD+5,ACC+3,DEX+1; impact |
| 2044901 | Scroll for Gun for Attack 60% | 2.87% | 500000 | 83000 | p60% c0% PAD+2,ACC+1; impact |
| 2044903 | Scroll for Gun for Attack 70% | 3.28% | 1200000 | 95000 | p70% c50% PAD+2,ACC+1; impact |
| 2044900 | Scroll for Gun for Attack 100% | 2.39% | 500000 | 69000 | p100% c0% PAD+1; NPC cap |
| 2044802 | Scroll for Knuckler for ATT | 1.91% | 1000000 | 56000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044804 | Scroll for Knuckler for Attack 30% | 5.59% | 2000000 | 160000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044801 | Scroll for Knuckler for Attack 60% | 4.32% | 500000 | 130000 | p60% c0% PAD+2,STR+1; impact |
| 2044803 | Scroll for Knuckler for Attack 70% | 4.98% | 1200000 | 140000 | p70% c50% PAD+2,STR+1; impact |
| 2044800 | Scroll for Knuckler for Attack 100% | 3.09% | 500000 | 69000 | p100% c0% PAD+1; NPC cap |
| 2044702 | Scroll for Claw for ATT | 1.95% | 1000000 | 56000 | p10% c0% PAD+5,ACC+3,LUK+1; impact |
| 2044705 | Dark scroll for Claw for ATT | 5.68% | 2000000 | 160000 | p30% c50% PAD+5,ACC+3,LUK+1; impact |
| 2044701 | Scroll for Claw for ATT | 4.34% | 500000 | 130000 | p60% c0% PAD+2,ACC+1; impact |
| 2044704 | Dark Scroll for Claw for ATT | 5.00% | 1200000 | 150000 | p70% c50% PAD+2,ACC+1; impact |
| 2044700 | Scroll for Claw for ATT | 3.21% | 140000 | 69000 | p100% c0% PAD+1; NPC cap |
| 2044602 | Scroll for Crossbow for ATT | 1.15% | 1000000 | 33000 | p10% c0% PAD+5,ACC+3,DEX+1; impact |
| 2044605 | Dark scroll for Crossbow for ATT | 3.29% | 2000000 | 96000 | p30% c50% PAD+5,ACC+3,DEX+1; impact |
| 2044601 | Scroll for Crossbow for ATT | 2.57% | 500000 | 74000 | p60% c0% PAD+2,ACC+1; impact |
| 2044604 | Dark scroll for Crossbow for ATT | 2.93% | 1200000 | 85000 | p70% c50% PAD+2,ACC+1; impact |
| 2044600 | Scroll for Crossbow for ATT | 2.14% | 500000 | 62000 | p100% c0% PAD+1; impact |
| 2044502 | Scroll for Bow for ATT | 1.12% | 1000000 | 32000 | p10% c0% PAD+5,ACC+3,DEX+1; impact |
| 2044505 | Dark scroll for Bow for ATT | 3.19% | 2000000 | 93000 | p30% c50% PAD+5,ACC+3,DEX+1; impact |
| 2044501 | Scroll for Bow for ATT | 2.49% | 500000 | 72000 | p60% c0% PAD+2,ACC+1; impact |
| 2044504 | Dark scroll for Bow for ATT | 2.84% | 1200000 | 82000 | p70% c50% PAD+2,ACC+1; impact |
| 2044500 | Scroll for Bow for ATT | 2.07% | 500000 | 60000 | p100% c0% PAD+1; impact |
| 2044402 | Scroll for Pole Arm for ATT | 1.32% | 1000000 | 38000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044405 | Dark scroll for Pole Arm for ATT | 3.79% | 2000000 | 110000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044401 | Scroll for Pole Arm for ATT | 2.94% | 500000 | 85000 | p60% c0% PAD+2,STR+1; impact |
| 2044404 | Dark scroll for Pole Arm for ATT | 3.37% | 1200000 | 98000 | p70% c50% PAD+2,STR+1; impact |
| 2044400 | Scroll for Pole Arm for ATT | 2.04% | 140000 | 59000 | p100% c0% PAD+1; impact |
| 2044302 | Scroll for Spear for ATT | 1.32% | 1000000 | 38000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044305 | Dark scroll for Spear for ATT | 3.79% | 2000000 | 110000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044301 | Scroll for Spear for ATT | 2.94% | 500000 | 85000 | p60% c0% PAD+2,STR+1; impact |
| 2044304 | Dark scroll for Spear for ATT | 3.37% | 1200000 | 98000 | p70% c50% PAD+2,STR+1; impact |
| 2044300 | Scroll for Spear for ATT | 2.04% | 140000 | 59000 | p100% c0% PAD+1; impact |
| 2044202 | Scroll for Two-handed BW for ATT | 1.23% | 1000000 | 36000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044205 | Dark scroll for Two-handed BW for ATT | 3.52% | 2000000 | 100000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044201 | Scroll for Two-handed BW for ATT | 2.73% | 500000 | 79000 | p60% c0% PAD+2,STR+1; impact |
| 2044204 | Dark scroll for Two-handed BW for ATT | 3.12% | 1200000 | 90000 | p70% c50% PAD+2,STR+1; impact |
| 2044200 | Scroll for Two-handed BW for ATT | 1.87% | 140000 | 54000 | p100% c0% PAD+1; impact |
| 2044102 | Scroll for Two-handed Axe for ATT | 1.23% | 1000000 | 36000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044105 | Dark scroll for Two-handed Axe for ATT | 3.52% | 2000000 | 100000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044101 | Scroll for Two-handed Axe for ATT | 2.73% | 500000 | 79000 | p60% c0% PAD+2,STR+1; impact |
| 2044104 | Dark scroll for Two-handed Axe for ATT | 3.12% | 1200000 | 90000 | p70% c50% PAD+2,STR+1; impact |
| 2044100 | Scroll for Two-handed Axe for ATT | 1.87% | 140000 | 54000 | p100% c0% PAD+1; impact |
| 2044002 | Scroll for Two-handed Sword for ATT | 1.38% | 1000000 | 40000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2044005 | Dark scroll for Two-handed Sword for ATT | 3.99% | 2000000 | 120000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2044001 | Scroll for Two-handed Sword for ATT | 3.10% | 500000 | 90000 | p60% c0% PAD+2,STR+1; impact |
| 2044004 | Dark scroll for Two-handed Sword for ATT | 3.55% | 1200000 | 100000 | p70% c50% PAD+2,STR+1; impact |
| 2044000 | Scroll for Two-handed Sword for ATT | 2.17% | 140000 | 63000 | p100% c0% PAD+1; impact |
| 2043302 | Scroll for Dagger for ATT | 1.47% | 1000000 | 43000 | p10% c0% PAD+5,LUK+3,PDD+1; impact |
| 2043305 | Dark scroll for Dagger for ATT | 4.26% | 2000000 | 120000 | p30% c50% PAD+5,LUK+3,PDD+1; impact |
| 2043301 | Scroll for Dagger for ATT | 3.19% | 500000 | 93000 | p60% c0% PAD+2,LUK+1; impact |
| 2043304 | Dark scroll for Dagger for ATT | 3.65% | 1200000 | 110000 | p70% c50% PAD+2,LUK+1; impact |
| 2043300 | Scroll for Dagger for ATT | 2.21% | 140000 | 64000 | p100% c0% PAD+1; impact |
| 2043202 | Scroll for One-Handed BW for ATT | 1.42% | 1000000 | 41000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2043205 | Dark scroll for One-Handed BW for ATT | 4.09% | 2000000 | 120000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2043201 | Scroll for One-Handed BW for ATT | 3.18% | 500000 | 92000 | p60% c0% PAD+2,STR+1; impact |
| 2043204 | Dark scroll for One-Handed BW for ATT | 3.64% | 1200000 | 110000 | p70% c50% PAD+2,STR+1; impact |
| 2043200 | Scroll for One-Handed BW for ATT | 2.23% | 140000 | 65000 | p100% c0% PAD+1; impact |
| 2043102 | Scroll for One-Handed Axe for ATT | 1.42% | 1000000 | 41000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2043105 | Dark scroll for One-Handed Axe for ATT | 4.09% | 2000000 | 120000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2043101 | Scroll for One-Handed Axe for ATT | 3.18% | 500000 | 92000 | p60% c0% PAD+2,STR+1; impact |
| 2043104 | Dark scroll for One-Handed Axe for ATT | 3.64% | 1200000 | 110000 | p70% c50% PAD+2,STR+1; impact |
| 2043100 | Scroll for One-Handed Axe for ATT | 2.23% | 140000 | 65000 | p100% c0% PAD+1; impact |
| 2043002 | Scroll for One-Handed Sword for ATT | 1.50% | 1000000 | 43000 | p10% c0% PAD+5,STR+3,PDD+1; impact |
| 2043005 | Dark scroll for One-Handed Sword for ATT | 4.33% | 2000000 | 130000 | p30% c50% PAD+5,STR+3,PDD+1; impact |
| 2043001 | Scroll for One-Handed Sword for ATT | 3.37% | 500000 | 98000 | p60% c0% PAD+2,STR+1; impact |
| 2043004 | Dark scroll for One-Handed Sword for ATT | 3.86% | 1200000 | 110000 | p70% c50% PAD+2,STR+1; impact |
| 2043000 | Scroll for One-Handed Sword for ATT | 2.38% | 140000 | 69000 | p100% c0% PAD+1; impact |
| 2040915 | Scroll for Shield for Weapon Att. | 0.86% | 1500000 | 25000 | p10% c0% PAD+3,STR+2; impact |
| 2040917 | Dark Scroll for Shield for Weapon Att. | 2.49% | 2000000 | 72000 | p30% c50% PAD+3,STR+2; impact |
| 2040914 | Scroll for Shield for Weapon Att. | 3.29% | 1000000 | 95000 | p60% c0% PAD+2,STR+1; impact |
| 2040916 | Dark Scroll for Shield for Weapon Att. | 3.80% | 1200000 | 110000 | p70% c50% PAD+2,STR+1; impact |
| 2040805 | Scroll for Gloves for ATT | 0.73% | 1500000 | 21000 | p10% c0% PAD+3; impact |
| 2040811 | Dark scroll for Gloves for ATT | 2.10% | 2000000 | 61000 | p30% c50% PAD+3; impact |
| 2040804 | Scroll for Gloves for ATT | 2.91% | 1000000 | 84000 | p60% c0% PAD+2; impact |
| 2040810 | Dark scroll for Gloves for ATT | 3.36% | 1200000 | 97000 | p70% c50% PAD+2; impact |
| 2040803 | Scroll for Gloves for ATT | 2.43% | 500000 | 70000 | p100% c0% PAD+1; impact |
| 2040760 | Scroll for Shoes for ATT | 0.73% | 1500000 | 21000 | p10% c0% PAD+3; impact |
| 2040759 | Scroll for Shoes for ATT | 2.91% | 1000000 | 84000 | p60% c0% PAD+2; impact |
| 2040758 | Scroll for Shoes for ATT | 2.43% | 500000 | 70000 | p100% c0% PAD+1; impact |
| 2040120 | Shiny Nose Bandage 30% | 0.58% | 2000000 | 17000 | p30% c0% PAD+1; impact |
| 2049207 | Dark Scroll for Accessory for LUK 30% | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2049206 | Dark Scroll for Accessory for LUK 70% | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2041311 | Scroll for Belts for LUK 10% | 0.32% | 2000000 | 10000 | p10% c0% LUK+3; floor |
| 2041319 | Dark Scroll for Belts for LUK 30% | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2041310 | Scroll for Belts for LUK 60% | 0.94% | 1000000 | 27000 | p60% c0% LUK+2; impact |
| 2041318 | Dark Scroll for Belts for LUK 70% | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2041309 | Scroll for Belts for LUK 100% | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2041111 | Scroll for Rings for LUK 10% | 0.32% | 1000000 | 10000 | p10% c0% LUK+3; floor |
| 2041119 | Dark Scroll for Rings for LUK 30% | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2041110 | Scroll for Rings for LUK 60% | 0.94% | 500000 | 27000 | p60% c0% LUK+2; impact |
| 2041118 | Dark Scroll for Rings for LUK 70% | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2041109 | Scroll for Rings for LUK 100% | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2041023 | Scroll for Cape for LUK | 0.32% | 1000000 | 10000 | p10% c0% LUK+3; floor |
| 2041041 | Dark scroll for Cape for LUK | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2041022 | Scroll for Cape for LUK | 0.94% | 500000 | 27000 | p60% c0% LUK+2; impact |
| 2041040 | Dark scroll for Cape for LUK | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2041021 | Scroll for Cape for LUK | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2040925 | Scroll for Shield for LUK 10% | 0.32% | 1000000 | 10000 | p10% c0% LUK+3; floor |
| 2040907 | Dark scroll for Shield for LUK | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2040924 | Scroll for Shield for LUK 60% | 0.94% | 500000 | 27000 | p60% c0% LUK+2; impact |
| 2040906 | Dark scroll for Shield for LUK | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2040923 | Scroll for Shield for LUK 100% | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2040517 | Scroll for Overall Armor for LUK | 0.58% | 1000000 | 17000 | p10% c0% LUK+5,EVA+3,ACC+1; impact |
| 2040521 | Dark scroll for Overall Armor for LUK | 1.54% | 2000000 | 45000 | p30% c50% LUK+5,EVA+3,ACC+1; impact |
| 2040516 | Scroll for Overall Armor for LUK | 0.99% | 500000 | 29000 | p60% c0% LUK+2,EVA+1; impact |
| 2040520 | Dark scroll for Overall Armor for LUK | 1.07% | 1200000 | 31000 | p70% c50% LUK+2,EVA+1; impact |
| 2040515 | Scroll for Overall Armor for LUK | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2040427 | Scroll for Topwear for LUK 10% | 0.32% | 1000000 | 10000 | p10% c0% LUK+3; floor |
| 2040426 | Scroll for Topwear for LUK 30% | 0.88% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2040411 | Dark Scroll for Topwear for LUK | 0.95% | 2000000 | 27000 | p30% c50% LUK+3,EVA+3; impact |
| 2040425 | Scroll for Topwear for LUK 60% | 0.94% | 500000 | 27000 | p60% c0% LUK+2; impact |
| 2040424 | Scroll for Topwear for LUK 70% | 1.07% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2040410 | Dark Scroll for Topwear for LUK | 1.12% | 1200000 | 33000 | p70% c50% LUK+2,EVA+1; impact |
| 2040423 | Scroll for Topwear for LUK 100% | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2040414 | Scroll for Topwear for LUK | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2040323 | Scroll for Earring for LUK 10% | 0.32% | 1000000 | 10000 | p10% c0% LUK+3; floor |
| 2040322 | Scroll for Earring for LUK 30% | 0.87% | 2000000 | 25000 | p30% c50% LUK+3; impact |
| 2040321 | Scroll for Earring for LUK 60% | 0.94% | 500000 | 27000 | p60% c0% LUK+2; impact |
| 2040320 | Scroll for Earring for LUK 70% | 1.06% | 1200000 | 31000 | p70% c50% LUK+2; impact |
| 2040319 | Scroll for Earring for LUK 100% | 0.86% | 500000 | 25000 | p100% c0% LUK+1; impact |
| 2049205 | Dark Scroll for Accessory for INT 30% | 0.09% | 2000000 | 10000 | p30% c50% INT+3; floor |
| 2049204 | Dark Scroll for Accessory for INT 70% | 0.24% | 1200000 | 10000 | p70% c50% INT+2; floor |
| 2041305 | Scroll for Belts for INT 10% | 0.06% | 2000000 | 10000 | p10% c0% INT+3; floor |
| 2041315 | Dark Scroll for Belts for INT 30% | 0.09% | 2000000 | 10000 | p30% c50% INT+3; floor |
| 2041304 | Scroll for Belts for INT 60% | 0.24% | 1000000 | 10000 | p60% c0% INT+2; floor |
| 2041314 | Dark Scroll for Belts for INT 70% | 0.24% | 1200000 | 10000 | p70% c50% INT+2; floor |
| 2041303 | Scroll for Belts for INT 100% | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2041105 | Scroll for Rings for INT 10% | 0.06% | 1000000 | 10000 | p10% c0% INT+3; floor |
| 2041115 | Dark Scroll for Rings for INT 30% | 0.09% | 2000000 | 10000 | p30% c50% INT+3; floor |
| 2041104 | Scroll for Rings for INT 60% | 0.24% | 500000 | 10000 | p60% c0% INT+2; floor |
| 2041114 | Dark Scroll for Rings for INT 70% | 0.24% | 1200000 | 10000 | p70% c50% INT+2; floor |
| 2041103 | Scroll for Rings for INT 100% | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2041017 | Scroll for Cape for INT | 0.06% | 1000000 | 10000 | p10% c0% INT+3; floor |
| 2041037 | Dark scroll for Cape for INT | 0.09% | 2000000 | 10000 | p30% c50% INT+3; floor |
| 2041016 | Scroll for Cape for INT | 0.24% | 500000 | 10000 | p60% c0% INT+2; floor |
| 2041036 | Dark scroll for Cape for INT | 0.24% | 1200000 | 10000 | p70% c50% INT+2; floor |
| 2041015 | Scroll for Cape for INT | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2040514 | Scroll for Overall Armor for INT | 0.10% | 1000000 | 10000 | p10% c0% INT+5,MDD+3,MMP+10; floor |
| 2040519 | Dark scroll for Overall Armor for INT | 0.11% | 2000000 | 10000 | p30% c50% INT+5,MDD+3,MMP+10; floor |
| 2040513 | Scroll for Overall Armor for INT | 0.24% | 500000 | 10000 | p60% c0% INT+2,MDD+1; floor |
| 2040518 | Dark scroll for Overall Armor for INT | 0.19% | 1200000 | 10000 | p70% c50% INT+2,MDD+1; floor |
| 2040512 | Scroll for Overall Armor for INT | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2040302 | Scroll for Earring for INT | 0.64% | 1000000 | 19000 | p10% c0% MAD+5,INT+3,MDD+1; impact |
| 2040305 | Dark scroll for Earring for INT | 1.83% | 2000000 | 53000 | p30% c50% MAD+5,INT+3,MDD+1; impact |
| 2040301 | Scroll for Earring for INT | 1.50% | 500000 | 44000 | p60% c0% MAD+2,INT+1; impact |
| 2040304 | Dark scroll for Earring for INT | 1.71% | 1200000 | 50000 | p70% c50% MAD+2,INT+1; impact |
| 2040300 | Scroll for Earring for INT | 1.15% | 500000 | 33000 | p100% c0% MAD+1; impact |
| 2040205 | Scroll for Eye Accessory for INT | 0.06% | 1000000 | 10000 | p10% c0% INT+3,MDD+2; floor |
| 2040208 | Dark Scroll for Eye Accessory for INT | 0.09% | 2000000 | 10000 | p30% c50% INT+3,MDD+2; floor |
| 2040206 | Scroll for Eye Accessory for INT | 0.12% | 500000 | 10000 | p60% c0% INT+1,MDD+1; floor |
| 2040209 | Dark Scroll for Eye Accessory for INT | 0.10% | 1200000 | 10000 | p70% c50% INT+1,MDD+1; floor |
| 2040207 | Scroll for Eye Accessory for INT | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2040026 | Scroll for Helmet for INT 10% | 0.06% | 1000000 | 10000 | p10% c0% INT+3; floor |
| 2040013 | Dark Scroll for Helmet for INT | 0.13% | 2000000 | 10000 | p30% c50% INT+3; floor |
| 2040025 | Scroll for Helmet for INT 60% | 0.24% | 500000 | 10000 | p60% c0% INT+2; floor |
| 2040012 | Dark Scroll for Helmet for INT | 0.25% | 1200000 | 10000 | p70% c50% INT+2; floor |
| 2040024 | Scroll for Helmet for INT 100% | 0.20% | 500000 | 10000 | p100% c0% INT+1; floor |
| 2049203 | Dark Scroll for Accessory for DEX 30% | 0.62% | 2000000 | 18000 | p30% c50% DEX+3; impact |
| 2049202 | Dark Scroll for Accessory for DEX 70% | 1.00% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2041308 | Scroll for Belts for DEX 10% | 0.24% | 2000000 | 10000 | p10% c0% DEX+3; floor |
| 2041317 | Dark Scroll for Belts for DEX 30% | 0.62% | 2000000 | 18000 | p30% c50% DEX+3; impact |
| 2041307 | Scroll for Belts for DEX 60% | 0.89% | 1000000 | 26000 | p60% c0% DEX+2; impact |
| 2041316 | Dark Scroll for Belts for DEX 70% | 1.00% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2041306 | Scroll for Belts for DEX 100% | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2041108 | Scroll for Rings for DEX 10% | 0.24% | 1000000 | 10000 | p10% c0% DEX+3; floor |
| 2041117 | Dark Scroll for Rings for DEX 30% | 0.62% | 2000000 | 18000 | p30% c50% DEX+3; impact |
| 2041107 | Scroll for Rings for DEX 60% | 0.89% | 500000 | 26000 | p60% c0% DEX+2; impact |
| 2041116 | Dark Scroll for Rings for DEX 70% | 1.00% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2041106 | Scroll for Rings for DEX 100% | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2041020 | Scroll for Cape for DEX | 0.24% | 1000000 | 10000 | p10% c0% DEX+3; floor |
| 2041039 | Dark scroll for Cape for DEX | 0.62% | 2000000 | 18000 | p30% c50% DEX+3; impact |
| 2041019 | Scroll for Cape for DEX | 0.89% | 500000 | 26000 | p60% c0% DEX+2; impact |
| 2041038 | Dark scroll for Cape for DEX | 1.00% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2041018 | Scroll for Cape for DEX | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2040802 | Scroll for Gloves for DEX | 0.24% | 1000000 | 10000 | p10% c0% ACC+5,DEX+3,EVA+1; floor |
| 2040809 | Dark scroll for Gloves for DEX | 0.64% | 2000000 | 19000 | p30% c50% ACC+5,DEX+3,EVA+1; impact |
| 2040801 | Scroll for Gloves for DEX | 0.44% | 500000 | 13000 | p60% c0% ACC+2,DEX+1; impact |
| 2040808 | Dark scroll for Gloves for DEX | 0.48% | 1200000 | 14000 | p70% c50% ACC+2,DEX+1; impact |
| 2040800 | Scroll for Gloves for DEX | 0.00% | 500000 | 10000 | p100% c0% ACC+1; floor |
| 2040702 | Scroll for Shoes for DEX | 0.06% | 1000000 | 10000 | p10% c0% EVA+5,ACC+3,Speed+1; floor |
| 2040713 | Dark scroll for Shoes for DEX | 0.13% | 2000000 | 10000 | p30% c50% EVA+5,ACC+3,Speed+1; floor |
| 2040701 | Scroll for Shoes for DEX | 0.08% | 500000 | 10000 | p60% c0% EVA+2,ACC+1; floor |
| 2040712 | Dark scroll for Shoes for DEX | 0.07% | 1200000 | 10000 | p70% c50% EVA+2,ACC+1; floor |
| 2040700 | Scroll for Shoes for DEX | 0.07% | 70000 | 10000 | p100% c0% EVA+1; floor |
| 2040627 | Scroll for Bottomwear for DEX 10% | 0.26% | 1000000 | 10000 | p10% c0% DEX+3,ACC+2,Speed+1; floor |
| 2040626 | Scroll for Bottomwear for DEX 30% | 0.71% | 2000000 | 21000 | p30% c50% DEX+3,ACC+2,Speed+1; impact |
| 2040611 | Dark Scroll for Bottomwear for DEX | 0.86% | 2000000 | 25000 | p30% c50% DEX+3,Speed+3; impact |
| 2040625 | Scroll for Bottomwear for DEX 60% | 0.89% | 500000 | 26000 | p60% c0% DEX+2,ACC+1; impact |
| 2040624 | Scroll for Bottomwear for DEX 70% | 1.00% | 1200000 | 29000 | p70% c50% DEX+2,ACC+1; impact |
| 2040610 | Dark Scroll for Bottomwear for DEX | 1.18% | 1200000 | 34000 | p70% c50% DEX+2,Speed+1; impact |
| 2040623 | Scroll for Bottomwear for DEX 100% | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2040614 | Scroll for Bottomwear for DEX | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2040502 | Scroll for Overall Armor for DEX | 0.41% | 1000000 | 12000 | p10% c0% DEX+5,ACC+3,Speed+1; impact |
| 2040509 | Dark scroll for Overall Armor for DEX | 1.03% | 2000000 | 30000 | p30% c50% DEX+5,ACC+3,Speed+1; impact |
| 2040501 | Scroll for Overall Armor for DEX | 0.89% | 500000 | 26000 | p60% c0% DEX+2,ACC+1; impact |
| 2040508 | Dark scroll for Overall Armor for DEX | 0.95% | 1200000 | 28000 | p70% c50% DEX+2,ACC+1; impact |
| 2040500 | Scroll for Overall Armor for DEX | 0.74% | 70000 | 21000 | p100% c0% DEX+1; impact |
| 2040318 | Scroll for Earring for DEX 10% | 0.24% | 1000000 | 10000 | p10% c0% DEX+3; floor |
| 2040307 | Dark scroll for Earring for DEX | 0.62% | 2000000 | 18000 | p30% c50% DEX+3; impact |
| 2040317 | Scroll for Earring for DEX 60% | 0.89% | 500000 | 26000 | p60% c0% DEX+2; impact |
| 2040306 | Dark scroll for Earring for DEX | 1.00% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2040316 | Scroll for Earring for DEX 100% | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2040031 | Scroll for Helmet for DEX 10% | 0.24% | 1000000 | 10000 | p10% c0% DEX+3; floor |
| 2040030 | Scroll for Helmet for DEX 30% | 0.66% | 2000000 | 19000 | p30% c50% DEX+3; impact |
| 2040029 | Scroll for Helmet for DEX 60% | 0.89% | 500000 | 26000 | p60% c0% DEX+2; impact |
| 2040028 | Scroll for Helmet for DEX 70% | 1.01% | 1200000 | 29000 | p70% c50% DEX+2; impact |
| 2040027 | Scroll for Helmet for DEX 100% | 0.74% | 500000 | 21000 | p100% c0% DEX+1; impact |
| 2049201 | Dark Scroll for Accessory for STR 30% | 0.67% | 2000000 | 19000 | p30% c50% STR+3; impact |
| 2049200 | Dark Scroll for Accessory for STR 70%   | 1.10% | 1200000 | 32000 | p70% c50% STR+2; impact |
| 2041302 | Scroll for Belts for STR 10% | 0.25% | 2000000 | 10000 | p10% c0% STR+3; floor |
| 2041313 | Dark Scroll for Belts for STR 30% | 0.67% | 2000000 | 19000 | p30% c50% STR+3; impact |
| 2041301 | Scroll for Belts for STR 60% | 0.98% | 1000000 | 28000 | p60% c0% STR+2; impact |
| 2041312 | Dark Scroll for Belts for STR 70% | 1.10% | 1200000 | 32000 | p70% c50% STR+2; impact |
| 2041300 | Scroll for Belts for STR 100% | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |
| 2041102 | Scroll for Rings for STR 10% | 0.25% | 1000000 | 10000 | p10% c0% STR+3; floor |
| 2041113 | Dark Scroll for Rings for STR 30% | 0.67% | 2000000 | 19000 | p30% c50% STR+3; impact |
| 2041101 | Scroll for Rings for STR 60% | 0.98% | 500000 | 28000 | p60% c0% STR+2; impact |
| 2041112 | Dark Scroll for Rings for STR 70% | 0.02% | 1200000 | 10000 | p70% c50% MHP+10; floor |
| 2041100 | Scroll for Ring for STR 100% | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |
| 2041014 | Scroll for Cape for STR | 0.25% | 1000000 | 10000 | p10% c0% STR+3; floor |
| 2041035 | Dark scroll for Cape for STR | 0.67% | 2000000 | 19000 | p30% c50% STR+3; impact |
| 2041013 | Scroll for Cape for STR | 0.98% | 500000 | 28000 | p60% c0% STR+2; impact |
| 2041034 | Dark scroll for Cape for STR | 1.10% | 1200000 | 32000 | p70% c50% STR+2; impact |
| 2041012 | Scroll for Cape for STR | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |
| 2040933 | Scroll for Shield for STR 10% | 0.25% | 1000000 | 10000 | p10% c0% STR+3; floor |
| 2040932 | Scroll for Shield for STR 30% | 0.67% | 2000000 | 19000 | p30% c50% STR+3; impact |
| 2040931 | Scroll for Shield for STR 60% | 0.98% | 500000 | 28000 | p60% c0% STR+2; impact |
| 2040930 | Scroll for Shield for STR 70% | 1.10% | 1200000 | 32000 | p70% c50% STR+2; impact |
| 2040929 | Scroll for Shield for STR 100% | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |
| 2040534 | Scroll for Overall for STR 10% | 0.51% | 1000000 | 15000 | p10% c0% STR+5,PDD+3,MHP+5; impact |
| 2040533 | Scroll for Overall for STR 30% | 1.32% | 2000000 | 38000 | p30% c50% STR+5,PDD+3,MHP+5; impact |
| 2040532 | Scroll for Overall for STR 60% | 1.15% | 500000 | 33000 | p60% c0% STR+2,PDD+1; impact |
| 2040531 | Scroll for Overall for STR 70% | 1.26% | 1200000 | 37000 | p70% c50% STR+2,PDD+1; impact |
| 2040530 | Scroll for Overall for STR 100% | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |
| 2040419 | Scroll for Topwear for STR 10% | 0.25% | 1000000 | 10000 | p10% c0% STR+3; floor |
| 2040407 | Dark scroll for Topwear for STR | 0.68% | 2000000 | 20000 | p30% c50% STR+3; impact |
| 2040418 | Scroll for Topwear for STR 60% | 0.98% | 500000 | 28000 | p60% c0% STR+2; impact |
| 2040406 | Dark scroll for Topwear for STR | 1.11% | 1200000 | 32000 | p70% c50% STR+2; impact |
| 2040417 | Scroll for Topwear for STR 100% | 0.81% | 500000 | 24000 | p100% c0% STR+1; impact |

## Inkwell (9000069)

| id | name | use lvl | impact | old | new | reason |
|---|---|---|---|---|---|---|
| 2000005 | Power Elixir | - | - | 10000 | 6000 | same price as POTION-SHOP.md |
| 3010116 | ? | - | - | 1000000 | 1000000 | kept, no comparable |
| 1122017 | Pendant of the Spirit | 0 | - | 100000000 | 870000 | +30% EXP as 30% damage-equivalent |
| 1003016 | Wild Wolf Bandana | 70 | 79.1% | 20000000 | 2500000 | impact; comparable 1002048 @160000 |
| 1082002 | Work Gloves | 10 | 0.6% | 100000 | 68000 | impact; comparable none @50000 |
| 1082149 | Brown Work Gloves | 10 | 5.8% | 5000000 | 220000 | impact; comparable none @50000 |
| 1082145 | Yellow Work Gloves | 10 | 0.7% | 1000000 | 71000 | impact; comparable none @50000 |
| 1082146 | Red Work Gloves | 10 | 1.6% | 1000000 | 97000 | impact; comparable none @50000 |
| 1082147 | Blue Work Gloves | 10 | 1.7% | 1000000 | 99000 | impact; comparable none @50000 |
| 1082148 | Purple Work Gloves | 10 | 1.4% | 1000000 | 92000 | impact; comparable none @50000 |
| 1082150 | Grey Work Gloves | 10 | 1.0% | 1000000 | 78000 | impact; comparable none @50000 |
| 1082223 | Stormcaster Gloves | 50 | 17.0% | 10000000 | 540000 | impact; comparable none @50000 |
| 1102041 | Pink Adventurer Cape | 50 | 8.4% | 5000000 | 290000 | impact; comparable none @50000 |
| 1102040 | Yellow Adventurer Cape | 50 | 3.2% | 5000000 | 140000 | impact; comparable none @50000 |
| 1102042 | Purple Adventurer Cape | 50 | 10.0% | 8000000 | 340000 | impact; comparable none @50000 |
| 1102043 | Brown Adventurer Cape | 50 | 4.8% | 2000000 | 190000 | impact; comparable none @50000 |
| 1102040 | Yellow Adventurer Cape | 50 | 3.2% | 3000000 | 140000 | impact; comparable none @50000 |
| 1102084 | Pink Gaia Cape | 65 | 15.0% | 8000000 | 490000 | impact; comparable none @50000 |
| 1102086 | Purple Gaia Cape | 65 | 11.9% | 7000000 | 400000 | impact; comparable none @50000 |
| 1102087 | Green Gaia Cape | 65 | 7.3% | 5000000 | 260000 | impact; comparable none @50000 |
| 1102085 | Yellow Gaia Cape | 65 | 6.1% | 5000000 | 230000 | impact; comparable none @50000 |
| 1002393 | Pink Bandana | 10 | - | 2000000 | 10000 | impact; comparable 1002014 @1000 |
| 1002395 | Purple Bandana | 10 | - | 2000000 | 10000 | impact; comparable 1002014 @1000 |
| 1002392 | Brown Bandana | 10 | 9.1% | 2000000 | 270000 | impact; comparable 1002014 @1000 |
| 1002394 | Grey Bandana | 10 | - | 2000000 | 10000 | impact; comparable 1002014 @1000 |
| 1002391 | Green Bandana | 10 | 1.7% | 2000000 | 50000 | impact; comparable 1002014 @1000 |
| 1002026 | Brown Bamboo Hat | 25 | - | 200000 | 19000 | impact; comparable 1002005 @19000 |
| 1002089 | Green Bamboo Hat | 25 | 1.6% | 200000 | 64000 | impact; comparable 1002005 @19000 |
| 1002090 | Blue Bamboo Hat | 25 | - | 200000 | 19000 | impact; comparable 1002005 @19000 |
| 1112407 | Circle of Ancient Thought | 20 | 3.7% | 1000000 | 160000 | impact; comparable none @50000 |
| 1112408 | Circle of Ancient Strength | 20 | 5.9% | 1000000 | 220000 | impact; comparable none @50000 |
| 1112401 | Spiegelmann's Ring | 51 | 3.1% | 1000000 | 140000 | impact; comparable none @50000 |
| 1112402 | Spiegelmann's Ring  | 51 | 1.2% | 1000000 | 83000 | impact; comparable none @50000 |
| 1022082 | Spectrum Goggles | 70 | 2.3% | 1000000 | 180000 | sell-price floor; comparable none @50000 |
| 1022073 | Broken Glasses | 45 | - | 3000000 | 50000 | impact; comparable none @50000 |
| 1132015 | Witch's Ocean Blue Belt | 55 | 14.8% | 800000 | 480000 | impact; comparable none @50000 |
| 1132014 | Witch's Crimson Belt | 30 | 6.6% | 800000 | 240000 | impact; comparable none @50000 |
| 1132016 | Witch's Deep Purple Belt | 85 | 22.9% | 2000000 | 710000 | impact; comparable none @50000 |
| 1132012 | Pharaoh Belt | 40 | 9.6% | 1000000 | 330000 | impact; comparable none @50000 |
| 1132013 | The Immortal Pharaoh Belt | 80 | 20.6% | 3500000 | 650000 | impact; comparable none @50000 |
| 1122058 | Spiegelmann's Necklace of Chaos | 51 | 13.8% | 8000000 | 450000 | impact; comparable none @50000 |
| 1122001 | Bow-tie(Green) | 30 | 4.5% | 500000 | 180000 | impact; comparable none @50000 |
| 1122002 | Bow-tie (Red) | 70 | 8.7% | 500000 | 300000 | impact; comparable none @50000 |
| 1122003 | Bow-tie (Yellow) | 30 | 5.5% | 500000 | 210000 | impact; comparable none @50000 |
| 1122004 | Bow-tie (Pink) | 50 | 6.8% | 500000 | 250000 | impact; comparable none @50000 |
| 1122005 | Bow-tie (Black) | 70 | 7.7% | 500000 | 270000 | impact; comparable none @50000 |
| 1122006 | Bow-tie (Blue) | 50 | 5.5% | 500000 | 210000 | impact; comparable none @50000 |
| 1050018 | Blue Sauna Robe | 30 | - | 300000 | 60000 | impact; comparable 1051013 @60000 |
| 1051017 | Red Sauna Robe | 30 | - | 300000 | 60000 | impact; comparable 1051013 @60000 |
| 1072344 | Facestompers | 50 | 0.4% | 1000000 | 40000 | impact; comparable 1072168 @30000 |
| 2050004 | All Cure Potion | - | - | 1000 | 400 | NPC 9201099 sells it at 400 |
| 4006001 | The Summoning Rock | - | - | 3500 | 3500 | kept, no comparable |
| 2022179 | Onyx Apple | - | - | 10000000 | 1100000 | +100 ATT/MAD 10 min, 1/6 of mean impact |
| 2340000 | White Scroll | - | - | 2500000 | 2500000 | kept, owner ruling (pinned by tests) |
| 2049100 | Chaos Scroll 60% | - | - | 1000000 | 1000000 | kept, owner ruling (pinned by tests) |
| 1072427 | Red Christmas Sock | 10 | 12.1% | 500000 | 350000 | impact; comparable 1072059 @1800 |
| 1072428 | Green Christmas Sock | 10 | 9.4% | 500000 | 270000 | impact; comparable 1072059 @1800 |
| 1072429 | Navy Christmas Sock | 10 | 10.0% | 500000 | 290000 | impact; comparable 1072059 @1800 |
| 1072430 | White Christmas Sock | 10 | 9.0% | 500000 | 260000 | impact; comparable 1072059 @1800 |
| 1072431 | Yellow Christmas Sock | 10 | 9.4% | 500000 | 270000 | impact; comparable 1072059 @1800 |
| 1072432 | Purple Christmas Sock | 10 | 10.0% | 500000 | 290000 | impact; comparable 1072059 @1800 |
| 1072239 | Yellow Snowshoes | 50 | 7.6% | 1500000 | 250000 | impact; comparable 1072168 @30000 |
| 1372035 | Elemental Wand 1 | 70 | 30.3% | 1000000 | 1300000 | impact; comparable 1372000 @400000 |
| 1372036 | Elemental Wand 2 | 70 | 30.3% | 1000000 | 1300000 | impact; comparable 1372000 @400000 |
| 1372037 | Elemental Wand 3 | 70 | 30.2% | 1000000 | 1300000 | impact; comparable 1372000 @400000 |
| 1372038 | Elemental Wand 4 | 70 | 30.2% | 1000000 | 1300000 | impact; comparable 1372000 @400000 |
| 1372039 | Elemental Wand 5 | 130 | 63.2% | 5000000 | 2200000 | impact; comparable 1372000 @400000 |
| 1372040 | Elemental Wand 6 | 130 | 63.2% | 5000000 | 2200000 | impact; comparable 1372000 @400000 |
| 1372041 | Elemental Wand 7 | 130 | 63.0% | 5000000 | 2200000 | impact; comparable 1372000 @400000 |
| 1372042 | Elemental Wand 8 | 130 | 63.0% | 5000000 | 2200000 | impact; comparable 1372000 @400000 |
| 1382045 | Elemental Staff 1 | 103 | 50.6% | 3000000 | 1900000 | impact; comparable 1372000 @400000 |
| 1382046 | Elemental Staff 2 | 103 | 50.7% | 3000000 | 1900000 | impact; comparable 1372000 @400000 |
| 1382047 | Elemental Staff 3 | 103 | 50.6% | 3000000 | 1900000 | impact; comparable 1372000 @400000 |
| 1382048 | Elemental Staff 4 | 103 | 50.5% | 3000000 | 1900000 | impact; comparable 1372000 @400000 |
| 1382049 | Elemental Staff 5 | 163 | 75.4% | 8000000 | 2600000 | impact; comparable 1372000 @400000 |
| 1382050 | Elemental Staff 6 | 163 | 75.5% | 8000000 | 2600000 | impact; comparable 1372000 @400000 |
| 1382051 | Elemental Staff 7 | 163 | 75.3% | 8000000 | 2600000 | impact; comparable 1372000 @400000 |
| 1382052 | Elemental Staff 8 | 163 | 75.3% | 8000000 | 2600000 | impact; comparable 1372000 @400000 |
