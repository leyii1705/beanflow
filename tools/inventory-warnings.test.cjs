const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const src=fs.readFileSync('public/app.js','utf8');
const start=src.indexOf('function inventoryStatusLabels('), end=src.indexOf('\nfunction inventoryPage()',start);
assert.ok(start>=0 && end>start);
const status=vm.runInNewContext(`(${src.slice(start,end)})`);
test('shows simultaneous stock and expiry warnings',()=>{
 const result=status({warning:{storageStatus:'LOW',barStatus:'EMPTY',expiryStatus:'EXPIRED'}});
 assert.match(result,/Kho sắp hết/); assert.match(result,/Pha chế hết nguyên liệu/); assert.match(result,/Hạn gần nhất đã qua/); assert.doesNotMatch(result,/Ổn định/);
});
test('distinguishes zero stock, unknown quantities and missing expiry',()=>{
 const result=status({warning:{storageStatus:'EMPTY',barStatus:'UNKNOWN_QUANTITY',expiryStatus:'UNKNOWN'}});
 assert.match(result,/Hết kho/); assert.match(result,/Chưa thiết lập tồn pha chế/); assert.match(result,/Chưa có hạn sử dụng/);
});
test('only shows stable when there are no warnings',()=>{
 assert.match(status({warning:{storageStatus:'OK',barStatus:'OK',expiryStatus:'OK'}}),/Ổn định/);
 assert.match(status({warning:{storageStatus:'OK',barStatus:'OK',expiryStatus:'TODAY'}}),/Hạn gần nhất hôm nay/);
 assert.match(status({warning:{storageStatus:'OK',barStatus:'OK',expiryStatus:'SOON'}}),/Hạn gần nhất trong 7 ngày/);
});
test('packaging does not need an expiry date but still reports stock shortages',()=>{
 for (const code of ['SUP-CUP-S','SUP-CUP-M','SUP-CUP-L','SUP-STRAW','SUP-SPOON','SUP-BAG','SUP-CAKE-BOX']) {
  const ok=status({code,warning:{storageStatus:'OK',barStatus:'OK',expiryStatus:'UNKNOWN'}});
  assert.match(ok,/Ổn định/); assert.doesNotMatch(ok,/Chưa có hạn sử dụng/);
  const empty=status({code,warning:{storageStatus:'EMPTY',barStatus:'EMPTY',expiryStatus:'UNKNOWN'}});
  assert.match(empty,/Hết kho/); assert.match(empty,/Pha chế hết nguyên liệu/); assert.doesNotMatch(empty,/Chưa có hạn sử dụng/);
 }
});
