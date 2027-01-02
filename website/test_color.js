// node website/test_color.js   the item name colour at each border of the client's rule
const src = require('fs').readFileSync(`${__dirname}/static/app.js`, 'utf8');
const cut = (from, to) => src.slice(src.indexOf(from), src.indexOf(to, src.indexOf(from)));
const nameColor = eval(`(() => {${cut('const LABELS', 'const FLAT')}${cut('function nameColor', 'const ui')}; return nameColor; })()`);
const base = { stats: { watk: 100, hp: 50 } };
const color = (add, more = {}, item = base, id = 1302000) => nameColor(id, item, { stats: { watk: 100 + add, hp: 50 }, ...more });
const same = (got, want) => { if (got !== want) throw new Error(`${got} instead of ${want}`); };
for (const [add, want] of [[-1, 'gray'], [0, ''], [5, ''], [6, 'blue'], [22, 'blue'], [23, 'violet'], [39, 'violet'], [40, 'yellow']]) same(color(add), want);
same(color(5, { scrolled: 1 }), 'orange');
same(color(-1, { scrolled: 1 }), 'gray');
same(color(5, { stats: { watk: 105, hp: 59 } }), '');
same(color(5, { stats: { watk: 105, hp: 60 } }), 'blue');
same(color(0, { stats: { watk: 100, hp: 50, hands: 50 } }), '');
same(color(50, {}, { ...base, cash: true }), '');
same(color(50, {}, base, 1902000), '');
console.log('ok');
