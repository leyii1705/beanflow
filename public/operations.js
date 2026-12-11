/* BeanFlow operational UI. All data comes from authenticated backend APIs. */
const $ = id => document.getElementById(id);
const txt = v => String(v ?? '');
const escapeHtml = s => txt(s).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const embeddedMode = new URLSearchParams(location.search).get('embedded') === '1';
const requestedTab = new URLSearchParams(location.search).get('tab') || 'recipes';
// Server-side session cookie (HttpOnly); no credential is stored in the browser. auth only marks 'signed in'.
let auth = '';
const csrfHeaders = {'X-BeanFlow-Request':'1'};
function sendEmbeddedHeight(){
  if (!embeddedMode) return;
  const root = document.querySelector('.ops');
  if (!root) return;
  parent.postMessage({type:'beanflow-operations-height',height:Math.ceil(root.getBoundingClientRect().height)}, location.origin);
}
function activateOperationsTab(tab){
  const chosen = document.getElementById(tab) ? tab : 'recipes';
  document.querySelectorAll('#nav button, .ops section').forEach(x=>x.classList.remove('active'));
  document.querySelector(`#nav button[data-page="${chosen}"]`)?.classList.add('active');
  document.getElementById(chosen).classList.add('active');
  refresh();
  sendEmbeddedHeight();
}

function notify(message,error=false){const el=$('alert');el.style.display='block';el.className=error?'error':'';el.textContent=message;sendEmbeddedHeight();}
function confirmOperations(title, message, {destructive = false} = {}) {
  return new Promise(resolve => {
    const overlay = document.createElement('div');
    overlay.className = 'beanflow-confirm-overlay';
    overlay.innerHTML = `<div class="beanflow-confirm-card" role="alertdialog" aria-modal="true" aria-labelledby="ops-confirm-title" aria-describedby="ops-confirm-desc">
      <div class="beanflow-confirm-symbol" aria-hidden="true">${destructive ? '!' : '✓'}</div>
      <h2 id="ops-confirm-title"></h2><p id="ops-confirm-desc"></p>
      <div class="beanflow-confirm-actions"><button type="button" data-cancel>Hủy</button><button type="button" data-ok>Xác nhận</button></div></div>`;
    overlay.querySelector('#ops-confirm-title').textContent=title;
    overlay.querySelector('#ops-confirm-desc').textContent=message;
    let done=false;
    const finish=v=>{if(done)return;done=true;document.removeEventListener('keydown',onKey,true);overlay.remove();resolve(v)};
    const onKey=e=>{if(e.key==='Escape'){e.preventDefault();finish(null)}};
    overlay.querySelector('[data-cancel]').onclick=()=>finish(null);
    overlay.querySelector('[data-ok]').onclick=()=>finish(true);
    overlay.onclick=e=>{if(e.target===overlay)finish(null)};
    document.body.appendChild(overlay);
    document.addEventListener('keydown',onKey,true);
    overlay.querySelector('[data-cancel]').focus();
  });
}
const writeLabel = path => path.includes('recipes') ? 'công thức' : 'dữ liệu';
async function api(path,method='GET',body){if(method !== 'GET'){const action=method==='DELETE'?'xóa':method==='PUT'||method==='PATCH'?'sửa':'thêm/cập nhật';const ok=await confirmOperations('Xác nhận '+action+' '+writeLabel(path),'Bạn có muốn thực hiện thay đổi này không? Nhấn Hủy để giữ nguyên dữ liệu.');if(!ok){const err=new Error('Đã hủy thao tác');err.cancelled=true;throw err}}const res=await fetch(path,{method,headers:{...csrfHeaders,...(body?{'Content-Type':'application/json'}:{})},body:body?JSON.stringify(body):undefined});const type=res.headers.get('content-type')||'';const data=type.includes('json')?await res.json():await res.text();if(!res.ok)throw Error(data.message|| (res.status===401?'Tên đăng nhập hoặc mật khẩu không đúng.':res.status===403?'Tài khoản không có quyền thực hiện thao tác này.':`HTTP ${res.status}`));return data;}
async function safe(action,success='Đã cập nhật từ máy chủ.'){try{await action();notify(success)}catch(e){if(!e.cancelled)notify(e.message,true)}}
async function login(){try{const res=await fetch('/api/auth/login',{method:'POST',cache:'no-store',headers:{...csrfHeaders,'Content-Type':'application/json'},body:JSON.stringify({username:$('username').value.trim(),password:$('password').value})});if(!res.ok){const d=await res.json().catch(()=>({}));throw Error(d.message||'Tên đăng nhập hoặc mật khẩu không đúng.')}auth='session';$('password').value='';notify('Đã kết nối máy chủ!');await refresh()}catch(e){auth='';notify('Đăng nhập thất bại: '+e.message,true)}}
function logout(){auth='';fetch('/api/auth/logout',{method:'POST',headers:csrfHeaders,cache:'no-store'}).catch(()=>{});notify('Đã đăng xuất.')}
function rows(id,values,render,colspan=8){$(id).innerHTML=values.length?values.map(render).join(''):`<tr><td colspan="${colspan}">Chưa có dữ liệu</td></tr>`}

/* ---------------- Công thức pha chế ---------------- */
const SIZE_ORDER = ['S','M','L'];
const STATUS_LABEL = {OK:'Đã thiết lập', MISSING:'Chưa thiết lập công thức', INVALID:'Công thức không hợp lệ'};
const STATUS_CLASS = {OK:'ok', MISSING:'missing', INVALID:'warn'};
let recipeState = {products:[], ingredients:[], recipes:[], coverage:[]};
let selectedProductId = null;
let recipeCanEdit = false;
const qty = v => v == null ? 'Chưa xác nhận định lượng' : Number(v).toLocaleString('vi-VN',{maximumFractionDigits:3});
const money = v => Number(v || 0).toLocaleString('vi-VN') + '₫';
const sizeName = (size, volume) => size === 'DEFAULT' ? 'Công thức chung' : 'Size ' + size + (volume ? ` (${volume}ml)` : '');
const recipeById = id => recipeState.recipes.find(r => r.id === id);
const ingredientById = id => recipeState.ingredients.find(i => Number(i.id) === Number(id));
// Đơn vị đo cho phép: đơn vị kho, hoặc cùng nhóm khối lượng/thể tích (máy chủ quy đổi khi trừ kho).
const norm = u => txt(u).trim().toLowerCase().normalize('NFD').replace(/\p{M}/gu,'').replace(/đ/g,'d');
const unitsFor = ing => {
  if (!ing) return [];
  if (ing.requiredRecipeUnit) return [ing.requiredRecipeUnit];
  const u = norm(ing.unit);
  const extra = ['mg','g','gam','kg'].includes(u) ? ['g','kg','mg'] : ['ml','l','lit','hop (1 lit)'].includes(u) ? ['ml','lít'] : [];
  return [...new Set([ing.unit, ...extra.filter(x => norm(x) !== u), ...(ing.unitsPerPackage && ing.packageUnit ? [ing.packageUnit] : []), ...(ing.requiredRecipeUnit ? [ing.requiredRecipeUnit] : [])])];
};

async function loadRecipes(){
  const [products, recipes, ingredients, coverage, user] = await Promise.all([
    api('/api/products'),
    api('/api/v1/recipes'),
    api('/api/inventory').catch(() => null),
    api('/api/v1/recipes/coverage'),
    api('/api/auth/me'),
  ]);
  recipeCanEdit = user.role === 'MANAGER';
  const visibleCoverage = coverage.filter(c => c.sized);
  recipeState = {products, recipes, ingredients: ingredients || [], coverage: visibleCoverage};
  if (!ingredients) notify('Tài khoản hiện tại không xem được danh sách nguyên liệu, nên chỉ xem được công thức.', true);
  if (!visibleCoverage.some(c => c.productId === selectedProductId)) selectedProductId = visibleCoverage[0]?.productId ?? null;
  renderEditors();
}

function renderCoverage(){
  rows('coverageRows', recipeState.coverage, c => {
    const chips = c.sizes.map(s => `<button type="button" class="chip ${STATUS_CLASS[s.status]}" data-pick-product="${Number(c.productId)}" title="${escapeHtml(s.problems.join('; '))}">${escapeHtml(sizeName(s.size, s.volumeMl))} · ${STATUS_LABEL[s.status]}</button>`).join('');
    const issues = c.sizes.filter(s => s.status === 'INVALID').map(s => `<small class="recipe-issue" style="display:block">${escapeHtml(sizeName(s.size, s.volumeMl))}: ${escapeHtml(s.problems.join('; '))}</small>`).join('');
    return `<tr><td><b>${escapeHtml(c.name)}</b></td><td>${escapeHtml(c.category)}</td><td>${chips}${issues}</td></tr>`;
  }, 3);
}

function ingredientOptions(selectedId){
  return '<option value="">-- Chọn nguyên liệu --</option>' + recipeState.ingredients
    .filter(i => i.active !== false)
    .map(i => `<option value="${Number(i.id)}" ${Number(selectedId) === Number(i.id) ? 'selected' : ''}>${escapeHtml(i.name)}</option>`).join('');
}
function unitOptions(ingredientId, unit){
  const units = unitsFor(ingredientById(ingredientId));
  if (unit && !units.some(u => norm(u) === norm(unit))) units.push(unit); // giữ đơn vị cũ để thấy lỗi
  return units.map(u => `<option value="${escapeHtml(u)}" ${norm(u) === norm(unit || units[0]) ? 'selected' : ''}>${escapeHtml(u)}</option>`).join('') || '<option value="">—</option>';
}
function lineRow(item = {}){
  const id = item.ingredient?.id ?? item.ingredientId ?? '';
  return `<tr><td><select data-line-ingredient>${ingredientOptions(id)}</select></td>
    <td><input data-line-quantity type="number" min="0.001" step="0.001" value="${escapeHtml(item.quantity ?? '')}" placeholder="VD 25"></td>
    <td><select data-line-unit>${unitOptions(id, item.unit)}</select></td>
    <td><button type="button" data-remove-line aria-label="Xóa nguyên liệu">Xóa</button></td></tr>`;
}

function renderEditors(){
  const select = $('recipeProduct');
  select.innerHTML = recipeState.coverage.map(c => `<option value="${Number(c.productId)}" ${c.productId === selectedProductId ? 'selected' : ''}>${escapeHtml(c.name)} — ${escapeHtml(c.category)}</option>`).join('');
  const c = recipeState.coverage.find(x => x.productId === selectedProductId);
  if (!c) { $('recipeReference').innerHTML = ''; $('recipeEditors').innerHTML = '<p>Chưa có món đang bán.</p>'; sendEmbeddedHeight(); return; }
  const ref = c.referenceRecipeId ? recipeById(c.referenceRecipeId) : null;
  $('recipeEditors').innerHTML = c.sizes.map(s => {
    const recipe = s.recipeId ? recipeById(s.recipeId) : null;
    return `<div class="recipe-size-card" data-size="${escapeHtml(s.size)}">
      <h4><span>${escapeHtml(sizeName(s.size, s.volumeMl))} · ${money(s.price)}</span><span class="chip ${STATUS_CLASS[s.status]}">${STATUS_LABEL[s.status]}</span></h4>
      ${recipe?.proposalNote ? `<p class="recipe-proposal">${escapeHtml(recipe.proposalNote)}</p>` : ''}
      ${s.problems.length ? `<div class="problems">${s.problems.map(escapeHtml).join('<br>')}</div>` : ''}
      <table class="recipe-lines"><thead><tr><th>Nguyên liệu</th><th>Định lượng / 1 ly</th><th>Đơn vị</th><th></th></tr></thead>
      <tbody data-lines>${(recipe?.items?.length ? recipe.items : [{}]).map(lineRow).join('')}</tbody></table>
      <div class="row"><button type="button" data-add-line>+ Thêm nguyên liệu</button><button type="button" class="action" data-save-size>Lưu ${escapeHtml(sizeName(s.size, s.volumeMl))}</button></div>
    </div>`;
  }).join('');
  if (!recipeCanEdit) $('recipeEditors').querySelectorAll('input, select, button').forEach(el => { el.disabled = true; });
  sendEmbeddedHeight();
}

function collectLines(card){
  return [...card.querySelectorAll('[data-lines] tr')].map(tr => ({
    ingredientId: Number(tr.querySelector('[data-line-ingredient]').value),
    quantity: Number(tr.querySelector('[data-line-quantity]').value),
    unit: tr.querySelector('[data-line-unit]').value,
  })).filter(l => l.ingredientId || l.quantity);
}

$('recipeProduct').addEventListener('change', () => { selectedProductId = Number($('recipeProduct').value); renderEditors(); });
$('recipeEditors').addEventListener('change', e => {
  const select = e.target.closest('[data-line-ingredient]');
  if (select) select.closest('tr').querySelector('[data-line-unit]').innerHTML = unitOptions(select.value);
});
$('recipeEditors').addEventListener('click', e => {
  const card = e.target.closest('.recipe-size-card');
  if (!card) return;
  const tbody = card.querySelector('[data-lines]');
  if (e.target.closest('[data-add-line]')) { tbody.insertAdjacentHTML('beforeend', lineRow()); sendEmbeddedHeight(); return; }
  if (e.target.closest('[data-remove-line]')) { e.target.closest('tr').remove(); if (!tbody.children.length) tbody.innerHTML = lineRow(); sendEmbeddedHeight(); return; }
  const useRef = e.target.closest('[data-use-reference]');
  if (useRef) {
    // Chỉ điền sẵn vào form để quản lý chỉnh định lượng cho đúng size; chưa lưu gì vào hệ thống.
    tbody.innerHTML = (recipeById(Number(useRef.dataset.useReference))?.items || [{}]).map(lineRow).join('');
    notify('Đã điền công thức chung làm mẫu. Hãy chỉnh định lượng cho đúng size rồi bấm Lưu (chưa lưu).');
    return;
  }
  if (e.target.closest('[data-save-size]')) {
    const items = collectLines(card);
    if (!items.length) return notify('Công thức cần ít nhất một nguyên liệu.', true);
    if (items.some(i => !i.ingredientId || !(i.quantity > 0) || !i.unit)) return notify('Mỗi dòng cần chọn nguyên liệu, nhập định lượng lớn hơn 0 và đơn vị đo.', true);
    if (new Set(items.map(i => i.ingredientId)).size !== items.length) return notify('Một nguyên liệu chỉ được nhập một lần trong công thức.', true);
    const productId = selectedProductId, sizeLabel = card.dataset.size;
    safe(async () => { await api('/api/v1/recipes', 'POST', {productId, sizeLabel, items}); await loadRecipes(); }, 'Đã lưu công thức. Áp dụng ngay cho đơn hàng mới.');
  }
});
document.addEventListener('click', e => {
  const pick = e.target.closest('[data-pick-product]');
  if (pick) { selectedProductId = Number(pick.dataset.pickProduct); renderEditors(); $('recipeEditors').scrollIntoView({behavior:'smooth', block:'start'}); }
});

async function refresh(){if(!auth)return;const page=document.querySelector('#nav button.active')?.dataset.page;const methods={recipes:loadRecipes};if(methods[page])try{await methods[page]()}catch(e){notify(e.message,true)}}
$('nav').addEventListener('click',e=>{if(e.target.tagName!=='BUTTON')return;activateOperationsTab(e.target.dataset.page)});
function initOperations(){
if (embeddedMode) {
  document.body.classList.add('embedded-operations');
  // Khi dùng trong trang chính, sử dụng cùng thông tin đăng nhập hiện tại.
  if (!auth) notify('Vui lòng đăng nhập ở giao diện BeanFlow chính trước.', true);
  activateOperationsTab(requestedTab);
  if (typeof ResizeObserver !== 'undefined') new ResizeObserver(sendEmbeddedHeight).observe(document.querySelector('.ops'));
  window.addEventListener('load', sendEmbeddedHeight);
} else if (auth) refresh();
}
// Reuse the server-side session cookie of the main BeanFlow page (same origin).
fetch('/api/auth/me',{cache:'no-store'}).then(r=>{auth=r.ok?'session':''}).catch(()=>{auth=''}).finally(initOperations);
