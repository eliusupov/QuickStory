# QuickStory Library

Web library of this server: monsters, drops, maps, NPCs, quests, equipment, items, and player/bot rankings.
Everything comes from this server's own `wz/`, MySQL and `config.yaml`; sprites come from the live client's `.wz` files.

`launch.bat` starts it with the game server; alone: `python website/serve.py`. Open http://127.0.0.1:8090, or
`http://<this PC's Hamachi IP>:8090` from another Hamachi machine. Any other address is refused (`ALLOWED` in `serve.py`).

| part | what it does |
|---|---|
| `extract/` | C# (MapleLib): client `.wz` -> `static/img/**.png`. Run once, and again after a client art change |
| `build.py` | `wz/` + MySQL + `config.yaml` -> `data/*.json` |
| `avatar.py` | draws a character from its look with the sprites in `static/img/char/` (Pillow) |
| `serve.py` | serves `static/`, `data/`, and the live rankings API |

**Freshness.** Rankings: read from MySQL, cached 60 s. Game data: every 10 min `serve.py` compares a signature of the
source data and runs `build.py` only if it changed. Characters are only as fresh as the game server's last save.

## Contract

All ids are ints in values and decimal strings (no leading zeros) as object keys. Omit empty/zero optional fields.

Images (PNG, native size): `/img/item/<id>.png`, `/img/mob/<id>.png`, `/img/npc/<id>.png`,
`/img/minimap/<mapId>.png`, `/img/mark/<mapMark>.png`. `/img/ui/` is the item
window's own art (`Can-*`, `Cannot-*`, `Dot-*`). A missing image is an empty 204; the page shows a placeholder.

`/data/meta.json`
`{built, regions:[{id,name,group,mark}], rates:{exp,meso,drop,boss,quest,expByLevel:[[level,rate]]}, itemTypes:[{id,name,group,icon}], equipTypes:[{id,name,group,icon}]}`
`group` is a heading; `icon` is an item id. Regions are in display order.
`exp` is the world setting; the rate a player really gets is `expByLevel` (`GameConstants.getExpRateForLevel` x `exp`,
linear between the listed levels, flat outside them).

`/data/mobs.json` `{id:{name,level,hp,mp,exp,pad,mad,pdd,mdd,acc,eva,kb,boss,undead,elem:{F:1..3},region,maps:[[mapId,count]],summons:[mobId],scripted:[mapId]}}`
`elem` letters F I L S H P D as in WZ `elemAttr`, 1 immune 2 strong 3 weak. `summons` = WZ `revive`. A mob or NPC a quest names without WZ data has only `name`. `scripted` = spawned by a server script (a literal mob id on a literal map, or in a reactor script on the
reactor's maps), or, for a mob with no spawn of its own, a `revive` of a mob located that way or on a map.

`/data/items.json` `{id:{name,desc,type,price,slotMax,cash,quest,req:{lev,str,dex,int,luk,pop,job},stats:{str,dex,int,luk,hp,mp,watk,matk,wdef,mdef,acc,avoid,speed,jump},slots,atkSpeed}}`
Every item and equip in String.wz that exists in `wz/`. `type` is an `itemTypes` or `equipTypes` id.
`price` is the server's sell price (scrolls are priced by success rate, not by WZ). `req.job` is the WZ bitmask.

`/data/drops.json`
`{mob:[[mobId,itemId,min,max,pct,questId]], global:[[region|-1,itemId,min,max,pct,questId,bossPct?]], reactor:[[reactorId,itemId,pct,questId,[mapId]]]}`
`itemId` 0 = mesos. Rows tied to a quest that does not exist are left out. `min`/`max` inclusive and with the meso rate applied. `pct` is the real chance in percent (0-100) after the
server's own multipliers and world rates, for a player with no coupon or buff. Entries that can never drop are left out.
`questId` is 0 when none (else it only drops for a player on that quest). Global `bossPct` is present when bosses differ
from `pct`; only mobs with their own drop table roll global drops. Reactor mesos are set by scripts and not listed.

`/data/maps.json` `{id:{name,street,region,mark,town,ret,bgm,mini:{w,h,cx,cy,mag},portals:[[x,y,toMapId]],npcs:[[npcId,x,y]],mobs:[[mobId,count,respawnSec]]}}`
`respawnSec` 0 = normal respawn, -1 = spawns once.
Marker position as a fraction of the minimap: `((x+cx)/w, (y+cy)/h)`.

`/data/npcs.json` `{id:{name,func,quote,maps:[mapId],shop:[[itemId,price,pitch]]}}`

`/data/quests.json` `{id:{name,parent,area,region,text:[available,inProgress,done],auto,repeat,npcStart,npcEnd,
req:{lvmin,lvmax,jobs:[jobId],quests:[[questId,state]],items:[[itemId,count]],without:[itemId],fame},
given:[[itemId,count]],
need:{items:[[itemId,count]],mobs:[[mobId,count]],mesos},
reward:{exp,mesos,fame,items:[[itemId,count,kind,who?]],skills:[[skillId,name]],scripted},next}}`
`kind`: 0 always, 1 choose one, 2 random. Negative counts (items taken) go to `need`, never `reward`.
`who` limits a reward to a job or gender ("Warrior", "Male"). `given` = items received on accepting and kept until
completion. `req.without` = items that must not be held. Quests finished by `scripts/quest/<id>.js` report what the
script gives (Act.img does not run); `reward.scripted` = it also gives something that depends on the script's choices. Text has all `#x...#` codes resolved.
`reward.exp` includes the server's quest rate at the quest's `lvmin` (x1 to level 10, x2 to 20, x3 above, times `quest_rate`).

`/data/sources.json` `{gachapon:{itemId:[townName]}, maker:{itemId:{level,makerLevel,mesos,count,items:[[itemId,count]]}}}`

`/api/rankings?kind=all|player|bot&job=<group>&q=<name>&sort=level|fame&page=1`
`{updated,total,pages,page,rows:[{rank,id,name,level,job,jobName,expPct,fame,guild,bot,look,pets}]}`, 50 rows a page. Bot = account name starts with `bot`.
Job groups: beginner warrior magician bowman thief pirate cygnus aran evan.

`/api/char/<id>` `{id,name,level,job,jobName,expPct,fame,guild,look,pets,bot,str,dex,int,luk,maxhp,maxmp,map,
equips:[{slot,itemId,cash,slots,scrolled,stats:{same keys as items.stats, hands}}]}`; `slot` is the positive equip position, cash slots minus 100 with `cash:true`.
`look` is `skin-face-hair-item-item...~pet~pet` (what is visibly worn, and the pets that are out) and `/portrait/<look>.png` draws it (`avatar.py`), as large as
the gear needs. `pets` is `[{id,name,level}]`, only the ones that are out; sprites are `/img/pet/<itemId>.png`.
Nothing else about a character is ever returned (no account, mesos, IP, GM level or inventory).
