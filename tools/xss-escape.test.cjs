// Harmless-payload XSS regression test: runs the REAL render functions of public/app.js in an isolated vm.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const src = fs.readFileSync('public/app.js', 'utf8').replace(/\r\n/g, '\n');
const grab = (name) => { const s = src.indexOf(`function ${name}(`); assert.ok(s >= 0, name); const e = src.indexOf('\n}\n', s) + 2; return src.slice(s, e); };
const escLine = src.split('\n').find((l) => l.startsWith('const escapeHtml'));
const PAYLOAD = '"><img src=x onerror=alert(1)><script>alert(2)</script>\'';
const ctx = { cart: [], orderType: 'TAKEAWAY', money: String, icon: () => '', hasSizes: () => false, sizeText: () => '', volumeOf: () => 0,
  employees: [], selectedPaymentMethod: null, checkoutKey: null, DEFAULT_SIZE_VOLUMES: {S:350,M:500,L:700} };
vm.createContext(ctx);
vm.runInContext(`${escLine}\n${grab('menuCard')}\n${grab('cartPanel')}\n${grab('employeeCard')}`, ctx);
const noRaw = (html) => { assert.ok(!/<img src=x/i.test(html) && !/<script/i.test(html), html.slice(0, 300)); assert.ok(!/<[^>]*[s"']onerror=alert/i.test(html), 'attribute breakout'); assert.ok(html.includes('&lt;img')); };
test('menu card escapes product name, category and image URL', () => {
  noRaw(ctx.menuCard({ id: 1, name: PAYLOAD, category: PAYLOAD, imageUrl: PAYLOAD, short: PAYLOAD, price: 1, sizePrices: {} }));
});
test('cart escapes item name and key', () => {
  ctx.cart = [{ name: PAYLOAD, key: PAYLOAD, qty: 1, price: 1 }];
  noRaw(ctx.cartPanel());
});
test('employee card escapes name, initials, username and role', () => {
  noRaw(ctx.employeeCard([PAYLOAD, PAYLOAD, PAYLOAD, PAYLOAD, PAYLOAD, 1]));
});
test('Vietnamese text is preserved', () => {
  assert.match(ctx.menuCard({ id: 1, name: 'Cà phê sữa đá', category: 'Cà phê', price: 1, sizePrices: {} }), /Cà phê sữa đá/);
});
