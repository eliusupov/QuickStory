-- Gear the old login re-dress (BotSeed.clean) handed bots for free: no drop, purchase or trade of it was ever logged.
DELETE e FROM inventoryequipment e
JOIN inventoryitems i ON i.inventoryitemid = e.inventoryitemid
JOIN characters c ON c.id = i.characterid
WHERE (c.name, i.itemid) IN (('Ghostx',1002019),('Ghostx',1072431),('Ghostx',1082150),('ImB0ba',1372005),('ImB0ba',1002132),('ImB0ba',1040017),('ImB0ba',1092003),('LoneYeti81',1452002),('LoneYeti81',1050134),('LoneYeti81',1002057),('LoneYeti81',1082150),('LoneYeti81',1072428),('MrKitty',1372005),('MrKitty',1051153),('MrKitty',1002133),('MrKitty',1092003),('MysticSnail',1002392),('MysticSnail',1060007),('MysticSnail',1072428),('MysticSnail',1082150),('Nina90',1452002),('Nina90',1051150),('Nina90',1002395),('Nina90',1072428),('Nina90',1082150),('Zoe786',1002133),('Zoe786',1050134),('Zoe786',1092003));

DELETE i FROM inventoryitems i
JOIN characters c ON c.id = i.characterid
WHERE (c.name, i.itemid) IN (('Ghostx',1002019),('Ghostx',1072431),('Ghostx',1082150),('ImB0ba',1372005),('ImB0ba',1002132),('ImB0ba',1040017),('ImB0ba',1092003),('LoneYeti81',1452002),('LoneYeti81',1050134),('LoneYeti81',1002057),('LoneYeti81',1082150),('LoneYeti81',1072428),('MrKitty',1372005),('MrKitty',1051153),('MrKitty',1002133),('MrKitty',1092003),('MysticSnail',1002392),('MysticSnail',1060007),('MysticSnail',1072428),('MysticSnail',1082150),('Nina90',1452002),('Nina90',1051150),('Nina90',1002395),('Nina90',1072428),('Nina90',1082150),('Zoe786',1002133),('Zoe786',1050134),('Zoe786',1092003));
