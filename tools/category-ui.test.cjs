const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const src = fs.readFileSync('public/app.js', 'utf8');
const start = src.indexOf('function menuPage() {');
const end = src.indexOf('\nfunction inventoryStatusLabels(', start);
assert.ok(start >= 0 && end > start);
const context = {
  productCategories: [{name:'Cà phê'}, {name:'Món mới'}],
  products: [{id:1,name:'Cà phê sữa',category:'Cà phê',price:1,sold:0}, {id:2,name:'Món thử',category:'Món mới',price:2,sold:0}],
  menuCategoryFilter: 'Món mới', pageHead: (...args) => args[3], icon: () => '',
  escapeHtml: x => String(x), money: x => String(x), hasSizes: () => false,
};
const render = vm.runInNewContext(`(${src.slice(start,end)})`, context);
test('menu has category manager and filters by a dynamic category', () => {
  const html = render();
  assert.match(html, /Quản lý danh mục/);
  assert.match(html, /Món thử/);
  assert.doesNotMatch(html, /Cà phê sữa/);
  assert.match(html, /value="Món mới" selected/);
});
