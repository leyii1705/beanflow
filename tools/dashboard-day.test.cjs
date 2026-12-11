const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const source = fs.readFileSync('public/app.js', 'utf8');
const block = source.slice(source.indexOf('  // Ngày xác nhận QR/thu tiền'), source.indexOf('  return `', source.indexOf('  // Ngày xác nhận QR/thu tiền')));
function summary(orders) {
  return vm.runInNewContext(`(function(){${block}\nreturn {totalToday, completedToday, preparingToday, recorded: recordedToday.length, legacy: legacyToday.length, completedStop, preparingStop}})()`, {st:{from:'2026-11-24'},orders,Intl,Date});
}
function order({status='COMPLETED',paid=false,paidAt=null,qrAt=null,created='2026-11-24T12:00:00'}) {
  const o=[]; o[7]=status; o[9]=paid; o[11]=paidAt; o[15]=created; o[16]=qrAt; return o;
}
test('counts today by confirmation or payment and excludes yesterday', () => {
  const s=summary([
    order({paid:true,paidAt:'2026-11-24T09:00:00',created:'2026-11-23T23:00:00'}),
    order({status:'PREPARING',qrAt:'2026-11-24T00:01:00',created:'2026-11-23T23:59:00'}),
    order({paid:true,paidAt:'2026-11-23T23:59:00'}),
    order({status:'CANCELLED'}),
    order({status:'PENDING',created:'2026-11-23T23:59:00'})
  ]);
  assert.equal(s.totalToday,3); assert.equal(s.recorded,2); assert.equal(s.completedToday,1); assert.equal(s.preparingToday,1); assert.equal(s.legacy,1);
  assert.ok(Math.abs(s.completedStop-100/3)<0.001); assert.ok(Math.abs(s.preparingStop-200/3)<0.001);
});
test('empty day has zero counts and safe chart stops', () => {
  const s=summary([]); assert.equal(s.totalToday,0); assert.equal(s.completedStop,0); assert.equal(s.preparingStop,0);
});
