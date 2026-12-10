-- Kerning PQ stage 1: every Ligator (9300001) drops a Pass of Coupon (4001007); the seeded row was 200000 of 1000000.
UPDATE drop_data SET chance = 1000000 WHERE dropperid = 9300001 AND itemid = 4001007;
