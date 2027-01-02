'use strict';

/* ---- HTML: every interpolation is escaped unless it is itself h`` output ---- */
class Raw extends String {}
const val = v => v instanceof Raw ? v : Array.isArray(v) ? v.map(val).join('')
  : v == null || v === false ? '' : String(v).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
const h = (s, ...v) => new Raw(s.reduce((out, part, i) => out + val(v[i - 1]) + part));

const $ = (sel, el = document) => el.querySelector(sel);
const PER_PAGE = 40;
const collator = new Intl.Collator('en', { numeric: true });
const num = n => (n || 0).toLocaleString('en-US');
const pct = p => p.toLocaleString('en-US', { maximumSignificantDigits: p >= 1 ? 3 : 2 }) + '%';
const lines = s => (s || '').replace(/\\r|\\n/g, '\n').replace(/\\[a-z]?|#[a-z]?/gi, '');
const plural = (n, word) => `${num(n)} ${word}${n === 1 ? '' : 's'}`;

/* ---- data ---- */
const D = {}, cache = {}, memo = {};
const need = (...names) => Promise.all(['meta', ...names].map(n => cache[n] ||= fetch(`/data/${n}.json`)
  .then(r => { if (!r.ok) throw new Error(`${n}.json: HTTP ${r.status}`); return r.json(); })
  .then(j => D[n] = j)
  .catch(e => { delete cache[n]; throw e; })));
const once = (key, make) => memo[key] ||= make();
const list = kind => once('list:' + kind, () => Object.entries(D[kind]).map(([id, v]) => Object.assign(v, { id: +id })));
const group = (rows, key) => {
  const m = new Map();
  for (const r of rows) for (const k of [key(r)].flat()) {
    if (!m.has(k)) m.set(k, []);
    m.get(k).push(r);
  }
  return m;
};
const idx = {
  dropsOfMob: () => once('dm', () => group(D.drops.mob, r => r[0])),
  dropsOfItem: () => once('di', () => group(D.drops.mob, r => r[1])),
  globalOfItem: () => once('gi', () => group(D.drops.global, r => r[1])),
  reactorOfItem: () => once('ri', () => group(D.drops.reactor, r => r[1])),
  shopsOfItem: () => once('si', () => group(list('npcs').flatMap(n => (n.shop || []).map(s => [s[0], n.id, s[1], s[2]])), r => r[0])),
  rewardsOfItem: () => once('qr', () => group(list('quests').flatMap(q => (q.reward?.items || []).map(r => [r[0], q.id, r[1], r[2]])), r => r[0])),
  needsOfItem: () => once('qn', () => group(list('quests').flatMap(q => (q.need?.items || []).map(r => [r[0], q.id, r[1]])), r => r[0])),
  makerUses: () => once('mu', () => group(Object.entries(D.sources.maker || {}).flatMap(([out, m]) => m.items.map(i => [i[0], +out, i[1]])), r => r[0])),
  summoners: () => once('sm', () => group(list('mobs').filter(m => m.summons), m => m.summons)),
  npcStarts: () => once('ns', () => group(list('quests').filter(q => q.npcStart), q => q.npcStart)),
  npcEnds: () => once('ne', () => group(list('quests').filter(q => q.npcEnd), q => q.npcEnd)),
  after: () => once('qa', () => group(list('quests').filter(q => q.req?.quests), q => q.req.quests.map(r => r[0]))),
  before: () => once('qb', () => group(list('quests').filter(q => q.next), q => q.next)),
};
const dupes = kind => once('dup:' + kind, () => {
  const seen = new Set(), dup = new Set();
  for (const x of list(kind)) (seen.has(x.name) ? dup : seen).add(x.name);
  return dup;
});

/* ---- names, classes, regions ---- */
const isEquip = id => id > 0 && id < 2000000;
const KIND = { mobs: 'monsters', maps: 'maps', npcs: 'npcs', quests: 'quests', items: 'items' };
const ART = { mobs: 'mob', npcs: 'npc', items: 'item' };
const hrefOf = (kind, id) => `/${kind === 'items' && isEquip(id) ? 'equipment' : KIND[kind]}/${id}`;
const nameOf = (kind, id) => D[kind]?.[id]?.name || `#${id}`;
const label = (kind, id) => h`${nameOf(kind, id)}${D[kind]?.[id] && dupes(kind).has(D[kind][id].name) && h` <small class="dim">#${id}</small>`}`;
const link = (kind, id) => D[kind]?.[id] ? h`<a href="${hrefOf(kind, id)}">${label(kind, id)}</a>` : h`<span>#${id}</span>`;
const region = id => D.meta.regions.find(r => String(r.id) === String(id));

const GROUPS = ['beginner', 'warrior', 'magician', 'bowman', 'thief', 'pirate', 'cygnus', 'aran', 'evan'];
const title = s => s[0].toUpperCase() + s.slice(1);
const jobGroup = j => j === 2001 || (j >= 2200 && j < 2300) ? 'evan' : j >= 2000 && j < 2200 ? 'aran'
  : j >= 1000 && j < 2000 ? 'cygnus' : GROUPS[Math.floor(j / 100)];
const JOBS = Object.fromEntries(('0 Beginner,100 Warrior,110 Fighter,111 Crusader,112 Hero,120 Page,121 White Knight,122 Paladin,130 Spearman,131 Dragon Knight,132 Dark Knight,'
  + '200 Magician,210 F/P Wizard,211 F/P Mage,212 F/P Arch Mage,220 I/L Wizard,221 I/L Mage,222 I/L Arch Mage,230 Cleric,231 Priest,232 Bishop,'
  + '300 Bowman,310 Hunter,311 Ranger,312 Bow Master,320 Crossbowman,321 Sniper,322 Marksman,400 Thief,410 Assassin,411 Hermit,412 Night Lord,420 Bandit,421 Chief Bandit,422 Shadower,'
  + '500 Pirate,510 Brawler,511 Marauder,512 Buccaneer,520 Gunslinger,521 Outlaw,522 Corsair,1000 Noblesse,1100 Dawn Warrior,1200 Blaze Wizard,1300 Wind Archer,1400 Night Walker,1500 Thunder Breaker,'
  + '2000 Legend,2100 Aran,2001 Evan,2200 Evan').split(',').map(s => [s.slice(0, s.indexOf(' ')), s.slice(s.indexOf(' ') + 1)]));
const jobNames = jobs => [...new Set(jobs.map(j => jobs.length > 6 ? title(jobGroup(j) || 'other') : JOBS[j] || JOBS[j - j % 100] || title(jobGroup(j) || `job ${j}`)))].join(', ');

const BANDS = [[1, 10], [11, 20], [21, 30], [31, 50], [51, 70], [71, 100], [101, 120], [121, 999]].map(([a, b]) => [`${a}-${b}`, b > 200 ? `Lv. ${a}+` : `Lv. ${a}–${b}`]);
const inBand = (band, lv) => { const [a, b] = band.split('-'); return lv >= +a && lv <= +b; };
const ELEMENTS = { P: 'Physical', F: 'Fire', I: 'Ice', L: 'Lightning', S: 'Poison', H: 'Holy', D: 'Dark' };
const SPEEDS = { 2: 'FASTER', 3: 'FASTER', 4: 'FAST', 5: 'FAST', 6: 'NORMAL', 7: 'SLOW', 8: 'SLOW', 9: 'SLOWER' };

/* ---- components ---- */
const img = (kind, id, cls = 'ic') => h`<span class="${cls}"><img src="/img/${kind}/${id}.png" alt="" loading="lazy"></span>`;
const mesoIcon = h`<span class="ic"><span class="coin" aria-hidden="true"></span></span>`;
const badge = (text, cls = '') => h`<span class="badge ${cls}">${text}</span>`;
const questBadge = id => id > 0 && h`<a class="badge hot" href="/quests/${id}" title="Drops only during: ${nameOf('quests', id)}">QUEST</a>`;
const card = (heading, body, cls = '') => h`<section class="card ${cls}">${heading && h`<h2>${heading}</h2>`}${body}</section>`;
const empty = text => h`<p class="empty">${text}</p>`;
const crumbs = (...c) => h`<nav class="crumbs" aria-label="Breadcrumb">${c.map(([text, href]) => href ? h`<a href="${href}">${text}</a>` : h`<span>${text}</span>`)}</nav>`;
const hero = ({ eyebrow, name, badges, art }) => h`<div class="hero"><div><p class="eyebrow">${eyebrow}</p><h1>${name}</h1><div class="badges">${badges}</div></div>${art && h`<div class="art">${art}</div>`}</div>`;
const facts = rows => h`<dl class="facts">${rows.filter(r => r[1] || r[1] === 0).map(([k, v]) => h`<div><dt>${k}</dt><dd>${v}</dd></div>`)}</dl>`;
const row = ({ href, icon, name, sub, badges, cells = [] }) => h`<li><a class="row" href="${href}">${icon}
  <span class="grow"><strong>${name}</strong> ${badges}${sub && h`<small>${sub}</small>`}</span>
  ${cells.length > 0 && h`<span class="cells">${cells.map(([k, v]) => h`<span><small>${k}</small><b>${v}</b></span>`)}</span>`}<span class="go" aria-hidden="true">›</span></a></li>`;
/* A row that holds its own links, so it is not itself one. */
const entry = ({ icon, name, sub, end }) => h`<li class="row">${icon}<span class="grow"><strong>${name}</strong>${sub && h`<small>${sub}</small>`}</span>${end && h`<span class="end">${end}</span>`}</li>`;
const rows = items => h`<ul class="rows">${items}</ul>`;
const more = (items, shown, what) => h`${rows(items.slice(0, shown))}${items.length > shown && h`<details class="more"><summary>Show all ${items.length} ${what}</summary>${rows(items.slice(shown))}</details>`}`;

function pager(page, pages, query) {
  if (pages < 2) return '';
  const to = n => { const p = new URLSearchParams(query); p.set('page', n); return `${location.pathname}?${p}`; };
  const nums = [...new Set([1, page - 1, page, page + 1, pages])].filter(n => n >= 1 && n <= pages);
  return h`<nav class="pager" aria-label="Pages">
    ${page > 1 && h`<a href="${to(page - 1)}" aria-label="Previous page">‹</a>`}
    ${nums.map((n, i) => h`${i > 0 && n - nums[i - 1] > 1 && h`<span>…</span>`}<a href="${to(n)}" aria-current="${n === page ? 'page' : 'false'}">${n}</a>`)}
    ${page < pages && h`<a href="${to(page + 1)}" aria-label="Next page">›</a>`}</nav>`;
}
function paged(all, q, render, wrap = rows) {
  if (!all.length) return empty('Nothing matches these filters.');
  const pages = Math.ceil(all.length / PER_PAGE), page = Math.min(pages, Math.max(1, +q.page || 1)), from = (page - 1) * PER_PAGE;
  const part = all.slice(from, from + PER_PAGE);
  return h`${wrap(part.map(render), part)}<p class="count">Showing ${num(from + 1)}–${num(from + part.length)} of ${num(all.length)}</p>${pager(page, pages, q)}`;
}

const text = (name, placeholder, q) => h`<label class="wide"><span class="sr">${placeholder}</span><input type="search" name="${name}" value="${q[name]}" placeholder="${placeholder}" autocomplete="off"></label>`;
const select = (name, what, options, q) => h`<label><span class="sr">${what}</span><select name="${name}">${options.map(([v, t]) => h`<option value="${v}" ${q[name] === String(v) ? h`selected` : ''}>${t}</option>`)}</select></label>`;
const regionSelect = (ids, q) => select('region', 'Region', [['', 'All regions'], ...D.meta.regions.filter(r => ids.has(String(r.id))).map(r => [r.id, r.name])], q);

/* Filter form + results; typing rewrites the URL query and redraws only the results. */
function listing({ name, fields, results, query }) {
  return {
    title: name,
    html: h`<h1 class="page">${name}</h1><form class="filters" role="search">${fields}</form><div id="list">${results(query)}</div>`,
    after(main) {
      const form = $('.filters', main);
      let wait;
      form.onsubmit = e => e.preventDefault();
      form.oninput = () => {
        clearTimeout(wait);
        wait = setTimeout(() => {
          if (!form.isConnected) return;
          const p = new URLSearchParams([...new FormData(form)].filter(x => x[1]));
          history.replaceState(history.state, '', p.size ? `${location.pathname}?${p}` : location.pathname);
          $('#list', main).innerHTML = results(Object.fromEntries(p));
        }, 150);
      };
    },
  };
}
/* Untranslated and placeholder names sort after real ones. */
const named = x => /[a-z0-9]/i.test(x.name);
const matches = (q, x) => !q || x.name.toLowerCase().includes(q.trim().toLowerCase()) || String(x.id).startsWith(q.trim());
const sortBy = (all, key) => all.sort((a, b) => key(a) - key(b) || collator.compare(a.name, b.name));
const byName = (a, b) => collator.compare(a.name, b.name);

function minimap(mapId, { portals = true, npc } = {}) {
  const m = D.maps[mapId];
  if (!m?.mini) return '';
  const { w, h: high, cx, cy, mag = 0 } = m.mini;
  const width = Math.min(Math.max(320, (w >> mag) * 2), Math.round(520 * w / high));
  const at = (x, y) => `left:${((x + cx) / w * 100).toFixed(2)}%;top:${((y + cy) / high * 100).toFixed(2)}%`;
  const edge = x => (x + cx) / w > .65 ? 'tip-left' : (x + cx) / w < .35 ? 'tip-right' : '';
  return h`<div class="map-scroll"><div class="minimap" style="--min:${Math.min(width, Math.round(130 * w / high))}px;width:min(100%,${width}px);aspect-ratio:${w}/${high}">
    <img src="/img/minimap/${mapId}.png" alt="Minimap of ${m.name}">
    ${portals && (m.portals || []).filter(p => D.maps[p[2]] && p[2] !== +mapId).map(([x, y, to]) => h`<a class="pin portal ${edge(x)}" style="${at(x, y)}" href="/maps/${to}" data-tip="${nameOf('maps', to)}" aria-label="Portal to ${nameOf('maps', to)}"></a>`)}
    ${(m.npcs || []).filter(n => npc == null || n[0] === npc).map(([id, x, y]) => h`<button type="button" class="pin npc ${edge(x)} ${npc != null && 'on'}" style="${at(x, y)}" data-npc="${id}" data-tip="${nameOf('npcs', id)}" aria-label="${nameOf('npcs', id)}"></button>`)}
  </div></div>`;
}
const mapTitle = id => D.maps[id] ? h`${D.maps[id].street && h`<span class="dim">${D.maps[id].street}:</span> `}${link('maps', id)}` : h`<span>#${id}</span>`;

const spawns = m => !!(m && (m.maps || m.scripted || idx.summoners().has(m.id)));
/* Where a monster is found, in one line. */
function where(mobId) {
  const m = D.mobs[mobId];
  if (!m) return '';
  const spots = [...m.maps || []].sort((a, b) => b[1] - a[1]);
  if (spots.length) {
    return h`${spots.slice(0, 3).map(([id, n], i) => h`${i > 0 && ', '}${link('maps', id)} ×${n}`)}${spots.length > 3 && h` · <a href="/monsters/${mobId}">+${spots.length - 3} more maps</a>`}`;
  }
  if (m.scripted) return h`Scripted spawn: ${m.scripted.slice(0, 3).map((id, i) => h`${i > 0 && ', '}${link('maps', id)}`)}`;
  const by = idx.summoners().get(+mobId);
  return by ? h`Summoned by ${link('mobs', by[0].id)}` : 'No known spawn';
}

const qty = (min, max) => min === max ? `×${num(min || 1)}` : `${num(min)}–${num(max)}`;

/* Every way to get an item, as headed lists. */
function sources(itemId, { shown = 20, quest } = {}) {
  const out = [], section = (name, body) => out.push(h`<h3>${name}</h3>${body}`);
  list('mobs');
  const drops = [...idx.dropsOfItem().get(itemId) || []].sort((a, b) => spawns(D.mobs[b[0]]) - spawns(D.mobs[a[0]]) || b[4] - a[4]);
  if (drops.length) {
    section('Dropped by', more(drops.map(([mob, , min, max, p, qid]) => entry({
      icon: img('mob', mob),
      name: h`${link('mobs', mob)} ${D.mobs[mob] && h`<small class="inline">Lv. ${D.mobs[mob].level}</small>`} ${questBadge(qid)}`,
      sub: where(mob),
      end: h`<span class="dim">${qty(min, max)}</span><b class="pct">${pct(p)}</b>`,
    })), shown, 'monsters'));
  }
  const global = idx.globalOfItem().get(itemId);
  if (global) {
    section('Global drop', rows(global.map(([reg, , min, max, p, qid, boss]) => entry({
      icon: h`<span class="ic">✦</span>`,
      name: h`${reg === -1 ? 'Any monster' : `Any monster in ${region(reg)?.name || `region ${reg}`}`} ${questBadge(qid)}`,
      sub: boss != null && `Bosses: ${pct(boss)}`,
      end: h`<span class="dim">${qty(min, max)}</span><b class="pct">${pct(p)}</b>`,
    }))));
  }
  const shops = idx.shopsOfItem().get(itemId);
  if (shops) {
    section('Sold by', more(shops.map(([, npc, price, pitch]) => entry({
      icon: img('npc', npc), name: link('npcs', npc),
      sub: D.npcs[npc]?.maps && mapTitle(D.npcs[npc].maps[0]),
      end: h`<b>${price ? `${num(price)} mesos` : `${num(pitch)} Perfect Pitch`}</b>`,
    })), shown, 'shops'));
  }
  const rewards = (idx.rewardsOfItem().get(itemId) || []).filter(r => r[1] !== quest);
  if (rewards.length) {
    section('Quest reward', more(rewards.map(([, q, count, kind]) => entry({
      icon: h`<span class="ic">★</span>`, name: link('quests', q),
      sub: kind === 1 ? 'Choose one' : kind === 2 ? 'Random' : '', end: h`<span class="dim">×${num(count)}</span>`,
    })), shown, 'quests'));
  }
  const gacha = D.sources.gachapon?.[itemId];
  if (gacha) section('Gachapon', h`<div class="chips">${gacha.map(t => badge(t))}</div>`);
  const reactors = idx.reactorOfItem().get(itemId);
  if (reactors) {
    section('Reactors (boxes, rocks, plants)', more(reactors.map(([rid, , p, qid, maps]) => entry({
      icon: h`<span class="ic">▣</span>`, name: h`Reactor ${rid} ${questBadge(qid)}`,
      sub: h`${(maps || []).slice(0, 3).map((id, i) => h`${i > 0 && ', '}${link('maps', id)}`)}${maps?.length > 3 && ` +${maps.length - 3} more`}`,
      end: h`<b class="pct">${pct(p)}</b>`,
    })), shown, 'reactors'));
  }
  const make = D.sources.maker?.[itemId];
  if (make) {
    section('Crafted with Maker', h`<div class="chips">${make.level && badge(`Lv. ${make.level}`)}${make.makerLevel && badge(`Maker skill ${make.makerLevel}`)}${make.mesos && badge(`${num(make.mesos)} mesos`)}${make.count && badge(`Makes ${make.count}`)}</div>
      ${rows(make.items.map(([id, n]) => row({ href: hrefOf('items', id), icon: img('item', id), name: label('items', id), cells: [['Qty', num(n)]] })))}`);
  }
  return out.length ? out : empty('No known way to get this on this server.');
}
const NEEDS = ['items', 'mobs', 'drops', 'maps', 'npcs', 'quests', 'sources'];

/* ---- monsters ---- */
async function monsterList(query) {
  await need('mobs');
  const all = list('mobs');
  const sorts = { level: m => m.level || 0, name: () => 0, exp: m => -(m.exp || 0), hp: m => m.hp || 0 };
  return listing({
    name: 'Monsters', query,
    fields: [text('q', 'Search monster name or ID', query), regionSelect(new Set(all.map(m => String(m.region))), query),
      select('lv', 'Level', [['', 'Any level'], ...BANDS], query), select('type', 'Type', [['', 'Any type'], ['normal', 'Normal'], ['boss', 'Boss']], query),
      select('sort', 'Sort', [['level', 'Sort: Level'], ['name', 'Sort: Name'], ['exp', 'Sort: EXP'], ['hp', 'Sort: HP']], query)],
    results: q => paged(sortBy(all.filter(m => matches(q.q, m) && (!q.region || String(m.region) === q.region)
      && (!q.lv || inBand(q.lv, m.level)) && (!q.type || !!m.boss === (q.type === 'boss'))), Object.hasOwn(sorts, q.sort) ? sorts[q.sort] : sorts.level)
      .sort((a, b) => (spawns(b) && b.exp > 0) - (spawns(a) && a.exp > 0)), q,
      m => row({
        href: `/monsters/${m.id}`, icon: img('mob', m.id), name: m.name, sub: `Monster #${m.id}`, badges: m.boss && badge('BOSS', 'boss'),
        cells: [['Level', num(m.level)], ['HP', num(m.hp)], ['EXP', num(m.exp)], ['Region', region(m.region)?.name || '—']],
      })),
  });
}

const DROP_GROUPS = ['Mesos', 'Equipment', 'Use', 'Etc', 'Setup', 'Cash', 'Monster cards'];
const dropGroup = id => !id ? 'Mesos' : isEquip(id) ? 'Equipment' : Math.floor(id / 10000) === 238 ? 'Monster cards'
  : ['Use', 'Setup', 'Etc', 'Cash'][Math.floor(id / 1000000) - 2] || 'Etc';
const dropRow = ([, item, min, max, p, qid]) => entry({
  icon: item ? img('item', item) : mesoIcon,
  name: h`${item ? link('items', item) : 'Mesos'} ${questBadge(qid)}`,
  end: h`<span class="dim">${qty(min, max)}</span><b class="pct">${pct(p)}</b>`,
});
const dropGroups = all => DROP_GROUPS.map(g => {
  const part = all.filter(r => dropGroup(r[1]) === g).sort((a, b) => b[4] - a[4]);
  return part.length > 0 && h`<h3>${g}</h3>${rows(part.map(dropRow))}`;
});

async function monsterPage(query, id) {
  await need(...NEEDS);
  const m = D.mobs[id];
  if (!m) return null;
  const drops = idx.dropsOfMob().get(id) || [];
  const regions = new Set([m.region, ...(m.maps || []).map(x => D.maps[x[0]]?.region)].map(String));
  const global = D.drops.global.filter(r => r[0] === -1 || regions.has(String(r[0])))
    .map(r => m.boss && r[6] != null ? [...r.slice(0, 4), r[6], r[5]] : r);
  const byRegion = group([...m.maps || []].sort((a, b) => b[1] - a[1]), x => String(D.maps[x[0]]?.region));
  const summoners = idx.summoners().get(id);
  const mobRows = ids => rows(ids.map(i => D.mobs[i] ? row({ href: `/monsters/${i}`, icon: img('mob', i), name: label('mobs', i), cells: [['Level', D.mobs[i].level]] })
    : entry({ icon: img('mob', i), name: `#${i}` })));
  const rate = D.meta.rates?.exp;

  return {
    title: m.name,
    html: h`${crumbs(['Monsters', '/monsters'], ...region(m.region) ? [[region(m.region).name, `/monsters?region=${m.region}`]] : [], [m.name])}
    ${hero({ eyebrow: `Monster #${id}`, name: m.name, badges: [badge(`Lv. ${m.level}`), m.boss && badge('BOSS', 'boss'), m.undead && badge('Undead'),
      h`<button type="button" class="jump" data-jump="drops">Drops ↓</button><button type="button" class="jump" data-jump="spawns">Spawn maps ↓</button>`], art: h`<img src="/img/mob/${id}.png" alt="">` })}
    <div class="cols"><div>
      ${card('Stats', h`${facts([['Level', num(m.level)], ['HP', num(m.hp)], ['MP', num(m.mp)], [rate > 1 ? `EXP (before ×${rate} rate)` : 'EXP', num(m.exp)],
        ['Weapon attack', num(m.pad)], ['Magic attack', num(m.mad)], ['Weapon defense', num(m.pdd)], ['Magic defense', num(m.mdd)],
        ['Accuracy', num(m.acc)], ['Avoidability', num(m.eva)], ['Knockback damage', num(m.kb)]])}`)}
      <div id="spawns">${card('Spawn maps', h`${[...byRegion].map(([reg, maps]) => h`<h3>${region(reg)?.name || 'Other'}</h3>${rows(maps.map(([map, n]) => row({ href: `/maps/${map}`, icon: img('mark', D.maps[map]?.mark), name: label('maps', map), sub: D.maps[map]?.street, cells: [['Count', n]] })))}`)}
        ${m.scripted && h`<h3>Scripted spawn</h3>${rows(m.scripted.map(map => row({ href: `/maps/${map}`, icon: img('mark', D.maps[map]?.mark), name: label('maps', map), sub: 'Spawned by a server script (event, quest or boss fight)' })))}`}
        ${!m.maps && !m.scripted && empty(summoners ? 'Only appears when another monster summons it.' : 'No known spawn point.')}`)}</div>
      ${m.summons && card('Summons', mobRows([...new Set(m.summons)]))}
      ${summoners && card('Summoned by', mobRows(summoners.map(s => s.id)))}
      ${card('Elements', m.elem ? h`<div class="chips">${Object.entries(m.elem).map(([e, v]) => badge(`${ELEMENTS[e] || e}: ${['', 'Immune', 'Strong', 'Weak'][v] || v}`, v === 3 ? 'hot' : ''))}</div>` : empty('No elemental strengths or weaknesses.'))}
      ${card('Accuracy to hit', h`<form class="calc">
        <label>Your level<input name="level" type="number" min="1" max="200" value="${m.level}"></label>
        <label>Your accuracy<input name="acc" type="number" min="0" max="999" value="0"></label></form>
        <div class="calc-out" aria-live="polite"></div><p class="note">Physical attacks only.</p>`)}
    </div><div id="drops">
      ${card('Drops', h`${drops.length ? dropGroups(drops) : empty('This monster has no drops of its own.')}
        ${global.length > 0 && h`<details class="more"><summary>Global drops (${global.length}), shared by many monsters</summary>${dropGroups(global)}</details>`}`)}
    </div></div>`,
    after(main) {
      const form = $('.calc', main), out = $('.calc-out', main);
      const calc = () => {
        const acc = Math.min(999, Math.max(0, +form.acc.value || 0)), gap = Math.max(0, m.level - (+form.level.value || 1));
        const eva = Math.min(999, m.eva || 0), p = 100 * acc / (255 + 10 * gap);
        const chance = eva <= 0 ? 1 : p <= 0 ? 0 : Math.max(0, Math.min(1, (1.3 * p - eva) / (.6 * p)));
        out.innerHTML = facts([['Accuracy for 100% hit', num(Math.ceil(eva * (255 + 10 * gap) / 70 - 1e-9))], ['Hit chance', pct(chance * 100)]]);
      };
      form.onsubmit = e => e.preventDefault();
      form.oninput = calc;
      calc();
      main.onclick = e => {
        const to = e.target.closest('[data-jump]');
        if (to) document.getElementById(to.dataset.jump).scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
      };
    },
  };
}

/* ---- items and equipment ---- */
const CLASS_BITS = [['beginner', 0], ['warrior', 1], ['magician', 2], ['bowman', 4], ['thief', 8], ['pirate', 16]];
const wears = (job = 0, bit) => job === 0 || (job < 0 ? bit === 0 : (job & bit) !== 0);

async function itemList(query, equip) {
  await need('items');
  const types = equip ? D.meta.equipTypes : D.meta.itemTypes, base = equip ? '/equipment' : '/items';
  const all = once('items:' + equip, () => list('items').filter(i => isEquip(i.id) === equip));
  const typeName = new Map(types.map(t => [String(t.id), t.name]));
  const sorts = equip ? { level: i => i.req?.lev || 0, name: () => 0, id: i => i.id } : { name: () => 0, id: i => i.id, price: i => -(i.price || 0) };
  const first = Object.keys(sorts)[0];
  const tiles = [...group(types, t => t.group)].map(([g, ts]) => h`<h3>${g}</h3><div class="tiles">${ts.map(t => h`<a class="tile" href="${base}?type=${t.id}">${img('item', t.icon)}<span>${t.name}</span></a>`)}</div>`);
  return listing({
    name: equip ? 'Equipment' : 'Items', query,
    fields: [text('q', 'Search name or ID', query), select('type', 'Type', [['', 'Any type'], ...types.map(t => [t.id, t.name])], query),
      equip && select('class', 'Class', [['', 'Any class'], ...CLASS_BITS.map(([c]) => [c, title(c)])], query),
      equip && select('lv', 'Required level', [['', 'Any level'], ['0-0', 'No level'], ...BANDS], query),
      select('sort', 'Sort', Object.keys(sorts).map(k => [k, `Sort: ${k === 'id' ? 'ID' : title(k)}`]), query)],
    results: q => {
      const bit = CLASS_BITS.find(c => c[0] === q.class)?.[1];
      const hit = sortBy(all.filter(i => matches(q.q, i) && (!q.type || String(i.type) === q.type)
        && (bit === undefined || wears(i.req?.job, bit)) && (!q.lv || inBand(q.lv, i.req?.lev || 0))), Object.hasOwn(sorts, q.sort) ? sorts[q.sort] : sorts[first])
        .sort((a, b) => named(b) - named(a));
      return h`${!q.q && !q.type && !q.page && !q.class && !q.lv && h`${tiles}<h3>Everything</h3>`}${paged(hit, q, i => row({
        href: hrefOf('items', i.id), icon: img('item', i.id), name: i.name, sub: `#${i.id} · ${typeName.get(String(i.type)) || 'Other'}`,
        badges: [i.cash && badge('CASH'), i.quest && badge('QUEST', 'hot')],
        cells: equip ? [['Req. level', i.req?.lev || '—']] : [['Price', i.price ? num(i.price) : '—']],
      }))}`;
    },
  });
}

/* The client's own item window (v84): labels, order and art. Attack and defence have no plus sign. */
const LABELS = { str: 'STR', dex: 'DEX', int: 'INT', luk: 'LUK', hp: 'HP', mp: 'MP', watk: 'WEAPON ATTACK', matk: 'MAGIC ATTACK', wdef: 'WEAPON DEF.', mdef: 'MAGIC DEF.', acc: 'ACCURACY', avoid: 'AVOIDABILITY', hands: 'HANDS', speed: 'SPEED', jump: 'JUMP' };
const FLAT = ['watk', 'matk', 'wdef', 'mdef'];
/* How the client colours a name (CItemInfo at 0x5DB92D, fonts at 0x92A0A7): points above the base item, HP and MP count a tenth. */
function nameColor(id, item, worn) {
  const scrolled = worn.scrolled ? 'orange' : '';
  if (item.cash || Math.floor(id / 100000) === 19) return scrolled;
  const over = k => (worn.stats?.[k] || 0) - (item.stats?.[k] || 0);
  const points = Object.keys(LABELS).reduce((sum, k) => sum + (k === 'hands' ? 0 : k === 'hp' || k === 'mp' ? Math.trunc(over(k) / 10) : over(k)), 0);
  return points < 0 ? 'gray' : points < 6 ? scrolled : points < 23 ? 'blue' : points < 40 ? 'violet' : 'yellow';
}
const ui = (...names) => names.map(n => h`<img src="/img/ui/${n}.png" alt="">`);

/* `worn` is one character's copy of the item; without it the base item is shown. */
function tooltipCard(id, item, worn) {
  const req = item.req || {}, equip = isEquip(id), stats = (worn || item).stats;
  const made = [worn?.scrolled && `+${worn.scrolled}`, equip && ['Male', 'Female'][Math.floor(id / 1000) % 10]].filter(Boolean).join('');
  const type = D.meta.equipTypes.find(t => t.id === item.type)?.name;
  const line = (label, value, cls = '') => h`<li>${label} : <b class="${cls}">${value}</b></li>`;
  const need = (k, v = 0) => h`<li><span class="sr">Required ${k === 'POP' ? 'fame' : k}: ${v}</span>${ui(`Can-req${k}`, ...(k === 'POP' && !v ? ['Can-none'] : [...String(v)].map(n => `Can-${n}`)))}</li>`;
  // ponytail: growing gear always reads level 1, 0%; nothing on this server has gained item EXP yet
  const grow = item.grows ? ['GrowthEnabled', ['1'], ['0', 'percent']] : ['GrowthDisabled', ['none'], ['none']];
  const growth = (k, parts) => h`<li>${ui(...[`item${k}`, ...parts].map(n => `${grow[0]}-${n}`))}</li>`;
  return h`<div class="ig${equip ? '' : ' ig-item'}"><p class="ig-name ${worn && nameColor(id, item, worn)}">${item.name}${made && ` (${made})`}</p>
    <div class="ig-top"><span class="ig-icon">${img('item', id, 'zoom')}</span>
      ${equip ? h`<ul class="ig-req">${['LEV', 'STR', 'DEX', 'INT', 'LUK', 'POP'].map(k => need(k, req[k.toLowerCase()]))}${growth('LEV', grow[1])}${growth('EXP', grow[2])}</ul>`
        : h`<p class="ig-desc">${lines(item.desc)}</p>`}</div>
    ${equip && h`<p class="ig-classes">${CLASS_BITS.map(([c, bit]) => h`<span>${ui(`${wears(req.job, bit) ? 'Can' : 'Cannot'}-${c}`)}<span class="sr">${c}${wears(req.job, bit) ? ' can wear' : ' cannot wear'}</span></span>`)}</p>
      <ul class="ig-stats">${type && line('CATEGORY', type.toUpperCase(), 'thin')}${SPEEDS[item.atkSpeed] && line('ATTACK SPEED', SPEEDS[item.atkSpeed], 'thin')}${Object.entries(LABELS).filter(([k]) => stats?.[k]).map(([k, n]) => line(n, `${stats[k] > 0 && !FLAT.includes(k) ? '+' : ''}${stats[k]}`))}${item.slots > 0 && line('NUMBER OF UPGRADES AVAILABLE', worn ? worn.slots || 0 : item.slots)}</ul>
      ${item.desc && h`<p class="ig-desc">${lines(item.desc)}</p>`}`}
  </div>`;
}

async function itemPage(query, id) {
  await need(...NEEDS);
  const item = D.items[id];
  if (!item) return null;
  const equip = isEquip(id), base = equip ? '/equipment' : '/items';
  const typeName = (equip ? D.meta.equipTypes : D.meta.itemTypes).find(t => String(t.id) === String(item.type))?.name || 'Other';
  const needed = idx.needsOfItem().get(id), uses = idx.makerUses().get(id);
  return {
    title: item.name,
    html: h`${crumbs([equip ? 'Equipment' : 'Items', base], [typeName, `${base}?type=${item.type}`], [item.name])}
    ${hero({ eyebrow: `Item #${id}`, name: item.name, badges: [badge(typeName, 'hot'), item.cash && badge('Cash'), item.quest && badge('Quest item')], art: h`<img src="/img/item/${id}.png" alt="">` })}
    <div class="cols"><div>
      ${card('', h`${tooltipCard(id, item)}<p class="note center">${item.price ? `NPC price: ${num(item.price)} mesos` : 'No NPC price'}${item.slotMax > 1 && ` · Max per slot: ${num(item.slotMax)}`}</p>`)}
    </div><div>
      ${card('Obtainable from', sources(id))}
      ${needed && card('Needed for quests', more(needed.map(([, q, n]) => row({ href: `/quests/${q}`, icon: h`<span class="ic">★</span>`, name: label('quests', q), cells: [['Qty', num(n)]] })), 20, 'quests'))}
      ${uses && card('Used in Maker', more(uses.map(([, out, n]) => row({ href: hrefOf('items', out), icon: img('item', out), name: label('items', out), cells: [['Qty', num(n)]] })), 20, 'recipes'))}
    </div></div>`,
  };
}

/* ---- maps ---- */
const mapRow = m => row({
  href: `/maps/${m.id}`, icon: img('mark', m.mark), name: m.name, sub: `${m.street || 'Unnamed street'} · #${m.id}`,
  badges: m.town && badge('TOWN', 'hot'), cells: [['Monsters', m.mobs?.length || 0], ['NPCs', m.npcs?.length || 0]],
});

const streetOf = m => m.street || 'Unnamed street';
const streetHref = (region, street) => `/maps?${new URLSearchParams({ region, street })}`;

async function mapList(query) {
  await need('maps');
  // ids come out ascending, so streets are ordered by their first map: towns and main roads first
  const all = once('maps:sorted', () => [...group(list('maps'), m => `${m.region}|${m.street}`).values()].flat());
  const reg = query.region && region(query.region);
  const here = reg && all.filter(m => String(m.region) === query.region), streets = reg && [...group(here, streetOf)];
  const tiles = (_, part) => [...group(part, streetOf)].map(([street, ms]) => h`<h3>${street}</h3>
    <div class="tiles">${ms.map(m => h`<a class="tile" href="/maps/${m.id}"><span>${label('maps', m.id)}${m.town && h` ${badge('TOWN', 'hot')}`}</span></a>`)}</div>`);
  const cards = () => {
    const count = group(all, m => String(m.region));
    return [...group(D.meta.regions.filter(r => count.has(String(r.id))), r => r.group)].map(([g, rs]) => h`<h3>${g}</h3>
      <div class="tiles big">${rs.map(r => h`<a class="tile" href="/maps?region=${r.id}">${img('mark', r.mark)}<span>${r.name}<small>${plural(count.get(String(r.id)).length, 'map')}</small></span></a>`)}</div>`);
  };
  const view = listing({
    name: reg ? reg.name : 'Maps', query,
    fields: [query.region && h`<input type="hidden" name="region" value="${query.region}">`, text('q', reg ? `Search maps in ${reg.name}` : 'Search map name, street or ID', query),
      reg && select('street', 'Street', [['', 'All streets'], ...streets.map(([s, ms]) => [s, `${s} (${ms.length})`])], query)],
    results: q => {
      if (!q.region && !q.q) return cards();
      const s = (q.q || '').trim().toLowerCase();
      return paged(all.filter(m => (!q.region || String(m.region) === q.region) && (!q.street || streetOf(m) === q.street) && (matches(q.q, m) || (m.street || '').toLowerCase().includes(s))), q,
        q.region ? m => m : mapRow, q.region ? tiles : rows);
    },
  });
  if (query.region) view.html = h`${crumbs(['Maps', '/maps'], [reg?.name || 'Unknown'])}${view.html}`;
  if (!reg) return view;
  const { after } = view;
  return { ...view, after(main) {
    after(main);
    const entry = (name, n, href, on) => h`<a href="${href}" aria-current="${on ? 'page' : 'false'}">${name} <small>${n}</small></a>`;
    $('#nav a[href="/maps"]').insertAdjacentHTML('afterend', h`<div class="streets" role="group" aria-label="Streets in ${reg.name}">${entry('All streets', here.length, `/maps?region=${reg.id}`, !query.street)}
      ${streets.map(([s, ms]) => entry(s, ms.length, streetHref(reg.id, s), s === query.street))}</div>`);
    const menu = $('#nav .streets');
    $('[aria-current=page]', menu)?.scrollIntoView({ block: 'nearest' });
    return () => menu.remove();
  } };
}

async function mapPage(query, id) {
  await need('maps', 'mobs', 'npcs', 'drops', 'items', 'quests');
  const m = D.maps[id];
  if (!m) return null;
  const reg = region(m.region);
  const npcIds = [...new Set((m.npcs || []).map(n => n[0]))];
  const links = [...new Set((m.portals || []).map(p => p[2]))].filter(to => to !== id && D.maps[to]);
  const monsters = [...m.mobs || []].sort((a, b) => (D.mobs[a[0]]?.level || 0) - (D.mobs[b[0]]?.level || 0));
  return {
    title: m.name,
    html: h`${crumbs(['Maps', '/maps'], reg ? [reg.name, `/maps?region=${reg.id}`] : ['Unknown region'], ...(reg ? [[streetOf(m), streetHref(reg.id, streetOf(m))]] : []), [m.name])}
    ${hero({ eyebrow: `Map #${id}${reg ? ` · ${reg.name}` : ''}`, name: m.name, badges: [m.street && badge(m.street), m.town && badge('TOWN', 'hot'), m.bgm && badge(`♪ ${m.bgm.split('/').pop()}`)], art: m.mark && h`<img src="/img/mark/${m.mark}.png" alt="">` })}
    ${m.mini && card('Minimap', h`${minimap(id)}<p class="legend"><span class="dot npc"></span> NPC <span class="dot portal"></span> Portal</p>`)}
    <div class="cols flip"><div class="aside">
      ${card('Map info', facts([['Region', reg && h`<a href="/maps?region=${reg.id}">${reg.name}</a>`], ['Street', m.street && reg ? h`<a href="${streetHref(reg.id, m.street)}">${m.street}</a>` : m.street], ['Map ID', id], ['Return map', m.ret && m.ret !== id && D.maps[m.ret] && link('maps', m.ret)]]))}
      ${npcIds.length > 0 && card('NPCs', h`<ul class="rows">${npcIds.map(n => h`<li class="row" data-npcrow="${n}">${img('npc', n)}<span class="grow"><strong>${link('npcs', n)}</strong><small>${D.npcs[n]?.func}</small></span>
        ${m.mini && h`<button type="button" class="btn" data-locate="${n}">Locate</button>`}</li>`)}</ul>`)}
      ${links.length > 0 && card('Connected maps', rows(links.map(to => row({ href: `/maps/${to}`, icon: h`<span class="ic">⇄</span>`, name: label('maps', to), sub: D.maps[to].street }))))}
    </div><div>
      ${card('Monsters on this map', monsters.length ? h`<ul class="rows">${monsters.map(([mob, n, respawn]) => {
        const mm = D.mobs[mob], drops = [...idx.dropsOfMob().get(mob) || []].sort((a, b) => b[4] - a[4]);
        return h`<li class="stack"><div class="row">${img('mob', mob)}<span class="grow"><strong>${link('mobs', mob)}</strong> ${mm?.boss && badge('BOSS', 'boss')}
          <small>${mm && `Lv. ${mm.level} · ${num(mm.hp)} HP · ${num(mm.exp)} EXP`}</small></span>
          <span class="cells"><span><small>Count</small><b>${n}</b></span><span><small>Respawn</small><b>${respawn > 0 ? `${respawn}s` : respawn < 0 ? 'once' : 'normal'}</b></span></span></div>
          ${drops.length > 0 && h`<details class="more"><summary>Best drops</summary>${rows(drops.slice(0, 10).map(dropRow))}<a href="/monsters/${mob}">All ${drops.length} drops</a></details>`}</li>`;
      })}</ul>` : empty('No monsters spawn here.'))}
    </div></div>`,
    after(main) {
      const light = n => {
        for (const el of main.querySelectorAll('[data-npc], [data-npcrow]')) el.classList.toggle('on', +(el.dataset.npc || el.dataset.npcrow) === n);
      };
      main.onclick = e => {
        const locate = e.target.closest('[data-locate]'), pin = e.target.closest('[data-npc]');
        if (locate) { light(+locate.dataset.locate); $('.minimap', main).scrollIntoView({ block: 'nearest' }); }
        if (pin) light(+pin.dataset.npc);
        if (locate) $('.pin.on', main)?.scrollIntoView({ block: 'nearest', inline: 'center' });
      };
    },
  };
}

/* ---- NPCs ---- */
async function npcList(query) {
  await need('npcs', 'maps');
  const all = once('npcs:sorted', () => [...list('npcs')].sort(byName));
  const regionsOf = n => (n.maps || []).map(id => String(D.maps[id]?.region));
  return listing({
    name: 'NPCs', query,
    fields: [text('q', 'Search NPC name or ID', query), regionSelect(new Set(all.flatMap(regionsOf)), query), select('type', 'Type', [['', 'Any NPC'], ['shop', 'Shops']], query)],
    results: q => paged(all.filter(n => matches(q.q, n) && (!q.region || regionsOf(n).includes(q.region)) && (!q.type || n.shop)), q, n => row({
      href: `/npcs/${n.id}`, icon: img('npc', n.id), name: n.name, sub: `${n.func ? `${n.func} · ` : ''}#${n.id}`,
      badges: n.shop && badge('SHOP'), cells: [['Location', n.maps ? nameOf('maps', n.maps[0]) : '—']],
    })),
  });
}

async function npcPage(query, id) {
  await need('npcs', 'maps', 'items', 'quests');
  const n = D.npcs[id];
  if (!n) return null;
  const questRows = qs => more([...qs].sort(byLevel).map(questRow), 10, 'quests');
  const starts = idx.npcStarts().get(id), ends = idx.npcEnds().get(id);
  return {
    title: n.name,
    html: h`${crumbs(['NPCs', '/npcs'], [n.name])}
    ${hero({ eyebrow: `NPC #${id}`, name: n.name, badges: [n.func && badge(n.func, 'hot'), n.shop && badge('Shop')], art: h`<img src="/img/npc/${id}.png" alt="">` })}
    ${n.quote && h`<blockquote>${lines(n.quote)}</blockquote>`}
    <div class="cols"><div>
      ${card('Locations', n.maps ? n.maps.slice(0, 12).map(map => h`<div class="spot"><p>${mapTitle(map)}</p>${minimap(map, { portals: false, npc: id })}</div>`) : empty('Not placed on any map.'))}
      ${n.maps?.length > 12 && card('More locations', rows(n.maps.slice(12).map(map => entry({ name: mapTitle(map) }))))}
    </div><div>
      ${n.shop && card('Shop', rows(n.shop.map(([item, price, pitch]) => row({ href: hrefOf('items', item), icon: img('item', item), name: label('items', item), cells: [['Price', price ? `${num(price)} mesos` : `${num(pitch)} Perfect Pitch`]] }))))}
      ${starts && card('Quests started here', questRows(starts))}
      ${ends && card('Quests completed here', questRows(ends))}
      ${!n.shop && !starts && !ends && card('Services', empty('No shop or quests.'))}
    </div></div>`,
  };
}

/* ---- quests ---- */
const byLevel = (a, b) => (a.req?.lvmin || 0) - (b.req?.lvmin || 0) || byName(a, b);
const questBadges = q => [q.repeat && badge('Repeatable'), q.auto && badge('Auto'), q.req?.jobs && badge([...new Set(q.req.jobs.map(j => title(jobGroup(j) || 'other')))].slice(0, 3).join(' / '))];
function questRow(q) {
  return row({
    href: `/quests/${q.id}`, icon: q.npcStart ? img('npc', q.npcStart) : h`<span class="ic">★</span>`, name: q.name, badges: questBadges(q),
    sub: [q.parent, `Quest #${q.id}`].filter(Boolean).join(' · '),
    cells: [['Level', q.req?.lvmin ? `${q.req.lvmin}+` : '—'], ['EXP', q.reward?.exp ? num(q.reward.exp) : '—']],
  });
}

async function questList(query) {
  await need('quests', 'npcs');
  const all = list('quests');
  return listing({
    name: 'Quests', query,
    fields: [text('q', 'Search quest name or ID', query), regionSelect(new Set(all.map(q => String(q.region))), query),
      select('class', 'Class', [['', 'Any class'], ...GROUPS.map(g => [g, title(g)])], query), select('lv', 'Minimum level', [['', 'Any level'], ...BANDS], query),
      select('type', 'Type', [['', 'Any type'], ['repeat', 'Repeatable'], ['once', 'One time'], ['items', 'Collect items'], ['mobs', 'Hunt monsters']], query),
      select('sort', 'Sort', [['level', 'Sort: Level'], ['name', 'Sort: Name'], ['exp', 'Sort: EXP']], query)],
    results: q => paged(all.filter(x => matches(q.q, x) && (!q.region || String(x.region) === q.region)
      && (!q.class || !x.req?.jobs || x.req.jobs.some(j => jobGroup(j) === q.class))
      && (!q.lv || inBand(q.lv, x.req?.lvmin || 1))
      && (!q.type || (q.type === 'repeat' ? x.repeat : q.type === 'once' ? !x.repeat : x.need?.[q.type])))
      .sort(q.sort === 'name' ? byName : q.sort === 'exp' ? (a, b) => (b.reward?.exp || 0) - (a.reward?.exp || 0) : byLevel)
      .sort((a, b) => named(b) - named(a)), q, questRow),
  });
}

async function questPage(query, id) {
  await need(...NEEDS);
  const q = D.quests[id];
  if (!q) return null;
  const req = q.req || {}, needs = q.need || {}, reward = q.reward || {};
  const prev = [...new Set([...(req.quests || []).map(r => r[0]), ...(idx.before().get(id) || []).map(x => x.id)])].filter(x => D.quests[x] && x !== id);
  const next = [...new Set([...(q.next ? [q.next] : []), ...(idx.after().get(id) || []).map(x => x.id)])].filter(x => D.quests[x] && x !== id);
  const chain = ids => more(ids.map(x => questRow(D.quests[x])), 6, 'quests');
  const npc = (n, role) => {
    const map = D.npcs[n]?.maps?.[0];
    return h`<div class="spot">${rows(D.npcs[n] ? row({ href: `/npcs/${n}`, icon: img('npc', n), name: label('npcs', n), sub: role }) : entry({ icon: img('npc', n), name: `#${n}`, sub: role }))}
      ${map && h`<p>${mapTitle(map)}</p>${minimap(map, { portals: false, npc: n })}`}</div>`;
  };
  const itemRows = items => rows(items.map(([item, n, , who]) => row({ href: hrefOf('items', item), icon: img('item', item), name: label('items', item), sub: who && `${who} only`, cells: [['Qty', num(n)]] })));
  const rewardItems = [[0, 'Items'], [1, 'Choose one'], [2, 'Random one']].map(([kind, name]) => {
    const part = (reward.items || []).filter(r => (r[2] || 0) === kind);
    return part.length > 0 && h`<h3>${name}</h3>${itemRows(part)}`;
  });
  const needBody = [
    (needs.items || []).map(([item, n]) => h`<div class="need"><div class="need-head">${img('item', item)}<strong>${link('items', item)}</strong> ${badge(`×${num(n)}`, 'hot')}</div>${sources(item, { shown: 5, quest: id })}</div>`),
    (needs.mobs || []).map(([mob, n]) => h`<div class="need"><div class="need-head">${img('mob', mob)}<strong>Defeat ${link('mobs', mob)}</strong> ${badge(`×${num(n)}`, 'hot')}</div><p class="where">${D.mobs[mob] ? where(mob) : 'Unknown monster'}</p></div>`),
    needs.mesos && h`<div class="need"><div class="need-head">${mesoIcon}<strong>${num(needs.mesos)} mesos</strong></div></div>`,
  ];
  const steps = (q.text || []).map((t, i) => t && h`<li><b>${['Start', 'In progress', 'Complete'][i]}</b><p>${lines(t)}</p></li>`);
  return {
    title: q.name,
    html: h`${crumbs(['Quests', '/quests'], region(q.region) ? [region(q.region).name, `/quests?region=${q.region}`] : [q.parent || 'Quest'], [q.name])}
    ${hero({ eyebrow: `${q.parent || region(q.region)?.name || 'Quest'} · Quest #${id}`, name: q.name, badges: [req.lvmin && badge(`Lv. ${req.lvmin}+`, 'hot'), questBadges(q)], art: q.npcStart && h`<img src="/img/npc/${q.npcStart}.png" alt="">` })}
    <div class="cols"><div>
      ${card('NPCs', q.npcStart || q.npcEnd ? h`${q.npcStart && npc(q.npcStart, q.npcStart === q.npcEnd ? 'Start and complete here' : 'Start here')}${q.npcEnd && q.npcEnd !== q.npcStart && npc(q.npcEnd, 'Complete here')}` : empty('No NPC: starts and ends automatically.'))}
      ${card('Requirements', facts([['Min. level', req.lvmin], ['Max. level', req.lvmax], ['Jobs', req.jobs && jobNames(req.jobs)], ['Fame', req.fame],
        ['Quests', req.quests && req.quests.map(([x, state]) => h`<div>${link('quests', x)} <span class="dim">(${['not started', 'in progress', 'completed'][state] || state})</span></div>`)],
        ['Items held', req.items && req.items.map(([item, n]) => h`<div>${link('items', item)}${n > 1 && ` ×${n}`}</div>`)],
        ['Must not hold', req.without && req.without.map(item => h`<div>${link('items', item)}</div>`)]]))}
    </div><div>
      ${(needs.items || needs.mobs || needs.mesos) && card('What you need', needBody)}
      ${card('Rewards', h`${facts([['EXP', reward.exp && num(reward.exp)], ['Mesos', reward.mesos && num(reward.mesos)], ['Fame', reward.fame]])}${rewardItems}
        ${reward.skills && h`<h3>Skills</h3><div class="chips">${reward.skills.map(s => badge(s[1] || `Skill ${s[0]}`))}</div>`}
        ${q.given && h`<h3>Given when you accept</h3>${itemRows(q.given)}`}
        ${reward.scripted && h`<p class="note">A server script decides part of this reward.</p>`}
        ${!Object.keys(reward).length && !q.given && empty('No listed reward.')}`)}
      ${steps.some(Boolean) && card('Quest log', h`<ol class="steps">${steps}</ol>`)}
      ${prev.length > 0 && card('Previous quests', chain(prev))}
      ${next.length > 0 && card('Next quests', chain(next))}
    </div></div>`,
  };
}

/* ---- rankings ---- */
const api = async url => {
  const r = await fetch(url);
  if (r.status === 404) return null;
  if (!r.ok) throw new Error(`Rankings unavailable (HTTP ${r.status})`);
  return r.json();
};
const ago = t => {
  const when = typeof t === 'number' ? (t < 1e12 ? t * 1000 : t) : Date.parse(t);
  const s = Math.max(0, Math.round((Date.now() - when) / 1000));
  return Number.isNaN(s) ? '' : `updated ${s < 60 ? `${s} s` : s < 3600 ? `${Math.floor(s / 60)} min` : `${Math.floor(s / 3600)} h`} ago`;
};
const petName = p => p.name || nameOf('items', p.id);
const figure = (c, cls = '') => c.look && h`<span class="figure ${cls}"><img src="/portrait/${c.look}.png" alt="" loading="lazy"></span>`;
const rankRow = r => row({
  href: `/rankings/${r.id}`, icon: h`<span class="ic rank">${r.rank}</span>${figure(r)}`, name: r.name, badges: r.bot && badge('BOT', 'bot'), sub: [r.jobName, r.guild].filter(Boolean).join(' · '),
  cells: [['Level', r.level], ['EXP', `${(+r.expPct || 0).toFixed(1)}%`], ['Fame', num(r.fame)]],
});

async function rankings(query) {
  await need();
  const url = q => '/api/rankings?' + new URLSearchParams({ kind: q.kind || 'all', job: q.job || '', q: q.q || '', sort: q.sort || 'level', page: q.page || 1 });
  let current = query, data = await api(url(current)), fetched = Date.now();
  const results = () => h`<p class="note" id="ago">${ago(data.updated)}</p>${data.rows.length ? rows(data.rows.map(rankRow)) : empty('No characters match.')}
    <p class="count">${plural(data.total, 'character')}</p>${pager(data.page, data.pages, current)}`;
  return {
    title: 'Rankings',
    html: h`<h1 class="page">Rankings</h1>
      <form class="filters" role="search">${text('q', 'Search character name', query)}
        ${select('kind', 'Show', [['', 'Everyone'], ['player', 'Players only'], ['bot', 'Bots only']], query)}${select('job', 'Job', [['', 'All jobs'], ...GROUPS.map(g => [g, title(g)])], query)}${select('sort', 'Sort', [['level', 'Sort: Level'], ['fame', 'Sort: Fame']], query)}</form>
      <div id="list">${results()}</div><p class="note">Characters are shown as of their last save.</p>`,
    after(main) {
      const form = $('.filters', main), out = $('#list', main);
      let wait, asked = 0;
      const load = async () => {
        const mine = ++asked;
        fetched = Date.now();
        try {
          const fresh = await api(url(current));
          if (mine !== asked || !out.isConnected) return;
          data = fresh;
          if (!out.contains(document.activeElement)) out.innerHTML = results();
        } catch (e) {
          if (mine === asked && $('#ago', out)) $('#ago', out).textContent = e.message;
        }
      };
      form.onsubmit = e => e.preventDefault();
      form.oninput = () => {
        clearTimeout(wait);
        wait = setTimeout(() => {
          const p = new URLSearchParams([...new FormData(form)].filter(x => x[1]));
          current = Object.fromEntries(p);
          history.replaceState(history.state, '', `/rankings?${p}`);
          load();
        }, 250);
      };
      const timer = setInterval(() => {
        if (document.hidden) return;
        if (Date.now() - fetched >= 60000) load();
        else if ($('#ago', out)) $('#ago', out).textContent = ago(data.updated);
      }, 5000);
      return () => { clearInterval(timer); clearTimeout(wait); };
    },
  };
}

const SLOTS = [[49, 'Medal'], [1, 'Hat'], [2, 'Face'], [4, 'Earring'], [17, 'Pendant'], [3, 'Eye'], [9, 'Cape'], [12, 'Ring'],
  [11, 'Weapon'], [5, 'Top'], [10, 'Shield'], [13, 'Ring'], [50, 'Belt'], [6, 'Bottom'], [8, 'Gloves'], [15, 'Ring'], [18, 'Mount'], [7, 'Shoes'], [19, 'Saddle'], [16, 'Ring']];

function slotCell(e, name) {
  if (!e) return h`<div class="slot vacant"><span>${name}</span></div>`;
  const item = D.items[e.itemId];
  return h`<div class="slot" tabindex="0" role="group" aria-label="${name}: ${nameOf('items', e.itemId)}">${img('item', e.itemId)}
    <div class="tip">${item ? h`${tooltipCard(e.itemId, item, e)}<a href="${hrefOf('items', e.itemId)}">Item page</a>` : nameOf('items', e.itemId)}</div></div>`;
}

async function character(query, id) {
  const [c] = await Promise.all([api(`/api/char/${id}`), need('items', 'maps')]);
  if (!c) return null;
  const worn = cash => new Map((c.equips || []).filter(e => !!e.cash === cash).map(e => [e.slot, e]));
  const normal = worn(false), cash = worn(true);
  const other = [...normal.values()].filter(e => !SLOTS.some(s => s[0] === e.slot));
  const slotName = e => SLOTS.find(s => s[0] === e.slot)?.[1] || `Slot ${e.slot}`;
  const exp = Math.min(100, Math.max(0, +c.expPct || 0));
  return {
    title: c.name,
    html: h`${crumbs(['Rankings', '/rankings'], [c.name])}
    ${hero({ eyebrow: 'Character', name: c.name, badges: [c.bot && badge('BOT', 'bot'), badge(`Lv. ${c.level}`, 'hot'), badge(c.jobName || `Job ${c.job}`), c.guild && badge(`Guild: ${c.guild}`)], art: figure(c, 'big') })}
    <div class="cols"><div>
      ${card('Character', h`<p class="note">EXP ${exp.toFixed(2)}%</p><div class="bar" role="progressbar" aria-label="Experience" aria-valuenow="${exp}" aria-valuemin="0" aria-valuemax="100"><span style="width:${exp}%"></span></div>
        ${facts([['STR', c.str], ['DEX', c.dex], ['INT', c.int], ['LUK', c.luk], ['Max HP', num(c.maxhp)], ['Max MP', num(c.maxmp)], ['Fame', num(c.fame)], ['Last map', D.maps[c.map] && link('maps', c.map)]])}
        <p class="note">Data is as of the character's last save.</p>`)}
      ${c.pets?.length > 0 && card('Pets', rows(c.pets.map(p => row({ href: hrefOf('items', p.id), icon: img('pet', p.id), name: petName(p), sub: nameOf('items', p.id), cells: [['Level', p.level]] }))))}
    </div><div>
      ${card('Equipment', h`<div class="equips">${SLOTS.map(([pos, name]) => slotCell(normal.get(pos), name))}</div>
        ${other.length > 0 && h`<h3>Other</h3><div class="equips">${other.map(e => slotCell(e, slotName(e)))}</div>`}`)}
      ${cash.size > 0 && card('Cash equipment', h`<div class="equips">${[...cash.values()].map(e => slotCell(e, slotName(e)))}</div>`)}
    </div></div>`,
    after(main) {
      const place = e => {
        const slot = e.target.closest('.slot:not(.vacant)');
        if (!slot) return;
        const tip = $('.tip', slot);
        tip.style.marginLeft = '0';
        const r = tip.getBoundingClientRect(), max = document.documentElement.clientWidth - 8;
        if (r.width) tip.style.marginLeft = `${r.right > max ? max - r.right : r.left < 8 ? 8 - r.left : 0}px`;
      };
      main.onpointerover = place;
      $('.cols', main).addEventListener('focusin', place);
      main.onclick = e => {
        const slot = !e.target.closest('a') && e.target.closest('.slot:not(.vacant)');
        if (!slot) return;
        if (e.target.closest('.tip')) return document.activeElement.blur();
        slot.focus();
        place(e);
        $('.tip', slot).scrollIntoView({ block: 'nearest' });
      };
    },
  };
}

/* ---- home ---- */
const SECTIONS = [['Monsters', '/monsters', ['mob', 100100], 'Stats, drops and spawn maps'], ['Equipment', '/equipment', ['item', 1302000], 'Requirements and where to get it'],
  ['Items', '/items', ['item', 2000000], 'Use, setup and etc items'], ['Maps', '/maps', ['item', 2030000], 'Minimaps, monsters and NPCs'], ['NPCs', '/npcs', ['npc', 9010000], 'Locations, shops and quests'],
  ['Quests', '/quests', ['item', 4161001], 'What you need and where to get it'], ['Rankings', '/rankings', ['item', 1142000], 'Players, bots and their gear']];

async function home() {
  const [, top] = await Promise.all([need(), api('/api/rankings').catch(() => null)]);
  const rates = D.meta.rates || {}, exp = rates.expByLevel;
  return {
    title: '',
    html: h`<div class="hero home"><div><p class="eyebrow">QuickStory</p><h1>Library</h1><p>What drops where, which monsters live on which map, and how to finish every quest.</p>
      <form class="search" role="search" id="hsearch"><label class="sr" for="hq">Search the library</label><input id="hq" type="search" placeholder="Monster, item, map, NPC, quest…" autocomplete="off" role="combobox" aria-expanded="false" aria-controls="hresults"><div class="results" id="hresults" role="listbox" aria-label="Search results" hidden></div></form></div></div>
    <div class="tiles big">${SECTIONS.map(([name, href, icon, about]) => h`<a class="tile" href="${href}">${img(...icon)}<span>${name}<small>${about}</small></span></a>`)}</div>
    ${card('Server rates', h`<div class="rates">${[['EXP, rising with level', exp && `${exp[0][1]}–${exp.at(-1)[1]}`], ['Meso', rates.meso], ['Drop', rates.drop], ['Boss drop', rates.boss], ['Quest', rates.quest]].map(([k, v]) => v && h`<div><b>${v}×</b><span>${k}</span></div>`)}</div>`)}
    ${card('Top characters', h`${top?.rows.length ? rows(top.rows.slice(0, 10).map(rankRow)) : empty(top ? 'Nobody yet.' : 'Rankings are unavailable right now.')}<p><a href="/rankings">Full leaderboard ›</a></p>`)}`,
    after: main => searchBox($('#hsearch', main)),
  };
}

/* ---- global search ---- */
const SEARCH = [['Monsters', 'mobs'], ['Equipment', 'items', true], ['Items', 'items', false], ['Maps', 'maps'], ['NPCs', 'npcs'], ['Quests', 'quests']];
function find(s) {
  return SEARCH.map(([name, kind, equip]) => {
    const hits = [];
    for (const x of list(kind)) {
      if (equip !== undefined && isEquip(x.id) !== equip) continue;
      const n = x.name.toLowerCase(), id = String(x.id);
      const score = n === s || id === s ? 0 : n.startsWith(s) ? 1 : n.includes(s) ? 2 : /^\d{3,}$/.test(s) && id.startsWith(s) ? 3 : 9;
      if (score < 9) hits.push([score, x]);
    }
    hits.sort((a, b) => a[0] - b[0] || a[1].name.length - b[1].name.length);
    return [name, hits.slice(0, 5).map(([, x]) => ({
      href: hrefOf(kind, x.id), name: x.name, sub: kind === 'mobs' ? `Lv. ${x.level} · #${x.id}` : kind === 'maps' ? `${x.street || ''} · #${x.id}` : `#${x.id}`,
      icon: ART[kind] ? img(ART[kind], x.id) : kind === 'maps' ? img('mark', x.mark) : h`<span class="ic">★</span>`,
    }))];
  });
}

function searchBox(form) {
  const input = $('input', form), box = $('.results', form);
  let wait, asked = 0, active = -1;
  const options = () => [...box.querySelectorAll('[role=option]')];
  const open = on => { box.hidden = !on; input.setAttribute('aria-expanded', on); if (!on) input.removeAttribute('aria-activedescendant'); };
  const move = to => {
    const all = options();
    if (!all.length) return;
    active = (to + all.length) % all.length;
    all.forEach((o, i) => o.setAttribute('aria-selected', i === active));
    all[active].scrollIntoView({ block: 'nearest' });
    input.setAttribute('aria-activedescendant', all[active].id);
  };
  const run = async () => {
    const s = input.value.trim().toLowerCase(), mine = ++asked;
    if (!s) return open(false);
    open(true);
    if (!box.innerHTML) box.innerHTML = h`<p class="empty">Searching…</p>`;
    let groups;
    try {
      await need('mobs', 'items', 'maps', 'npcs', 'quests');
      groups = find(s);
    } catch {
      if (mine === asked) box.innerHTML = h`<p class="empty">Search data could not be loaded.</p>`;
      return;
    }
    const draw = () => {
      if (mine !== asked) return;
      let n = 0;
      const shown = groups.filter(g => g[1].length);
      box.innerHTML = shown.length ? h`${shown.map(([name, hits]) => h`<div role="group" aria-label="${name}"><p class="group">${name}</p>${hits.map(x => h`<a id="${input.id}-${n++}" role="option" tabindex="-1" aria-selected="false" class="row" href="${x.href}">${x.icon}<span class="grow"><strong>${x.name}</strong><small>${x.sub}</small></span></a>`)}</div>`)}` : h`<p class="empty">No results.</p>`;
      active = -1;
      move(0);
    };
    draw();
    const chars = await Promise.all(['player', 'bot'].map(k => api(`/api/rankings?${new URLSearchParams({ kind: k, job: '', q: s, sort: 'level', page: 1 })}`).catch(() => null)));
    const found = chars.flatMap(c => c?.rows.slice(0, 3) || []);
    if (found.length && mine === asked && active <= 0) {
      groups = [...groups, ['Characters', found.map(r => ({ href: `/rankings/${r.id}`, name: r.name, sub: `Lv. ${r.level} ${r.jobName || ''}`, icon: h`<span class="ic">☺</span>` }))]];
      draw();
    }
  };
  input.addEventListener('input', () => { clearTimeout(wait); wait = setTimeout(run, 150); });
  input.addEventListener('focus', () => { if (input.value) run(); });
  input.addEventListener('keydown', e => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); move(active + (e.key === 'ArrowDown' ? 1 : -1)); }
    else if (e.key === 'Escape') { open(false); }
    else if (e.key === 'Tab') open(false);
  });
  form.addEventListener('submit', e => {
    e.preventDefault();
    const hit = !box.hidden && options()[Math.max(0, active)];
    if (hit) { open(false); go(hit.getAttribute('href')); }
  });
  form.addEventListener('focusout', e => { if (!form.contains(e.relatedTarget)) open(false); });
  box.addEventListener('mousedown', e => e.preventDefault());
  box.addEventListener('click', e => { if (e.target.closest('a')) { open(false); input.blur(); } });
}

/* ---- router ---- */
const ROUTES = [
  ['', home], ['monsters', monsterList], ['monsters/#', monsterPage], ['items', q => itemList(q, false)], ['items/#', itemPage],
  ['equipment', q => itemList(q, true)], ['equipment/#', itemPage], ['maps', mapList], ['maps/#', mapPage], ['npcs', npcList], ['npcs/#', npcPage],
  ['quests', questList], ['quests/#', questPage], ['rankings', rankings], ['rankings/#', character],
];
let seq = 0, leave;

async function render(scroll = 0, focus = true) {
  const mine = ++seq, main = $('#main');
  const parts = location.pathname.split('/').filter(Boolean);
  const id = /^\d+$/.test(parts[1] || '') ? +parts[1] : null;
  const path = id === null ? parts.join('/') : [parts[0], '#', ...parts.slice(2)].join('/');
  const view = ROUTES.find(r => r[0] === path)?.[1];

  for (const a of document.querySelectorAll('#nav a')) a.setAttribute('aria-current', a.getAttribute('href') === `/${parts[0] || ''}` ? 'page' : 'false');
  $('#nav [aria-current=page]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  const slow = setTimeout(() => { main.innerHTML = h`<p class="loading" role="status">Loading…</p>`; }, 120);
  let page, error;
  try { page = view ? await view(Object.fromEntries(new URLSearchParams(location.search)), id) : null; }
  catch (e) { error = e; console.warn(e); }
  clearTimeout(slow);
  if (mine !== seq) return;

  leave?.();
  leave = null;
  main.onclick = main.onpointerover = main.onfocusin = null;
  if (error) {
    main.innerHTML = h`<div class="card state" role="alert"><h1>Something went wrong</h1><p>${error.message}</p><button type="button" class="btn" id="retry">Try again</button></div>`;
    $('#retry').onclick = () => render();
  } else if (!page) {
    main.innerHTML = h`<div class="card state"><h1>Not found</h1><p>There is nothing at this address.</p><a class="btn" href="/">Back to the library</a></div>`;
  } else {
    main.innerHTML = page.html;
    leave = page.after?.(main);
    for (const pin of main.querySelectorAll('.pin.on')) pin.closest('.map-scroll').scrollLeft = pin.offsetLeft - pin.closest('.map-scroll').clientWidth / 2;
  }
  document.title = page?.title ? `${page.title} · QuickStory Library` : 'QuickStory Library';
  if (focus) main.focus({ preventScroll: true });
  scrollTo(0, scroll);
}

function go(url) {
  history.replaceState({ y: scrollY }, '');
  history.pushState(null, '', url);
  render();
}

history.scrollRestoration = 'manual';
addEventListener('popstate', e => render(e.state?.y || 0));
addEventListener('pagehide', () => history.replaceState({ y: scrollY }, ''));

document.addEventListener('click', e => {
  const a = e.target.closest('a[href]');
  if (!a || e.defaultPrevented || e.button || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || a.target) return;
  const href = a.getAttribute('href');
  if (!href.startsWith('/')) return;
  e.preventDefault();
  go(href);
});
document.addEventListener('keydown', e => {
  if (e.key === '/' && !/^(INPUT|SELECT|TEXTAREA)$/.test(document.activeElement.tagName)) {
    e.preventDefault();
    $('#gq').focus();
  }
});
/* Missing sprites become a neutral box; small hero and tooltip sprites are doubled. */
document.addEventListener('error', e => {
  if (e.target.tagName === 'IMG' && !e.target.classList.contains('missing')) {
    e.target.classList.add('missing');
    e.target.src = 'data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==';
  }
}, true);
document.addEventListener('load', e => {
  const i = e.target;
  if (i.tagName === 'IMG' && i.closest('.art, .zoom') && !i.closest('.figure') && !i.classList.contains('missing')) {
    const box = i.closest('.zoom') ? 72 : 170;
    if (i.naturalWidth * 2 <= box && i.naturalHeight * 2 <= box) i.classList.add('x2');
  }
}, true);

$('#theme').onclick = () => {
  const t = document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark';
  document.documentElement.dataset.theme = t;
  try { localStorage.setItem('qs-theme', t); } catch {}
};
$('#nav').innerHTML = h`${[['Home', '/', ['item', 4001126]], ...SECTIONS].map(([name, href, icon]) => h`<a href="${href}">${img(...icon)}<span>${name}</span></a>`)}`;
searchBox($('#gsearch'));
render(history.state?.y || 0, false);
