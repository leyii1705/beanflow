const icon = (name) =>
  `<svg aria-hidden="true"><use href="#i-${name}"></use></svg>`
const money = (value) => new Intl.NumberFormat("vi-VN").format(value) + "₫"
const escapeHtml = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c])
const costScope = (st) => st?.costCoverage ? ` (${st.costCoverage.completeOrderCount}/${st.costCoverage.totalOrderCount} đơn đủ dữ liệu)` : ""
const costWarning = (st) => st?.costCoverage?.missingOrderCount ? `Còn ${st.costCoverage.missingOrderCount} đơn chưa đủ giá vốn (ID: ${(st.costCoverage.missingOrderIds || []).join(", ")}); chỉ tính nhóm đủ dữ liệu.` : ""

// Không dùng dữ liệu giả: mọi dữ liệu được tải từ PostgreSQL qua API sau khi đăng nhập.
let loggedInRole = ""
let products = []
let productCategories = []
// Món nước bán theo size S/M/L (giống quy tắc máy chủ); bánh/đồ ăn không phân size.
const FOOD_CATEGORIES = ["bánh ngọt", "bánh", "đồ ăn", "đồ ăn vặt"]
const isDrinkCategory = (category) => {
  if (!category) return false
  const found = productCategories.find(c => c.name === category)
  return found ? found.kind === "DRINK" : !FOOD_CATEGORIES.includes(String(category).trim().toLowerCase())
}
const defaultSizePrices = (price) => ({ S: Number(price) || 0, M: (Number(price) || 0) + 5000, L: (Number(price) || 0) + 10000 })
const hasSizes = (p) => Boolean(p?.sizePrices && Object.keys(p.sizePrices).length)
products = products.map((p) => (isDrinkCategory(p.category) && !hasSizes(p) ? { ...p, sizePrices: defaultSizePrices(p.price) } : p))
const DEFAULT_SIZE_VOLUMES = { S: 350, M: 500, L: 700 }
const volumeOf = (p, size) => Number(p?.sizeVolumes?.[size]) || null
// "M (500ml)" – hiển thị size kèm dung tích ở mọi nơi.
const sizeText = (size, volume) => (size ? `${size}${volume ? ` (${volume}ml)` : ""}` : "")
const sizePriceText = (p) => ["S", "M", "L"].filter((s) => p.sizePrices?.[s] !== undefined && p.sizePrices?.[s] !== null).map((s) => `${sizeText(s, volumeOf(p, s))} ${money(Number(p.sizePrices[s]))}`).join(" · ")
const qtyText = (v) => v == null ? "Chưa thiết lập" : Number(v).toLocaleString("vi-VN", { maximumFractionDigits: 3 })
const pct = (cur, prev) => {
  const c = Number(cur || 0), p = Number(prev || 0)
  if (!p) return c ? "Mới" : "0%"
  const v = ((c - p) / p) * 100
  return `${v >= 0 ? "+" : ""}${v.toLocaleString("vi-VN", { maximumFractionDigits: 1 })}%`
}
const ORDER_STATUS_LABEL = { PENDING: "Chờ pha chế", PREPARING: "Đang pha chế", COMPLETED: "Hoàn thành", CANCELLED: "Đã hủy đơn hàng" }
// Đơn cũ (trước nâng cấp) chưa thanh toán hoặc đã hủy: chỉ hiển thị, không đổi trạng thái.
const recipeKey = (productId, size) => `${productId}|${size || "DEFAULT"}`
const RECIPE_BLOCK_LABEL = { MISSING: "Chưa thiết lập công thức", INVALID: "Công thức chưa hợp lệ" }
// Chỉ chặn khi đã tải được tình trạng công thức; máy chủ vẫn kiểm tra lại khi thanh toán.
const recipeBlock = (productId, size) => {
  const st = recipeStatus[recipeKey(productId, size)]
  return st && st !== "OK" ? RECIPE_BLOCK_LABEL[st] || "Chưa thiết lập công thức" : null
}
const isLegacyOrder = (o) => ((!o[9] && !o[13]) && !(o[7] === "COMPLETED" && o[14] === "CONFIRMED_INTERNAL")) || o[7] === "CANCELLED"
const orderStatusLabel = (status, paid, internalConfirmed, qrStatus) => (qrStatus === "CANCELLED" || qrStatus === "EXPIRED") ? "Đã hủy thanh toán" : ORDER_STATUS_LABEL[status] || status

let orders = []
let inventory = []
let employees = []
let dashboardStats = null
let reportStats = null
let reportPeriod = "day"
let reportDate = ""
let aiMessages = []
let aiStatus = null
let barArea = null
let aiBusy = false
let checkoutKey = null
// Tình trạng công thức theo món + size (từ /api/v1/recipes/coverage): OK | MISSING | INVALID
let recipeStatus = {}

let currentPage = "dashboard"
let cart = []
let menuFilter = "Tất cả"
let menuCategoryFilter = "ALL"
let orderStatusFilter = "ALL"
let employeeRoleFilter = "ALL"
let activeSettingsTab = "store"
let orderType = "TAKEAWAY"
let selectedPaymentMethod = null
const usesBackend = ["http:", "https:"].includes(window.location.protocol)
// Always require an explicit sign-in when the app is opened. Login creates a server-side session
// (HttpOnly cookie); no password or credential token is kept in JavaScript or browser storage.
sessionStorage.removeItem("beanflow_auth")
sessionStorage.removeItem("beanflow-auth")
const CSRF_HEADER = { "X-BeanFlow-Request": "1" }
let apiAuth = "" // truthy only while this page is signed in

const content = document.querySelector("#appContent")
const modal = document.querySelector("#modalWrap")
const modalContent = document.querySelector("#modalContent")
const toast = document.querySelector("#toast")

function pageHead(eyebrow, title, subtitle, action = "") {
  return `<div class="page-head"><div>${eyebrow ? `<p class="eyebrow">${eyebrow}</p>` : ""}<h1>${title}</h1>${subtitle ? `<p class="subtitle">${subtitle}</p>` : ""}</div>${action}</div>`
}

function chartPaths(series) {
  const values = (series || []).map((p) => Number(p.revenue) || 0)
  if (!values.length) return { line: "", area: "", max: 0, peak: null }
  const max = Math.max(...values)
  const step = values.length > 1 ? 700 / (values.length - 1) : 700
  const pts = values.map((v, i) => [Math.round(i * step), Math.round(170 - (max ? (v / max) * 150 : 0))])
  const line = pts.map(([x, y], i) => `${i ? "L" : "M"}${x} ${y}`).join(" ")
  const peakIndex = values.indexOf(max)
  return { line, area: `${line} L700 180 L0 180Z`, max, peak: max ? { x: pts[peakIndex][0], y: pts[peakIndex][1], label: series[peakIndex].label } : null }
}

function dashboardPage() {
  const st = dashboardStats
  const today = new Date().toLocaleDateString("vi-VN", { timeZone: "Asia/Ho_Chi_Minh", day: "2-digit", month: "2-digit", year: "numeric" })
  const cur = st?.current || { revenue: 0, orderCount: 0, itemsSold: 0, averageOrderValue: 0 }
  const recorded = st?.recorded || {amount: 0, orderCount: 0, realRevenue: 0, internalQrAmount: 0}
  const prev = st?.previousRecorded || {}
  const paths = chartPaths(st?.recordedSeries)
  const labels = (st?.recordedSeries || []).filter((_, i) => i % 3 === 0).map((p) => `<span>${escapeHtml(p.label)}</span>`).join("")
  // Ngày xác nhận QR/thu tiền trùng với kỳ ghi nhận doanh thu; đơn chưa ghi nhận dùng ngày tạo.
  const todayKey = st?.from || new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh", year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date())
  const recordedToday = orders.filter((o) => o[7] !== "CANCELLED" && (o[9] || o[16]) && String(o[11] || o[16] || "").slice(0, 10) === todayKey)
  const legacyToday = orders.filter((o) => (o[7] === "CANCELLED" || (!o[9] && !o[16])) && String(o[15] || "").slice(0, 10) === todayKey)
  const completedToday = recordedToday.filter((o) => o[7] === "COMPLETED").length
  const preparingToday = recordedToday.filter((o) => ["PENDING", "PREPARING"].includes(o[7])).length
  const totalToday = recordedToday.length + legacyToday.length
  const completedStop = totalToday ? completedToday / totalToday * 100 : 0
  const preparingStop = totalToday ? (completedToday + preparingToday) / totalToday * 100 : 0
  return `
    ${pageHead("TỔNG QUAN HÔM NAY", "Bảng điều khiển", "Theo dõi tình hình vận hành và kinh doanh của cửa hàng.", `<button class="date-picker">Hôm nay, ${today}</button>`)}
    <div class="stats dashboard-stats">
      <article class="stat-card dark"><div class="stat-top"><span class="stat-icon">${icon("chart")}</span><span class="trend">${st ? pct(recorded.amount, prev.amount) : "—"}</span></div><h3>${money(Number(recorded.amount))}</h3><p>Giá trị bán hàng ghi nhận</p><i class="stat-art"></i></article>
      <article class="stat-card"><div class="stat-top"><span class="stat-icon">${icon("receipt")}</span><span class="trend">${st ? pct(recorded.orderCount, prev.orderCount) : "—"}</span></div><h3>${recorded.orderCount}</h3><p>Số đơn hàng đã ghi nhận</p></article>
      <article class="stat-card"><div class="stat-top"><span class="stat-icon">${icon("coffee")}</span></div><h3>${money(recorded.orderCount ? Number(recorded.amount)/recorded.orderCount : 0)}</h3><p>Giá trị đơn ghi nhận trung bình</p></article>
    </div>
    <div class="dashboard-grid">
      <article class="card">
        <div class="card-head"><div><h2>Giá trị bán hàng ghi nhận</h2><p>Theo thời điểm xác nhận (Asia/Ho_Chi_Minh)</p></div><button data-page-link="reports">Xem báo cáo ${icon("arrow")}</button></div>
        <div class="revenue-chart">
          <div class="chart-area">
            ${paths.max ? `<svg viewBox="0 0 700 180" preserveAspectRatio="none">
              <defs><linearGradient id="areaFill" x1="0" x2="0" y1="0" y2="1"><stop offset="0" stop-color="#39725c" stop-opacity=".25"/><stop offset="1" stop-color="#39725c" stop-opacity="0"/></linearGradient></defs>
              <path class="area" d="${paths.area}"/><path class="line" d="${paths.line}"/>
              <circle class="dot" cx="${paths.peak.x}" cy="${paths.peak.y}" r="4"/>
            </svg><span class="chart-tip">${escapeHtml(paths.peak.label)} • ${money(paths.max)}</span>` : `<div class="empty-state">Chưa có đơn thanh toán trong hôm nay.</div>`}
          </div>
          <div class="chart-labels">${labels}</div>
        </div>
      </article>
      <div class="side-stack">
        <article class="card">
          <div class="card-head"><div><h2>Trạng thái đơn</h2><p>${totalToday} đơn hôm nay</p></div><button data-page-link="orders">Chi tiết</button></div>
          <div class="order-summary"><div class="donut" style="background:${totalToday ? `conic-gradient(var(--green) 0 ${completedStop}%, var(--orange) ${completedStop}% ${preparingStop}%, #e4ded2 ${preparingStop}% 100%)` : "#e4ded2"}"><span><b>${recordedToday.length}</b><small>Đơn đã ghi nhận</small></span></div><div class="legend"><div><i></i><span>Hoàn thành</span><b>${completedToday}</b></div><div><i></i><span>Chờ / đang pha chế</span><b>${preparingToday}</b></div><div><i></i><span>Chưa thanh toán / đã hủy</span><b>${legacyToday.length}</b></div></div></div>
        </article>
      </div>
      <article class="card top-products">
        <div class="card-head"><div><h2>Món bán chạy</h2><p>Xếp hạng theo đơn ghi nhận hôm nay</p></div><button data-page-link="menu">Xem thực đơn ${icon("arrow")}</button></div>
        <div class="product-list">${(st?.topProducts || []).slice(0, 4).map((p) => `<div class="product-row"><span class="product-thumb">${escapeHtml(p.productName.charAt(0))}</span><span><b>${escapeHtml(p.productName)}</b><small>${p.quantity} món đã bán</small></span><b>${money(Number(p.revenue))}</b></div>`).join("") || `<div class="empty-state">Chưa có món nào được bán hôm nay.</div>`}</div>
      </article>
    </div>`
}

function posPage() {
  const categories = ["Tất cả", ...productCategories.map(c => c.name)]
  const shown =
    menuFilter === "Tất cả"
      ? products
      : products.filter((p) => p.category === menuFilter)
  return `
    <div class="menu-layout">
      <div><div class="toolbar"><label class="search-box">${icon("search")}<input id="productSearch" placeholder="Tìm kiếm món..." /></label></div>
      <div class="tabs">${categories.map((c) => `<button class="tab ${c === menuFilter ? "active" : ""}" data-filter="${escapeHtml(c)}">${escapeHtml(c)}</button>`).join("")}</div>
      <div class="menu-grid" id="menuGrid">${shown.map(menuCard).join("")}</div></div>
      ${cartPanel()}
    </div>`
}

function menuCard(p) {
  return `<article class="menu-card" data-add="${p.id}"><div class="menu-visual">${p.imageUrl ? `<img src="${escapeHtml(p.imageUrl)}" alt="${escapeHtml(p.name)}" onerror="this.hidden=true" />` : escapeHtml(p.short)}</div><div class="menu-info"><b>${escapeHtml(p.name)}</b><small>${escapeHtml(p.category)}${hasSizes(p) ? ` • ${["S", "M", "L"].filter((z) => p.sizePrices?.[z] != null).map((z) => sizeText(z, volumeOf(p, z))).join(" / ")}` : ""}</small><div class="menu-price"><span>${money(p.sizePrices && Object.keys(p.sizePrices).length ? Math.min(...Object.values(p.sizePrices).map(Number)) : p.price)}${p.sizePrices && Object.keys(p.sizePrices).length ? "+" : ""}</span><button class="add-mini" aria-label="Thêm ${escapeHtml(p.name)}">${icon("plus")}</button></div></div></article>`
}

function cartPanel() {
  const subtotal = cart.reduce((sum, item) => sum + item.price * item.qty, 0)
  return `<aside class="cart-panel"><h2>Đơn hàng hiện tại</h2><div class="cart-meta"><span>${
    orderType === "DINE_IN" ? "Tại quán" : "Mang đi"
  }</span></div>
    <div class="order-type">
      <button class="${
        orderType === "TAKEAWAY" ? "active" : ""
      }" data-order-type="TAKEAWAY">Mang đi</button>
      <button class="${
        orderType === "DINE_IN" ? "active" : ""
      }" data-order-type="DINE_IN">Tại quán</button>
    </div>
    <div class="cart-items">${
      cart.length
        ? cart
            .map(
              (item) =>
                `<div class="cart-item"><span><b>${escapeHtml(item.name)}</b><small>${item.sizeLabel ? `Size ${sizeText(item.sizeLabel, item.volumeMl)} • ` : ""}${money(item.price)} × ${item.qty}</small></span><div class="qty"><button data-qty="${escapeHtml(item.key)}" data-delta="-1">${icon("minus")}</button><b>${item.qty}</b><button data-qty="${escapeHtml(item.key)}" data-delta="1">${icon("plus")}</button></div></div>`,
            )
            .join("")
        : `<div class="empty-cart">${icon("cart")}<span>Chưa có món nào<br/>Chọn món để bắt đầu đơn hàng</span></div>`
    }</div>
    <div class="totals"><div><span>Tạm tính</span><b>${money(subtotal)}</b></div><div><span>Giảm giá</span><b>0₫</b></div><div class="grand"><span>Tổng cộng</span><b>${money(subtotal)}</b></div></div>
    <button class="primary-btn checkout" id="checkoutBtn" ${
      cart.length ? "" : "disabled"
    }>Thanh toán • ${money(subtotal)}</button>
    ${cart.length ? `<button class="outline-btn checkout" id="discardCart" type="button">Bỏ đơn đang tạo</button>` : ""}
  </aside>`
}

function ordersPage() {
  const groupOf = (o) => (isLegacyOrder(o) ? "LEGACY" : o[7])
  const countBy = (g) => orders.filter((o) => groupOf(o) === g).length
  const filters = [
    ["ALL", "Tất cả", orders.length],
    ["PENDING", "Chờ pha chế", countBy("PENDING")],
    ["PREPARING", "Đang pha chế", countBy("PREPARING")],
    ["COMPLETED", "Hoàn thành", countBy("COMPLETED")],
  ]
  if (countBy("LEGACY")) filters.push(["LEGACY", "Chưa thanh toán / đã hủy", countBy("LEGACY")])
  const shown = orderStatusFilter === "ALL" ? orders : orders.filter((o) => groupOf(o) === orderStatusFilter)
  const statusCell = (o) => {
    if (o[8] === "QR" && !o[9] && !o[13] && o[7] === "PENDING" && o[14] === "PENDING" && ["MANAGER", "CASHIER", "SERVER"].includes(loggedInRole)) return `<span class="status neutral">Chờ chuyển khoản QR</span> <button class="outline-btn" data-bank-qr="${escapeHtml(o[6])}" data-code="${escapeHtml(o[0])}">Mở thanh toán QR</button>`
    if (isLegacyOrder(o) || o[7] === "COMPLETED" || !canPrepareOrders()) return `<span class="status ${isLegacyOrder(o) ? "neutral" : ""}">${escapeHtml(o[5])}</span>`
    const next = o[7] === "PENDING" ? "PREPARING" : "COMPLETED"
    return `<select class="status-select" data-order-status="${escapeHtml(o[6])}" aria-label="Cập nhật trạng thái ${escapeHtml(o[0])}"><option value="${escapeHtml(o[7])}" selected>${escapeHtml(ORDER_STATUS_LABEL[o[7]] ?? o[7])}</option><option value="${escapeHtml(next)}">→ ${escapeHtml(ORDER_STATUS_LABEL[next] ?? next)}</option></select>`
  }
  return `${pageHead("VẬN HÀNH", "Quản lý đơn hàng", "", canSell() ? `<button class="primary-btn" data-page-link="pos">${icon("plus")} Tạo đơn mới</button>` : "")}
    <div class="toolbar"><label class="search-box">${icon("search")}<input class="table-search" placeholder="Tìm theo mã hóa đơn, món..." /></label><select class="filter-select" id="orderStatusFilter" aria-label="Lọc trạng thái">${filters.map(([value, label]) => `<option value="${value}" ${orderStatusFilter === value ? "selected" : ""}>${value === "ALL" ? "Tất cả trạng thái" : label}</option>`).join("")}</select></div>
    <div class="tabs" role="group" aria-label="Lọc đơn hàng theo trạng thái">${filters.map(([value, label, count]) => `<button type="button" class="tab ${orderStatusFilter === value ? "active" : ""}" data-order-filter="${value}" aria-pressed="${orderStatusFilter === value}">${label} (${count})</button>`).join("")}</div>
    <div class="table-card"><table><thead><tr><th>MÃ HÓA ĐƠN</th><th>HÌNH THỨC</th><th>THỜI GIAN</th><th>CHI TIẾT</th><th>TỔNG TIỀN</th><th>TRẠNG THÁI</th><th></th></tr></thead><tbody>
      ${shown.map((o) => `<tr><td><b>${escapeHtml(o[0])}</b></td><td>${escapeHtml(o[1])}</td><td>${escapeHtml(o[2])}</td><td>${escapeHtml(o[3])}</td><td><b>${escapeHtml(o[4])}</b></td><td>${statusCell(o)}</td><td><button class="action-link" data-order="${escapeHtml(o[0])}">Chi tiết</button></td></tr>`).join("") || `<tr><td colspan="7" class="empty-state">Không có đơn hàng phù hợp.</td></tr>`}
    </tbody></table></div>`
}

function menuPage() {
  const categories = productCategories.map(c => c.name)
  const shown =
    menuCategoryFilter === "ALL"
      ? products
      : products.filter((p) => p.category === menuCategoryFilter)
  return `${pageHead("", "Quản lý thực đơn", "", `<div class="row-actions"><button class="outline-btn" id="manageCategories">Quản lý danh mục</button><button class="primary-btn" id="addProduct">${icon("plus")} Thêm món mới</button></div>`)}
    <div class="toolbar"><label class="search-box">${icon("search")}<input class="table-search" placeholder="Tìm tên món..." /></label><select class="filter-select" id="menuCategoryFilter" aria-label="Lọc danh mục"><option value="ALL">Tất cả danh mục</option>${categories.map((category) => `<option value="${escapeHtml(category)}" ${menuCategoryFilter === category ? "selected" : ""}>${escapeHtml(category)}</option>`).join("")}</select></div>
    <div class="table-card"><table><thead><tr><th>MÓN</th><th>DANH MỤC</th><th>GIÁ BÁN • SIZE (DUNG TÍCH)</th><th>ĐÃ BÁN HÔM NAY</th><th>TRẠNG THÁI</th><th></th></tr></thead><tbody>
      ${shown.map((p) => `<tr><td>${p.imageUrl ? `<img class="product-image-thumb" src="${escapeHtml(p.imageUrl)}" alt="" onerror="this.hidden=true" />` : ""}<b>${escapeHtml(p.name)}</b></td><td>${escapeHtml(p.category)}</td><td>${hasSizes(p) ? `<small>${sizePriceText(p)}</small>` : `<b>${money(p.price)}</b>`}</td><td>${p.sold}</td><td><span class="status">Đang bán</span></td><td><div class="row-actions"><button class="action-link" data-edit-product="${p.id}">Sửa</button><button class="action-link danger" data-delete-product="${p.id}">Xóa</button></div></td></tr>`).join("") || `<tr><td colspan="6" class="empty-state">Không có món trong danh mục này.</td></tr>`}
    </tbody></table></div>`
}

function inventoryStatusLabels(i) {
  if (!i.warning) return `<span class="status warning">Chưa tải được tình trạng</span>`
  const w = i.warning
  const labels = []
  if (w.storageStatus === "EMPTY") labels.push(["danger", "Hết kho"])
  else if (w.storageStatus === "LOW") labels.push(["warning", "Kho sắp hết"])
  else if (w.storageStatus === "UNKNOWN_QUANTITY" || w.storageStatus === "UNKNOWN_THRESHOLD") labels.push(["warning", "Chưa thiết lập kho"])
  if (w.barStatus === "EMPTY") labels.push(["danger", "Pha chế hết nguyên liệu"])
  else if (w.barStatus === "LOW") labels.push(["warning", "Pha chế sắp hết"])
  else if (w.barStatus === "UNKNOWN_QUANTITY") labels.push(["warning", "Chưa thiết lập tồn pha chế"])
  else if (w.barStatus === "UNKNOWN_THRESHOLD") labels.push(["warning", "Chưa thiết lập ngưỡng pha chế"])
  if (w.expiryStatus === "EXPIRED") labels.push(["danger", "Hạn gần nhất đã qua · cần đối soát"])
  else if (w.expiryStatus === "TODAY") labels.push(["warning", "Hạn gần nhất hôm nay"])
  else if (w.expiryStatus === "SOON") labels.push(["warning", "Hạn gần nhất trong 7 ngày"])
  else if (w.expiryStatus === "UNKNOWN" && !String(i.code || "").startsWith("SUP-")) labels.push(["warning", "Chưa có hạn sử dụng"])
  if (w.stockBlocked) labels.push(["danger", "Đang khóa chất lượng"])
  if (w.materialConversionPending) labels.push(["warning", "Chưa xác nhận quy đổi"])
  if (!labels.length) labels.push(["", "Ổn định"])
  return labels.map(([kind, label]) => `<span class="status ${escapeHtml(kind)}">${label}</span>`).join("")
}

function inventoryPage() {
  return `${pageHead("", "Quản lý kho", "", `<div class="row-actions"><button class="outline-btn" id="addIngredient">${icon("plus")} Thêm mặt hàng</button><button class="primary-btn" id="stockIn">${icon("plus")} Nhập kho</button></div>`)}
    <div class="toolbar"><label class="search-box">${icon("search")}<input class="table-search" placeholder="Tìm nguyên liệu, vật tư..." /></label>${loggedInRole === "MANAGER" ? `<button class="outline-btn" id="ingredientCost">Giá vốn nguyên liệu</button>` : ""}${canStockOut() ? `<button class="outline-btn" id="stockOut">Xuất kho sang khu pha chế</button>` : ""}</div>
    <div class="table-card"><table><thead><tr><th>NGUYÊN LIỆU / VẬT TƯ</th><th>ĐƠN VỊ</th><th>KHO LƯU TRỮ</th><th>KHU PHA CHẾ</th><th>TÌNH TRẠNG</th><th>HẠN SỬ DỤNG</th><th></th></tr></thead><tbody>
      ${inventory.map((i) => `<tr><td><b>${escapeHtml(i.name)}</b></td><td>${escapeHtml(i.unit)}</td><td><b>${qtyText(i.quantity)} ${escapeHtml(i.unit)}</b><small> / tối thiểu ${qtyText(i.minimumQuantity)}</small><div class="stock-bar"><i style="width:${Math.min(100, i.minimumQuantity ? (i.quantity / i.minimumQuantity) * 55 : 100)}%"></i></div></td><td><b>${qtyText(i.barQuantity)} ${escapeHtml(i.unit)}</b><small> / tối thiểu ${qtyText(i.barMinimumQuantity)}</small></td><td>${inventoryStatusLabels(i)}</td><td>${escapeHtml(i.nearestExpiryDate ? i.nearestExpiryDate.split("-").reverse().join("/") : "—")}</td><td><div class="row-actions"><button class="action-link" data-edit-ingredient="${i.id}">Sửa</button><button class="action-link danger" data-delete-ingredient="${i.id}">Xóa</button></div></td></tr>`).join("") || `<tr><td colspan="7" class="empty-state">Chưa có nguyên liệu.</td></tr>`}
    </tbody></table></div>
    ${stockOutHistoryCard()}`
}

// Lịch sử xuất kho sang khu pha chế: hiển thị ở trang Quản lý kho (dữ liệu lấy từ /api/bar-area).
function stockOutHistoryCard() {
  const when = (t) => new Date(t).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit", year: "numeric" })
  const cols = ["THỜI GIAN", "NGUYÊN LIỆU", "SỐ LƯỢNG", "GHI CHÚ"]
  const rows = barArea ? barArea.transfers.map((t) => `<tr><td>${when(t.createdAt)}</td><td>${escapeHtml(t.ingredient)}</td><td>+${qtyText(t.quantity)} ${escapeHtml(t.unit)}</td><td>${escapeHtml(t.note || "")}</td></tr>`) : []
  const empty = barArea ? "Chưa có phiếu xuất kho." : "Đang tải lịch sử xuất kho..."
  return `<article class="card report-card"><div class="card-head"><div><h2>Lịch sử xuất kho sang khu pha chế</h2><p>300 giao dịch gần nhất</p></div></div>
    <div class="table-card"><table><thead><tr>${cols.map((c) => `<th>${c}</th>`).join("")}</tr></thead><tbody>${rows.join("") || `<tr><td colspan="${cols.length}" class="empty-state">${empty}</td></tr>`}</tbody></table></div></article>`
}

function employeesPage() {
  const roles = ["Quản lý", "Thu ngân", "Pha chế", "Phục vụ"]
  const shown =
    employeeRoleFilter === "ALL"
      ? employees
      : employees.filter((e) => e[3] === employeeRoleFilter)
  return `${pageHead("", "Quản lý nhân viên", "", `<button class="primary-btn" id="addEmployee">${icon("plus")} Thêm nhân viên</button>`)}
    <div class="toolbar"><label class="search-box">${icon("search")}<input id="employeeSearch" placeholder="Tìm nhân viên..." /></label><select class="filter-select" id="employeeRoleFilter" aria-label="Lọc vai trò"><option value="ALL">Tất cả vai trò</option>${roles.map((role) => `<option value="${role}" ${employeeRoleFilter === role ? "selected" : ""}>${role}</option>`).join("")}</select></div>
    <div class="employee-grid" id="employeeGrid">${shown.map((e) => employeeCard(e)).join("") || `<div class="card empty-state">Không có nhân viên thuộc vai trò này.</div>`}</div>`
}

function employeeCard(e) {
  return `<article class="employee-card"><div class="avatar">${escapeHtml(e[1])}</div><h3>${escapeHtml(e[0])}</h3><p>${escapeHtml(e[2])}</p><div class="employee-details"><span>Vai trò <b>${escapeHtml(e[3])}</b></span><span>Ca hôm nay <b>${escapeHtml(e[4])}</b></span><span>Trạng thái <b class="status">Đang làm việc</b></span></div><div class="employee-actions"><button class="outline-btn" data-edit-employee="${e[5] || employees.indexOf(e) + 1}">Sửa</button><button class="outline-btn danger" data-delete-employee="${e[5] || employees.indexOf(e) + 1}">Xóa</button></div></article>`
}

function reportsPage() {
  const st = reportStats
  const periods = [["day", "Ngày"], ["week", "Tuần"], ["month", "Tháng"]]
  const head = pageHead("", "Báo cáo kinh doanh", "",
    `<div class="row-actions">${periods.map(([v, l]) => `<button class="tab ${reportPeriod === v ? "active" : ""}" data-report-period="${v}">${l}</button>`).join("")}<label class="report-date filter-select"><span aria-hidden="true">${reportDate ? escapeHtml(reportDate.split("-").reverse().join("/")) : "ngày/tháng/năm"}</span><span aria-hidden="true">▦</span><input type="date" id="reportDate" value="${escapeHtml(reportDate)}" aria-label="Chọn ngày báo cáo" /></label></div>`)
  if (!st) return `${head}<div class="card empty-state">Đang tải báo cáo...</div>`
  const cur = st.current, prev = st.previous
  const recorded = st.recorded, previousRecorded = st.previousRecorded
  const table = (cols, rows, empty) => `<div class="table-card"><table><thead><tr>${cols.map((c) => `<th>${c}</th>`).join("")}</tr></thead><tbody>${rows.join("") || `<tr><td colspan="${cols.length}" class="empty-state">${empty}</td></tr>`}</tbody></table></div>`
  return `${head}
    <div class="stats"><article class="stat-card"><div class="stat-top"><span class="stat-icon">${icon("chart")}</span><span class="trend">${pct(recorded.amount, previousRecorded.amount)}</span></div><h3>${money(Number(recorded.amount))}</h3><p>Giá trị bán hàng ghi nhận</p></article><article class="stat-card"><div class="stat-top"><span class="stat-icon">${icon("receipt")}</span><span class="trend">${pct(recorded.orderCount, previousRecorded.orderCount)}</span></div><h3>${recorded.orderCount} đơn</h3><p>Đơn bán hàng ghi nhận</p></article><article class="stat-card"><div class="stat-top"><span class="stat-icon">${icon("box")}</span></div><h3>${st.cost == null ? "Chưa có dữ liệu" : money(Number(st.cost))}</h3><p>Chi phí nguyên liệu</p></article><article class="stat-card dark"><div class="stat-top"><span class="stat-icon">${icon("chart")}</span></div><h3>${st.profit == null ? "Chưa có dữ liệu" : money(Number(st.profit))}</h3><p>Lợi nhuận</p></article></div>
    <div class="report-grid">
    <article class="card report-card"><div class="card-head"><div><h2>Món bán chạy</h2><p>Theo đơn ghi nhận</p></div></div>${table(["MÓN", "SỐ LƯỢNG", "GIÁ TRỊ"], st.topProducts.map((p) => `<tr><td><b>${escapeHtml(p.productName)}</b></td><td>${p.quantity}</td><td>${money(Number(p.revenue))}</td></tr>`), "Chưa có món bán trong kỳ.")}</article>
    <article class="card report-card"><div class="card-head"><div><h2>Món bán chậm</h2><p>Ít bán nhất trong kỳ (kể cả chưa bán)</p></div></div>${table(["MÓN", "SỐ LƯỢNG"], st.slowProducts.map((p) => `<tr><td>${escapeHtml(p.productName)}</td><td>${p.quantity}</td></tr>`), "Chưa có món.")}</article>
    </div>`
}

// Khu pha chế: nguyên liệu đã xuất từ kho lưu trữ, đã tiêu thụ (đơn Hoàn thành), còn lại và lượng giữ chỗ.
function barPage() {
  const tbl = (cols, rows, empty) => `<div class="table-card"><table><thead><tr>${cols.map((c) => `<th>${c}</th>`).join("")}</tr></thead><tbody>${rows.join("") || `<tr><td colspan="${cols.length}" class="empty-state">${empty}</td></tr>`}</tbody></table></div>`
  const when = (t) => new Date(t).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit", year: "numeric" })
  const head = pageHead("", "Khu pha chế", "")
  if (!barArea) return `${head}<div class="card"><div class="empty-state">Đang tải dữ liệu khu pha chế...</div></div>`
  const low = barArea.ingredients.filter((i) => i.low).length
  return `${head}
    ${low ? `<div class="inventory-alert">${icon("alert")}<div><b>${low} nguyên liệu tại khu pha chế đã chạm ngưỡng cảnh báo</b><small>Xuất thêm từ Quản lý kho (kho lưu trữ).</small></div></div>` : ""}
    <article class="card report-card">
    ${tbl(["NGUYÊN LIỆU", "ĐÃ XUẤT", "ĐÃ TIÊU THỤ", "CÒN LẠI", "GIỮ CHỖ", "CÓ THỂ DÙNG", "NGƯỠNG CẢNH BÁO"], barArea.ingredients.map((i) => `<tr class="${i.low ? "low-row" : ""}"><td><b>${escapeHtml(i.name)}</b></td><td>${qtyText(i.transferred)} ${escapeHtml(i.unit)}</td><td>${qtyText(i.consumed)} ${escapeHtml(i.unit)}</td><td><b>${qtyText(i.remaining)}</b> ${escapeHtml(i.unit)}</td><td>${qtyText(i.reserved)} ${escapeHtml(i.unit)}</td><td>${qtyText(i.available)} ${escapeHtml(i.unit)}</td><td>${qtyText(i.minimum)} ${escapeHtml(i.unit)}</td></tr>`), "Chưa có nguyên liệu.")}</article>
    <article class="card report-card"><div class="card-head"><div><h2>Lịch sử tiêu thụ theo đơn hàng</h2><p>Trừ khi đơn Hoàn thành, theo công thức món + size × số lượng</p></div></div>
    ${tbl(["THỜI GIAN", "MÃ ĐƠN", "MÓN / SIZE", "NGUYÊN LIỆU", "ĐỊNH LƯỢNG"], barArea.consumption.map((c) => `<tr><td>${when(c.createdAt)}</td><td><b>${escapeHtml(c.orderCode || "")}</b></td><td>${escapeHtml(c.items || "")}</td><td>${escapeHtml(c.ingredient)}</td><td>−${qtyText(c.quantity)} ${escapeHtml(c.unit)}</td></tr>`), "Chưa có đơn hoàn thành nào trừ nguyên liệu.")}</article>`
}

async function loadBarArea(rerender = true) {
  try {
    barArea = await apiFetch("/api/bar-area")
  } catch (err) {
    showToast(`Không tải được Khu pha chế: ${err.message}`)
  }
  if (rerender && (currentPage === "bar" || currentPage === "inventory")) render()
}

function showShortageModal(shortages, title, subtitle) {
  showModal(`<h2>${escapeHtml(title)}</h2><p class="modal-subtitle">${escapeHtml(subtitle)}</p><div class="table-card"><table><thead><tr><th>NGUYÊN LIỆU</th><th>CẦN</th><th>CÓ THỂ DÙNG</th><th>THIẾU</th></tr></thead><tbody>${shortages.map((x) => `<tr><td><b>${escapeHtml(x.name)}</b></td><td>${escapeHtml(x.required)} ${escapeHtml(x.unit)}</td><td>${escapeHtml(x.available)} ${escapeHtml(x.unit)}</td><td><b>${escapeHtml(x.missing)} ${escapeHtml(x.unit)}</b></td></tr>`).join("")}</tbody></table></div><div class="modal-actions"><button class="outline-btn" data-close-modal>Đóng</button></div>`)
}

function aiPage() {
  const status = aiStatus
  // Lỗi cũ = lỗi ghi trước lần khởi động máy chủ hiện tại; chỉ gắn nhãn, không xóa lịch sử.
  const startedAt = status?.serverStartedAt ? new Date(status.serverStartedAt).getTime() : 0
  const isOldError = (m) => m.status === "ERROR" && m.id && startedAt && new Date(m.createdAt).getTime() < startedAt
  const bubbles = aiMessages.map((m) => `<div class="ai-msg ${m.sender === "USER" ? "me" : "bot"} ${m.status === "ERROR" ? "error" : ""}${isOldError(m) ? " old-error" : ""}"><div>${isOldError(m) && m.sender !== "USER" ? `<b>[Lỗi cũ – trước lần khởi động máy chủ hiện tại]</b><br>` : ""}${escapeHtml(m.content).replace(/\n/g, "<br>")}</div><small>${new Date(m.createdAt).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" })}</small></div>`).join("")
  const samples = ["Doanh thu hôm nay so với hôm qua thế nào?", "Món nào bán chạy và bán chậm trong tuần này?", "Nguyên liệu nào ở khu pha chế sắp hết?", "So sánh tháng này với tháng trước"]
  return `${pageHead("TRỢ LÝ", "Trợ lý AI", "Hỏi đáp số liệu kinh doanh và kho bằng tiếng Việt. Trợ lý chỉ đọc dữ liệu, không thay đổi dữ liệu.")}
    <div class="card ai-card">
      ${status && status.connection === "NOT_CONFIGURED" ? `<p class="setting-note">Lỗi cấu hình hiện tại: máy chủ chưa nạp <b>GEMINI_API_KEY</b>. Hãy cấu hình biến GEMINI_API_KEY (file .env khi chạy máy cá nhân, hoặc mục Environment trên Render) rồi khởi động lại.</p>` : ""}
      ${status && status.connection === "ERROR" ? `<p class="setting-note">Lỗi kết nối Gemini hiện tại: ${escapeHtml(status.connectionMessage || "không rõ")}</p>` : ""}
      <div class="ai-log" id="aiLog">${bubbles || `<div class="empty-state">Chưa có cuộc trò chuyện. Hãy thử một câu hỏi gợi ý bên dưới.</div>`}${aiBusy ? `<div class="ai-msg bot pending"><div>Đang phân tích số liệu...</div></div>` : ""}</div>
      <div class="tabs ai-samples">${samples.map((q) => `<button type="button" class="tab" data-ai-sample="${escapeHtml(q)}">${escapeHtml(q)}</button>`).join("")}</div>
      <form id="aiForm" class="ai-form"><textarea name="message" id="aiInput" rows="2" maxlength="1000" placeholder="Nhập câu hỏi, ví dụ: Doanh thu tuần này bao nhiêu?" ${aiBusy ? "disabled" : ""}></textarea><button class="primary-btn" type="submit" ${aiBusy ? "disabled" : ""}>${aiBusy ? "Đang xử lý..." : "Gửi"}</button></form>
      <small class="ai-meta">${status ? `${status.connection === "OK" ? "Đã kết nối Gemini" : status.connection === "UNCHECKED" ? "Chưa kiểm tra kết nối" : "Chưa sẵn sàng"} • Model: ${escapeHtml(status.model)} • còn ${status.remainingToday} lượt hôm nay • tối đa ${status.perMinute} câu/phút` : ""}</small>
    </div>`
}

function settingsPage() {
  return `${pageHead("", "Cài đặt cửa hàng", "")}
    <div class="card settings-panel">${settingsPanel()}</div>`
}

function settingsPanel() {
  const panels = {
    store: `<div class="card-head"><div><h2>Thông tin cửa hàng</h2><p>Thông tin này sẽ hiển thị trên hóa đơn.</p></div></div><form class="form-grid settings-form" data-setting="store"><div class="field full"><label>Tên cửa hàng</label><input name="storeName" value="BeanFlow Coffee - Lê Văn Sỹ" /></div><div class="field"><label>Số điện thoại</label><input name="phone" value="028 3824 2026" /></div><div class="field"><label>Email</label><input name="email" value="hello@beanflow.vn" type="email" /></div><div class="field full"><label>Địa chỉ</label><input name="address" value="236B Lê Văn Sỹ, Phường Tân Sơn Hòa, TP. Hồ Chí Minh" /></div><div class="field"><label>Giờ mở cửa</label><input name="openAt" value="07:00" type="time" /></div><div class="field"><label>Giờ đóng cửa</label><input name="closeAt" value="22:00" type="time" /></div><div class="field full"><button class="primary-btn" type="submit">Lưu thay đổi</button></div></form>`,
    qr: `<div class="card-head"><div><h2>Thanh toán QR</h2><p>Chức năng đang được chuẩn bị và chưa khả dụng.</p></div></div>`,
    invoice: `<div class="card-head"><div><h2>Thiết lập hóa đơn</h2><p>Tùy chỉnh nội dung hóa đơn in cho khách.</p></div></div><form class="form-grid settings-form" data-setting="invoice"><div class="field"><label>Tiền tố mã hóa đơn</label><input name="prefix" value="BF" maxlength="8" required /></div><div class="field"><label>Khổ giấy</label><select name="paperSize"><option>80 mm</option><option>58 mm</option></select></div><div class="field full"><label>Lời cảm ơn cuối hóa đơn</label><textarea name="footer" rows="3">Cảm ơn quý khách và hẹn gặp lại!</textarea></div><label class="check-field field full"><input name="showAddress" type="checkbox" checked /><span>Hiển thị địa chỉ cửa hàng</span></label><label class="check-field field full"><input name="autoPrint" type="checkbox" /><span>Tự động in sau khi thanh toán</span></label><div class="field full"><button class="primary-btn" type="submit">Lưu thiết lập hóa đơn</button></div></form>`,
    inventory: `<div class="card-head"><div><h2>Thông báo kho</h2><p>Thiết lập cảnh báo tồn kho và hạn sử dụng.</p></div></div><form class="form-grid settings-form" data-setting="inventory"><div class="field"><label>Cảnh báo trước hạn sử dụng</label><input name="expiryDays" value="7" min="1" type="number" /></div><div class="field"><label>Kiểm tra tồn kho</label><select name="frequency"><option>Mỗi ngày</option><option>Mỗi ca làm việc</option><option>Mỗi tuần</option></select></div><label class="check-field field full"><input name="lowStock" type="checkbox" checked /><span>Cảnh báo khi dưới mức tồn tối thiểu<small>Hiển thị cảnh báo tại trang Quản lý kho.</small></span></label><label class="check-field field full"><input name="emailAlert" type="checkbox" /><span>Gửi cảnh báo qua email quản lý</span></label><div class="field full"><button class="primary-btn" type="submit">Lưu thông báo kho</button></div></form>`,
    security: `<div class="card-head"><div><h2>Bảo mật</h2><p>Kiểm soát phiên đăng nhập và cảnh báo truy cập.</p></div></div><form class="form-grid settings-form" data-setting="security"><div class="field"><label>Tự động đăng xuất sau</label><select name="sessionTimeout"><option>30 phút</option><option>1 giờ</option><option>4 giờ</option><option>Hết ca làm việc</option></select></div><div class="field"><label>Số lần đăng nhập sai tối đa</label><input name="maxAttempts" value="5" min="3" max="10" type="number" /></div><label class="check-field field full"><input name="loginAlert" type="checkbox" checked /><span>Cảnh báo đăng nhập từ thiết bị mới</span></label><label class="check-field field full"><input name="strongPassword" type="checkbox" checked /><span>Yêu cầu mật khẩu mạnh cho tài khoản mới<small>Tối thiểu 8 ký tự, gồm chữ và số.</small></span></label><div class="field full"><button class="primary-btn" type="submit">Lưu thiết lập bảo mật</button></div></form>`,
  }
  return panels[activeSettingsTab]
}

const advancedModules = {
  recipes: ["Công thức pha chế", "Định lượng nguyên liệu cho từng món và từng size; khu pha chế tự động trừ khi đơn Hoàn thành."],
}

function advancedPage(page) {
  const [title, subtitle] = advancedModules[page]
  const tab = encodeURIComponent(page)
  return `${pageHead("", title, "")}
    <div class="embedded-operations-card">
      <iframe id="advancedModuleFrame" class="embedded-operations-frame" title="${title}"
        src="/operations.html?embedded=1&tab=${tab}" loading="eager"></iframe>
    </div>`
}

window.addEventListener("message", (event) => {
  if (event.origin !== window.location.origin || !event.data || event.data.type !== "beanflow-operations-height") return
  const frame = document.getElementById("advancedModuleFrame")
  if (frame && event.source === frame.contentWindow) {
    const height = Number(event.data.height)
    if (Number.isFinite(height) && height > 100) frame.style.height = `${Math.min(height + 12, 12000)}px`
  }
})

function render() {
  if (Object.hasOwn(advancedModules, currentPage)) {
    content.innerHTML = advancedPage(currentPage)
    document.querySelectorAll(".nav-item").forEach(item => item.classList.toggle("active", item.dataset.page === currentPage))
    window.scrollTo({ top: 0 })
    return
  }
  const pages = {
    dashboard: dashboardPage,
    pos: posPage,
    orders: ordersPage,
    menu: menuPage,
    inventory: inventoryPage,
    employees: employeesPage,
    reports: reportsPage,
    settings: settingsPage,
    ai: aiPage,
    bar: barPage,
  }
  content.innerHTML = pages[currentPage]()
  if (loggedInRole && loggedInRole !== "MANAGER") {
    content.querySelectorAll('#addProduct, #manageCategories, [data-edit-product], [data-delete-product], #addIngredient, #stockIn, [data-edit-ingredient], [data-delete-ingredient], #addEmployee, [data-edit-employee], [data-delete-employee], .settings-form button[type="submit"]').forEach(el => { el.hidden = true })
    content.querySelectorAll('.settings-form input, .settings-form select, .settings-form textarea').forEach(el => { el.disabled = true })
  }
  document
    .querySelectorAll(".nav-item")
    .forEach((item) =>
      item.classList.toggle("active", item.dataset.page === currentPage),
    )
  bindPageEvents()
  window.scrollTo({ top: 0 })
}

function navigate(page) {
  if (loggedInRole && !canSell() && ["dashboard", "pos", "reports"].includes(page)) return
  if (loggedInRole === "CASHIER" && CASHIER_HIDDEN_PAGES.includes(page)) return
  currentPage = page
  if (usesBackend && apiAuth) {
    if (page === "reports") loadReport()
    if (page === "dashboard") loadDashboardStats()
    if (page === "ai") loadAi()
    if (page === "bar" || page === "inventory") loadBarArea()
    if (page === "pos") loadRecipeStatus()
  }
  document.querySelector("#sidebar").classList.remove("open")
  document.querySelector("#mobileBackdrop").classList.remove("show")
  render()
}

function bindPageEvents() {
  content
    .querySelectorAll("[data-page-link]")
    .forEach((b) =>
      b.addEventListener("click", () => navigate(b.dataset.pageLink)),
    )
  content
    .querySelectorAll("[data-add]")
    .forEach((card) =>
      card.addEventListener("click", () => addToCart(Number(card.dataset.add))),
    )
  content.querySelectorAll("[data-filter]").forEach((b) =>
    b.addEventListener("click", () => {
      menuFilter = b.dataset.filter
      render()
    }),
  )
  content
    .querySelectorAll("[data-qty]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        updateQty(b.dataset.qty, Number(b.dataset.delta)),
      ),
    )
  content.querySelectorAll("[data-order-type]").forEach((b) =>
    b.addEventListener("click", () => {
      orderType = b.dataset.orderType
      render()
    }),
  )
  document.querySelector("#checkoutBtn")?.addEventListener("click", openPayment)
  document.querySelector("#discardCart")?.addEventListener("click", discardCart)
  content.querySelectorAll("[data-report-period]").forEach((b) =>
    b.addEventListener("click", () => { reportPeriod = b.dataset.reportPeriod; loadReport() }),
  )
  document.querySelector("#reportDate")?.addEventListener("click", (e) => { if (e.target.showPicker) { try { e.target.showPicker() } catch (_) {} } })
  document.querySelector("#reportDate")?.addEventListener("change", (e) => { reportDate = e.target.value; loadReport() })
  document.querySelector("#aiForm")?.addEventListener("submit", sendAiMessage)
  content.querySelectorAll("[data-ai-sample]").forEach((b) =>
    b.addEventListener("click", () => { const input = document.querySelector("#aiInput"); if (input) { input.value = b.dataset.aiSample; input.focus() } }),
  )
  const aiLog = document.querySelector("#aiLog")
  if (aiLog) aiLog.scrollTop = aiLog.scrollHeight
  document
    .querySelector("#addProduct")
    ?.addEventListener("click", () => productModal())
  document.querySelector("#manageCategories")?.addEventListener("click", categoryModal)
  content
    .querySelectorAll("[data-edit-product]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        productModal(Number(b.dataset.editProduct)),
      ),
    )
  content
    .querySelectorAll("[data-delete-product]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        deleteProduct(Number(b.dataset.deleteProduct)),
      ),
    )
  document.querySelector("#barCount")?.addEventListener("click", () => reconciliationModal("count"))
  document.querySelector("#ingredientCost")?.addEventListener("click", () => reconciliationModal("ingredient"))

  document
    .querySelector("#addIngredient")
    ?.addEventListener("click", () => ingredientModal())
  content
    .querySelectorAll("[data-edit-ingredient]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        ingredientModal(Number(b.dataset.editIngredient)),
      ),
    )
  content
    .querySelectorAll("[data-delete-ingredient]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        deleteIngredient(Number(b.dataset.deleteIngredient)),
      ),
    )
  document
    .querySelector("#stockIn")
    ?.addEventListener("click", () => stockModal("Nhập kho", "IN"))
  document
    .querySelector("#stockOut")
    ?.addEventListener("click", () => stockModal("Xuất kho sang khu pha chế", "OUT"))
  document
    .querySelector("#addEmployee")
    ?.addEventListener("click", () => employeeModal())
  content
    .querySelectorAll("[data-edit-employee]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        employeeModal(Number(b.dataset.editEmployee)),
      ),
    )
  content
    .querySelectorAll("[data-delete-employee]")
    .forEach((b) =>
      b.addEventListener("click", () =>
        deleteEmployee(Number(b.dataset.deleteEmployee)),
      ),
    )
  document
    .querySelector("#menuCategoryFilter")
    ?.addEventListener("change", (e) => {
      menuCategoryFilter = e.target.value
      render()
    })
  document
    .querySelector("#orderStatusFilter")
    ?.addEventListener("change", (e) => {
      orderStatusFilter = e.target.value
      render()
    })
  content.querySelectorAll("[data-order-filter]").forEach((button) => {
    button.addEventListener("click", () => {
      orderStatusFilter = button.dataset.orderFilter
      render()
    })
  })
  document
    .querySelector("#employeeRoleFilter")
    ?.addEventListener("change", (e) => {
      employeeRoleFilter = e.target.value
      render()
    })
  content.querySelectorAll("[data-settings-tab]").forEach((button) =>
    button.addEventListener("click", () => {
      activeSettingsTab = button.dataset.settingsTab
      render()
    }),
  )
  document
    .querySelector(".settings-form")
    ?.addEventListener("submit", saveSettings)
  loadSettingsIntoForm()
  document
    .querySelector("#productSearch")
    ?.addEventListener("input", filterProductCards)
  document
    .querySelector("#employeeSearch")
    ?.addEventListener("input", filterEmployees)
  document
    .querySelectorAll("[data-order]")
    .forEach((b) =>
      b.addEventListener("click", () => orderModal(b.dataset.order)),
    )
  document
    .querySelectorAll("[data-order-status]")
    .forEach((select) =>
      select.addEventListener("change", () =>
        updateOrderStatus(select.dataset.orderStatus, select.value),
      ),
    )
  document.querySelectorAll("[data-bank-qr]").forEach((b) => b.addEventListener("click", () => showBankQrModal({ id: Number(b.dataset.bankQr), code: b.dataset.code }, false)))
  document
    .querySelectorAll(".table-search")
    .forEach((input) =>
      input.addEventListener("input", () => filterTable(input)),
    )
}

function addToCart(id) {
  const product = products.find((p) => p.id === id)
  if (!product) return
  const sizes = product.sizePrices || {}
  const labels = ["S", "M", "L"].filter((s) => sizes[s] !== undefined && sizes[s] !== null)
  if (!labels.length) {
    const blocked = recipeBlock(product.id, null)
    if (blocked) return showToast(`${product.name}: ${blocked}. Quản lý cần thiết lập trong mục Công thức pha chế.`)
    return addSizedToCart(product, null)
  }
  const sellable = labels.filter((s) => !recipeBlock(product.id, s))
  if (!sellable.length) return showToast(`${product.name}: chưa có size nào có công thức hợp lệ. Quản lý cần thiết lập trong mục Công thức pha chế.`)
  // Required size selection: never add an arbitrary size or assume one silently.
  showModal(`<h2>Chọn size • ${escapeHtml(product.name)}</h2><p class="modal-subtitle">Món nước cần chọn size trước khi thêm vào giỏ hàng.</p>
    <form id="sizeSelectForm"><div class="size-options">${labels.map((s) => { const blocked = recipeBlock(product.id, s); return `<label class="size-option" ${blocked ? 'style="opacity:.55;cursor:not-allowed"' : ""}><input type="radio" name="size" value="${s}" ${s === sellable[0] ? "checked" : ""} ${blocked ? "disabled" : ""}/><b>Size ${escapeHtml(sizeText(s, volumeOf(product, s)))}</b><span>${blocked ? escapeHtml(blocked) : money(Number(sizes[s]))}</span></label>` }).join("")}</div>
    <div class="modal-actions"><button type="button" class="outline-btn" data-close-modal>Hủy</button><button type="submit" class="primary-btn">Thêm vào giỏ hàng</button></div></form>`)
  modalContent.querySelector("#sizeSelectForm").addEventListener("submit", (event) => {
    event.preventDefault()
    const selected = new FormData(event.currentTarget).get("size")
    if (!sellable.includes(selected)) return showToast("Vui lòng chọn size đã có công thức hợp lệ")
    addSizedToCart(product, selected)
    closeModal()
  })
}
function addSizedToCart(product, sizeLabel) {
  const key = `${product.id}:${sizeLabel || "DEFAULT"}`
  const existing = cart.find((p) => p.key === key)
  if (existing) existing.qty += 1
  else cart.push({ ...product, key, sizeLabel, volumeMl: sizeLabel ? volumeOf(product, sizeLabel) : null, price: sizeLabel ? Number(product.sizePrices[sizeLabel]) : Number(product.price), qty: 1 })
  checkoutKey = null
  render()
}
function updateQty(key, delta) {
  const item = cart.find((p) => p.key === key)
  if (!item) return
  item.qty += delta
  cart = cart.filter((p) => p.qty > 0)
  checkoutKey = null
  render()
}
// Bỏ đơn đang tạo: chỉ xóa giỏ hàng nháp ở trình duyệt, không tạo đơn và không ảnh hưởng tồn kho.
async function discardCart() {
  if (!cart.length) return
  if (!(await confirmBeanFlow({ title: "Bỏ đơn đang tạo", message: "Xóa toàn bộ món trong giỏ hàng nháp? Đơn chưa thanh toán nên không có dữ liệu nào được lưu.", action: "Bỏ đơn", destructive: true }))) return
  cart = []
  checkoutKey = null
  render()
  showToast("Đã bỏ đơn đang tạo.")
}

function filterProductCards(e) {
  const term = e.target.value.toLowerCase()
  document
    .querySelectorAll(".menu-card")
    .forEach(
      (c) =>
        (c.style.display = c.textContent.toLowerCase().includes(term)
          ? ""
          : "none"),
    )
}
function filterEmployees(e) {
  const term = e.target.value.toLowerCase()
  document
    .querySelectorAll(".employee-card")
    .forEach(
      (c) =>
        (c.style.display = c.textContent.toLowerCase().includes(term)
          ? ""
          : "none"),
    )
}
function filterTable(input) {
  const term = input.value.toLowerCase()
  content
    .querySelectorAll("tbody tr")
    .forEach(
      (row) =>
        (row.style.display = row.textContent.toLowerCase().includes(term)
          ? ""
          : "none"),
    )
}

function showModal(html) {
  modalContent.innerHTML = html
  modal.classList.add("show")
  modal.setAttribute("aria-hidden", "false")
}
function closeModal() {
  modal.classList.remove("show")
  modal.setAttribute("aria-hidden", "true")
}

async function refreshCategories() {
  productCategories = await apiFetch('/api/product-categories')
  products = (await apiFetch('/api/products')).map(p => ({...p, short: p.name.split(' ').slice(-2).join(' '), sold: 0}))
  if (!productCategories.some(c => c.name === menuCategoryFilter)) menuCategoryFilter = 'ALL'
  if (!productCategories.some(c => c.name === menuFilter)) menuFilter = 'Tất cả'
  render()
}

function categoryModal() {
  showModal(`<h2>Quản lý danh mục</h2><form id="categoryCreate" class="form-grid"><div class="field"><label>Tên danh mục</label><input name="name" maxlength="100" required /></div><div class="field"><label>Loại</label><select name="kind"><option value="DRINK">Đồ uống</option><option value="FOOD">Bánh / đồ ăn</option></select></div><div class="field full"><button class="primary-btn" type="submit">Thêm danh mục</button></div></form><div class="table-card"><table><thead><tr><th>DANH MỤC</th><th>LOẠI</th><th></th></tr></thead><tbody>${productCategories.map(c => `<tr><td><input data-category-name="${c.id}" value="${escapeHtml(c.name)}" maxlength="100" aria-label="Tên danh mục" /></td><td>${c.kind === 'FOOD' ? 'Bánh / đồ ăn' : 'Đồ uống'}</td><td><button type="button" class="action-link" data-category-save="${c.id}">Lưu</button> <button type="button" class="action-link danger" data-category-delete="${c.id}">Xóa</button></td></tr>`).join('')}</tbody></table></div><div class="modal-actions"><button class="outline-btn" data-close-modal>Đóng</button></div>`)
  const form = modalContent.querySelector('#categoryCreate')
  form.onsubmit = async e => { e.preventDefault(); try { await apiFetch('/api/product-categories',{method:'POST',body:JSON.stringify({name:form.elements.namedItem("name").value,kind:form.elements.namedItem("kind").value})}); await refreshCategories(); categoryModal() } catch(err) { showToast(err.message) } }
  modalContent.querySelectorAll('[data-category-save]').forEach(button => button.onclick = async () => { const c=productCategories.find(x=>x.id===Number(button.dataset.categorySave)); const input=modalContent.querySelector(`[data-category-name="${c.id}"]`); try { await apiFetch(`/api/product-categories/${c.id}`,{method:'PUT',body:JSON.stringify({name:input.value,kind:c.kind})}); await refreshCategories(); categoryModal() } catch(err) { showToast(err.message) } })
  modalContent.querySelectorAll('[data-category-delete]').forEach(button => button.onclick = async () => { const c=productCategories.find(x=>x.id===Number(button.dataset.categoryDelete)); if (!await confirmBeanFlow({title:'Xóa danh mục',message:`Bạn có muốn xóa danh mục ${c.name}?`,action:'Xóa',destructive:true})) return; try { await apiFetch(`/api/product-categories/${c.id}`,{method:'DELETE'}); await refreshCategories(); categoryModal() } catch(err) { showToast(err.message) } })
}
// Hộp xác nhận BeanFlow: không dùng window.confirm/alert của trình duyệt.
function confirmBeanFlow({ title, message, action = "Xác nhận", destructive = false }) {
  return new Promise((resolve) => {
    const old = document.getElementById("beanflow-confirm-overlay")
    if (old) old.remove()
    const overlay = document.createElement("div")
    overlay.id = "beanflow-confirm-overlay"
    overlay.className = "beanflow-confirm-overlay"
    overlay.innerHTML = `
      <div class="beanflow-confirm-card" role="alertdialog" aria-modal="true"
           aria-labelledby="beanflow-confirm-title" aria-describedby="beanflow-confirm-desc">
        <div class="beanflow-confirm-symbol" aria-hidden="true">${destructive ? "!" : "✓"}</div>
        <h2 id="beanflow-confirm-title"></h2>
        <p id="beanflow-confirm-desc"></p>
        <div class="beanflow-confirm-actions">
          <button type="button" class="outline-btn" data-confirm-cancel>Hủy</button>
          <button type="button" class="primary-btn ${destructive ? "confirm-danger" : ""}" data-confirm-yes></button>
        </div>
      </div>`
    overlay.querySelector("#beanflow-confirm-title").textContent = title
    overlay.querySelector("#beanflow-confirm-desc").textContent = message
    overlay.querySelector("[data-confirm-yes]").textContent = action
    const previouslyFocused = document.activeElement
    let settled = false
    const finish = (answer) => {
      if (settled) return
      settled = true
      document.removeEventListener("keydown", onKey, true)
      overlay.remove()
      if (previouslyFocused?.isConnected) previouslyFocused.focus()
      resolve(answer)
    }
    const onKey = (event) => {
      if (event.key === "Escape") { event.preventDefault(); finish(false) }
      if (event.key === "Tab") {
        const buttons = [...overlay.querySelectorAll("button")]
        const idx = buttons.indexOf(document.activeElement)
        if (event.shiftKey && idx === 0) { event.preventDefault(); buttons.at(-1).focus() }
        else if (!event.shiftKey && idx === buttons.length - 1) { event.preventDefault(); buttons[0].focus() }
      }
    }
    overlay.querySelector("[data-confirm-cancel]").addEventListener("click", () => finish(false))
    overlay.querySelector("[data-confirm-yes]").addEventListener("click", () => finish(true))
    overlay.addEventListener("click", (e) => { if (e.target === overlay) finish(false) })
    document.body.appendChild(overlay)
    document.addEventListener("keydown", onKey, true)
    overlay.querySelector("[data-confirm-cancel]").focus()
  })
}

function showToast(message) {
  // Chỉ hiện "Thành công" cho thông báo thành công thật; lỗi/cảnh báo hiện tiêu đề riêng.
  const text = String(message || "")
  const ok = /^(Đã |Đơn đã )|thành công/i.test(text) && !/thất bại|không thành công/i.test(text)
  toast.querySelector("b").textContent = ok ? "Thành công" : "Chưa thực hiện được"
  toast.classList.toggle("error", !ok)
  toast.querySelector("use")?.setAttribute("href", ok ? "#i-check" : "#i-alert")
  toast.querySelector("p").textContent = text
  toast.classList.add("show")
  setTimeout(() => toast.classList.remove("show"), 2800)
}
function genericFormHandler(message) {
  modalContent.querySelector("form")?.addEventListener("submit", (e) => {
    e.preventDefault()
    closeModal()
    showToast(message)
  })
}
let internalQrEnabled = false
let qrUnavailableText = "Chuyển khoản QR chưa khả dụng"
// Phân quyền giao diện (backend vẫn kiểm tra từng API): bán hàng/báo cáo = quản lý, thu ngân, phục vụ; pha chế/xuất kho = quản lý, pha chế, phục vụ.
const CASHIER_HIDDEN_PAGES = ["menu", "inventory", "bar", "recipes"]
const canSell = () => ["MANAGER", "CASHIER", "SERVER"].includes(loggedInRole)
const canPrepareOrders = () => ["MANAGER", "BARISTA", "SERVER"].includes(loggedInRole)
const canStockOut = canPrepareOrders
async function openPayment() {
  selectedPaymentMethod = null
  internalQrEnabled = false
  qrUnavailableText = "Không kiểm tra được trạng thái QR"
  if (usesBackend) {
    try {
      const a = await apiFetch("/api/internal-qr/availability")
      internalQrEnabled = !!a.enabled && ["MANAGER", "CASHIER", "SERVER"].includes(loggedInRole)
      qrUnavailableText = a.enabled ? "Chỉ quản lý, thu ngân, phục vụ được dùng" : "Chuyển khoản QR chưa khả dụng"
    } catch (_) {}
  }
  renderPaymentModal()
}

function renderPaymentModal() {
  const qrSettings = getSettings("qr", {
    enabled: true,
  })
  qrSettings.enabled = internalQrEnabled
  const total = cart.reduce((sum, item) => sum + item.price * item.qty, 0)
  const serviceType = orderType === "DINE_IN" ? "Tại quán" : "Mang đi"
  const paymentDetail =
    selectedPaymentMethod === "QR"
      ? ""
      : selectedPaymentMethod === "CASH"
        ? `<div class="cash-payment"><b>Thu tiền mặt ${money(total)}</b><small>Kiểm tra số tiền khách đưa trước khi xác nhận.</small></div>`
        : `<p class="setting-note">Vui lòng chọn một phương thức thanh toán để tiếp tục.</p>`
  const orderSummary = `<div class="cart-items payment-summary">${cart
    .map((item) => `<div class="cart-item"><span><b>${escapeHtml(item.name)}</b><small>${item.sizeLabel ? `Size ${sizeText(item.sizeLabel, item.volumeMl)} • ` : ""}${money(item.price)} × ${item.qty}</small></span><b>${money(item.price * item.qty)}</b></div>`)
    .join("")}</div>`
  showModal(
    `<h2>Chọn phương thức thanh toán</h2><p class="modal-subtitle">${serviceType} • Tổng cộng ${money(total)}</p>${orderSummary}<div class="payment-methods"><button class="payment-method ${
      selectedPaymentMethod === "CASH" ? "active" : ""
    }" data-payment-method="CASH"><b>Tiền mặt</b><small>Nhận tiền trực tiếp tại quầy</small></button><button class="payment-method ${
      selectedPaymentMethod === "QR" ? "active" : ""
    }" data-payment-method="QR" ${
      qrSettings.enabled ? "" : "disabled"
    }><b>Chuyển khoản QR</b>${!internalQrEnabled ? `<small>${qrUnavailableText}</small>` : ""}</button></div>${paymentDetail}<div class="modal-actions"><button class="outline-btn" data-close-modal>Hủy</button>${selectedPaymentMethod === "CASH"
      ? `<button class="primary-btn" id="confirmPayment">${icon("check")} Xác nhận đã thu tiền</button>`
      : selectedPaymentMethod === "QR" ? `${internalQrEnabled ? `<button class="primary-btn" id="startInternalQr">Hiển thị mã QR</button>` : ""}` : ""}</div>`,
  )
  modalContent.querySelectorAll("[data-payment-method]").forEach((button) =>
    button.addEventListener("click", () => {
      selectedPaymentMethod = button.dataset.paymentMethod
      renderPaymentModal()
    }),
  )
  modalContent
    .querySelector("#confirmPayment")
    ?.addEventListener("click", completeCheckout)
  modalContent.querySelector("#startInternalQr")?.addEventListener("click", startInternalQr)
}

function productModal(id = null) {
  const product = products.find((item) => item.id === id)
  showModal(
    `<h2>${
      product ? "Sửa món" : "Thêm món mới"
    }</h2><p class="modal-subtitle">Món nước (Cà phê, Trà trái cây, Đá xay) bán theo size S/M/L; bánh ngọt không phân size. Món nước nhập giá cho từng size S/M/L. Dung tích mặc định S=350ml, M=500ml, L=700ml.</p><form class="form-grid" data-id="${escapeHtml(id || "")}"><div class="field full"><label>Tên món</label><input name="name" value="${escapeHtml(product?.name || "")}" required placeholder="Ví dụ: Cold brew cam" /></div><div class="field"><label>Danh mục</label><select name="category">${productCategories.map(({name}) => `<option ${product?.category === name ? "selected" : ""} value="${escapeHtml(name)}">${escapeHtml(name)}</option>`).join("")}</select></div><div class="field" id="basePriceField"><label>Giá bán</label><input name="price" value="${escapeHtml(product?.price || "")}" required type="number" min="0" placeholder="45000" /></div><div class="field full" id="sizePriceField"><label>Giá và dung tích theo size (món nước)</label><div class="size-price-fields">${["S", "M", "L"].map((size) => `<label>Size ${size} – giá<input name="size${size}" type="number" min="0" step="1000" placeholder="VD: 35000" value="${escapeHtml(product?.sizePrices?.[size] ?? "")}" /></label>`).join("")}</div><div class="size-price-fields">${["S", "M", "L"].map((size) => `<label>Size ${size} – dung tích (ml)<input name="vol${size}" type="number" min="1" max="5000" step="1" value="${escapeHtml(product?.sizeVolumes?.[size] ?? DEFAULT_SIZE_VOLUMES[size])}" /></label>`).join("")}</div></div><div class="field full"><label>Mô tả</label><textarea name="description" rows="3" placeholder="Mô tả ngắn về món...">${product?.description || ""}</textarea></div><div class="field full"><label>Hình ảnh sản phẩm</label><input type="file" name="imageFile" accept="image/jpeg,image/png,image/webp" aria-label="Chọn ảnh từ máy" /><small>Chọn ảnh từ máy: JPG, PNG hoặc WebP (tối đa 5 MB).</small><img id="productImagePreview" class="product-image-preview" ${product?.imageUrl ? `src="${escapeHtml(product.imageUrl)}"` : "hidden"} alt="Ảnh sản phẩm" /><button class="outline-btn" type="button" id="clearProductImage">${product?.imageUrl ? "Xóa ảnh" : "Bỏ chọn ảnh"}</button><input type="hidden" name="removeImage" value="false" /></div><div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Hủy</button><button class="primary-btn" type="submit">Lưu món</button></div></form>`,
  )
  const form = modalContent.querySelector("form")
  const toggleSizeFields = () => {
    const drink = isDrinkCategory(form.elements.namedItem("category").value)
    form.querySelector("#sizePriceField").hidden = !drink
    // Món nước: chỉ nhập giá theo size (S/M/L bắt buộc); bánh ngọt: chỉ nhập Giá bán.
    form.querySelector("#basePriceField").hidden = drink
    form.elements.namedItem("price").required = !drink
    for (const size of ["S", "M", "L"]) form.elements.namedItem(`size${size}`).required = drink
  }
  form.elements.namedItem("category").addEventListener("change", toggleSizeFields)
  toggleSizeFields()
  const fileInput = form.elements.namedItem("imageFile")
  const preview = form.querySelector("#productImagePreview")
  fileInput.addEventListener("change", () => {
    const file = fileInput.files[0]
    if (!file) return
    if (file.size > 5 * 1024 * 1024 || !["image/jpeg", "image/png", "image/webp"].includes(file.type)) {
      fileInput.value = ""; showToast("Vui lòng chọn ảnh JPG, PNG hoặc WebP không quá 5 MB."); return
    }
    form.elements.namedItem("removeImage").value = "false"
    const reader = new FileReader()
    reader.onload = () => { preview.src = reader.result; preview.hidden = false }
    reader.readAsDataURL(file)
  })
  form.querySelector("#clearProductImage").addEventListener("click", () => {
    fileInput.value = ""; preview.hidden = true; form.elements.namedItem("removeImage").value = "true"
  })
  form.addEventListener("submit", saveProduct)
}

async function reconciliationModal(kind) {
  try {
    const rows = inventory
    if (!rows.length) return showToast("Chưa có nguyên liệu.")
    const count = kind === "count"
    const title = count ? "Xác nhận tổng tồn pha chế" : "Giá vốn nguyên liệu"
    showModal(`<h2>${title}</h2><p>Tồn NULL là chưa xác minh. Chỉ nhập số thực tế đã kiểm đếm; không tự điền 0. Không cần đối soát lô.</p><form class="form-grid"><div class="field full"><label>Nguyên liệu</label><select name="target">${rows.map(i => `<option value="${i.id}">${escapeHtml(i.name)} (${escapeHtml(i.unit)})</option>`).join("")}</select></div>${count ? `<div class="field"><label>Tồn pha chế (<span data-count-unit></span>)</label><input name="balance" type="number" min="0" step=".001" required /></div><div class="field"><label>Ngưỡng cảnh báo (<span data-count-unit></span>)</label><input name="minimum" type="number" min="0" step=".001" required /></div>` : `<div class="field full"><label>Giá vốn / đơn vị</label><input name="cost" type="number" min="0" step=".01" /></div>`}<div class="field full"><label>Căn cứ xác nhận</label><input name="note" maxlength="200" required /></div><div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Đóng</button><button class="primary-btn">Xác nhận và lưu</button></div></form>`)
    const form = modalContent.querySelector("form")
    const selected = () => rows.find(i => Number(i.id) === Number(form.elements.target.value))
    const fill = () => { const i = selected(); if (count) { form.elements.balance.value = i.barQuantity ?? ""; form.elements.minimum.value = i.barMinimumQuantity ?? ""; form.querySelectorAll("[data-count-unit]").forEach(x=>x.textContent=i.unit) } else form.elements.cost.value = i.unitCost ?? "" }
    form.elements.target.addEventListener("change", fill); fill()
    form.addEventListener("submit", async e => {
      e.preventDefault(); if(form.dataset.saving) return
      const i = selected()
      const payload = count ? {barQuantity:Number(form.elements.balance.value),barMinimumQuantity:Number(form.elements.minimum.value),expectedBarQuantity:i.barQuantity,expectedBarMinimumQuantity:i.barMinimumQuantity} : {value:form.elements.cost.value === "" ? null : Number(form.elements.cost.value),expectedValue:i.unitCost ?? null}
      payload.note=form.elements.note.value; payload.confirmed=true; form.dataset.saving="true"
      try {
        if (!await confirmBeanFlow({title, message:`Xác nhận ${i.name}, đơn vị ${i.unit}. Căn cứ: ${payload.note}`})) return
        await apiFetch(`/api/inventory/reconciliation/ingredients/${i.id}/${count ? "count" : "cost"}`,{method:"PUT",body:JSON.stringify(payload)})
        closeModal(); await loadBackendData(); showToast("Đã lưu số liệu đã xác nhận.")
      } catch(error){showToast(error.message)} finally {delete form.dataset.saving}
    })
  } catch(error){showToast(error.message)}
}


function ingredientModal(id = null) {
  const item = inventory.find((ingredient) => Number(ingredient.id) === id)
  const v = (x, d = "") => escapeHtml(x ?? d)
  showModal(
    `<h2>${item ? "Sửa nguyên liệu" : "Thêm nguyên liệu"}</h2><form class="form-grid" data-id="${escapeHtml(id || "")}"><input type="hidden" name="code" value="${v(item?.code || ("NL-" + Date.now().toString(36).toUpperCase()))}" /><div class="field"><label>Tên nguyên liệu</label><input name="name" value="${v(item?.name)}" required /></div><div class="field"><label>Đơn vị</label><input name="unit" value="${v(item?.unit)}" required placeholder="kg, lít, hộp..." /></div><div class="field"><label>Giá vốn / đơn vị (đ/<span data-cost-unit>${v(item?.unit || "đơn vị")}</span>, để trống nếu chưa biết)</label><input name="unitCost" value="${v(item?.unitCost)}" type="number" min="0" step="0.01" placeholder="Chưa khai báo" /></div>${item ? `<div class="field"><label>Căn cứ thay đổi giá vốn</label><input name="costNote" maxlength="200" placeholder="Bắt buộc khi thay đổi giá vốn" /></div>` : ""}<div class="field"><label>Tồn kho lưu trữ</label><input name="quantity" readonly value="${v(item?.quantity, 0)}" required type="number" min="0" step=".001" /></div><div class="field"><label>Mức tối thiểu kho lưu trữ</label><input name="minimumQuantity" value="${v(item?.minimumQuantity, 0)}" required type="number" min="0" step=".001" /></div><div class="field"><label>Tồn khu pha chế</label><input name="barQuantity" readonly value="${v(item?.barQuantity, item ? "" : 0)}" ${item ? "" : "required"} type="number" min="0" step=".001" /></div><div class="field"><label>Mức tối thiểu khu pha chế</label><input name="barMinimumQuantity" ${item ? "readonly" : ""} value="${v(item?.barMinimumQuantity, item ? "" : 0)}" ${item ? "" : "required"} type="number" min="0" step=".001" /></div><div class="field"><label>Hạn gần nhất</label><input name="nearestExpiryDate" data-vn-date value="${v(isoToVnDate(item?.nearestExpiryDate))}" type="text" inputmode="numeric" maxlength="10" placeholder="ngày/tháng/năm" autocomplete="off" /></div><div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Hủy</button><button class="primary-btn" type="submit">Lưu nguyên liệu</button></div></form>`,
  )
  const ingredientForm = modalContent.querySelector("form")
  bindVnDateInputs(ingredientForm)
  ingredientForm.elements.unit.addEventListener("input", () => {
    ingredientForm.querySelector("[data-cost-unit]").textContent = ingredientForm.elements.unit.value.trim() || "đơn vị"
  })
  ingredientForm.addEventListener("submit", saveIngredient)
}
function stockModal(title, type) {
  if(!inventory.length)return showToast("Chưa có nguyên liệu.")
  showModal(`<h2>${title}</h2><form class="form-grid"><div class="field full"><label>Nguyên liệu</label><select name="ingredientId">${inventory.map(i=>`<option value="${i.id}">${escapeHtml(i.name)} — kho ${qtyText(i.quantity)} ${escapeHtml(i.unit)}</option>`).join("")}</select></div><div class="field"><label>Số lượng (<span data-stock-unit></span>)</label><input name="quantity" required type="number" min=".001" step=".001" /></div><input name="unit" type="hidden" /><p class="field full" data-stock-note></p>${type==="IN"?`<div class="field"><label>Hạn sử dụng nguyên liệu</label><input name="expiryDate" data-vn-date type="text" inputmode="numeric" maxlength="10" placeholder="ngày/tháng/năm" autocomplete="off" /></div><div class="field"><label>Nhà cung cấp</label><input name="supplier" maxlength="255" /></div>`:""}<div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Hủy</button><button class="primary-btn" type="submit">${title}</button></div></form>`)
  const form=modalContent.querySelector("form")
  bindVnDateInputs(form)
  const label=()=>{form.querySelector("[data-stock-unit]").textContent=form.elements.unit.value}
  const fill=()=>{
    const i=inventory.find(x=>Number(x.id)===Number(form.elements.ingredientId.value))
    form.elements.unit.value=i.unit
    form.elements.quantity.step=String(i.code).startsWith("SUP-")?"1":".001"
    form.elements.quantity.min=String(i.code).startsWith("SUP-")?"1":".001"
    form.querySelector("[data-stock-note]").textContent=`Pha chế: ${qtyText(i.barQuantity ?? 0)} ${i.unit}.` + (i.materialConversionPending ? i.configurationNote : "")
    label()
  }
  form.elements.ingredientId.addEventListener("change",fill);fill()
  form.addEventListener("submit",event=>saveStock(event,type,title))
}function employeeModal(id = null) {
  const employee = employees.find(
    (item, index) => Number(item[5] || index + 1) === id,
  )
  const role =
    employee?.[7] ||
    {
      "Quản lý": "MANAGER",
      "Thu ngân": "CASHIER",
      "Pha chế": "BARISTA",
      "Phục vụ": "SERVER",
    }[employee?.[3]]
  showModal(
    `<h2>${
      employee ? "Sửa nhân viên" : "Thêm nhân viên"
    }</h2><p class="modal-subtitle">Tạo tài khoản và phân quyền cho nhân viên.</p><form class="form-grid" data-id="${escapeHtml(id || "")}"><div class="field full"><label>Họ và tên</label><input name="fullName" value="${escapeHtml(employee?.[0] || "")}" required /></div><div class="field"><label>Số điện thoại</label><input name="phone" value="${escapeHtml(employee?.[8] || "")}" required /></div><div class="field"><label>Vai trò</label><select name="role">${[
      ["CASHIER", "Thu ngân"],
      ["BARISTA", "Pha chế"],
      ["SERVER", "Phục vụ"],
      ["MANAGER", "Quản lý"],
    ]
      .map(
        ([value, label]) =>
          `<option value="${value}" ${
            role === value ? "selected" : ""
          }>${label}</option>`,
      )
      .join(
        "",
      )}</select></div><div class="field"><label>Tên đăng nhập</label><input name="username" value="${escapeHtml(employee?.[6] || "")}" required /></div><div class="field"><label>${
      employee ? "Mật khẩu mới (không bắt buộc)" : "Mật khẩu tạm"
    }</label><input name="password" ${
      employee ? "" : "required"
    } type="password" /></div><div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Hủy</button><button class="primary-btn" type="submit">Lưu nhân viên</button></div></form>`,
  )
  modalContent.querySelector("form").addEventListener("submit", saveEmployee)
  if (employee && loggedInRole === "MANAGER") {
    const button=document.createElement("button")
    button.type="button"; button.className="outline-btn"; button.textContent="Xác minh email khôi phục"
    modalContent.appendChild(button)
    button.addEventListener("click",()=>showEmployeeEmailVerification(id))
  }
}
function showEmployeeEmailVerification(employeeId) {
  showModal(`<h2>Xác minh email nhân viên</h2><p class="modal-subtitle">Mã được gửi đến email này. Chỉ liên kết sau khi xác nhận mã.</p><p id="emailVerifyMessage" class="setting-note" role="status"></p><form class="form-grid" id="emailVerifyForm"><div class="field full"><label>Email</label><input type="email" name="email" maxlength="254" required></div><div class="field full"><button type="button" class="outline-btn" id="sendEmailVerification">Gửi mã xác minh</button></div><div class="field full"><label>Mã xác minh</label><input name="otp" inputmode="numeric" pattern="[0-9]{6}" required></div><div class="modal-actions field full"><button type="button" class="outline-btn" data-close-modal>Đóng</button><button type="submit" class="primary-btn">Xác minh email</button></div></form>`)
  const form=modalContent.querySelector("#emailVerifyForm"), msg=modalContent.querySelector("#emailVerifyMessage")
  modalContent.querySelector("#sendEmailVerification").onclick=async event=>{
    if(!form.email.reportValidity())return
    const button=event.currentTarget; button.disabled=true
    const finishTab=prepareMailpitTab(msg)
    try { const result=await apiFetch("/api/auth/verified-email/request",{method:"POST",body:JSON.stringify({employeeId,email:form.email.value.trim()})}); msg.textContent=result.message; finishTab(result.localMailpit) }
    catch(err){ finishTab(false); msg.textContent=err.message } finally {button.disabled=false}
  }
  form.onsubmit=async event=>{
    event.preventDefault(); const button=form.querySelector('[type="submit"]'); button.disabled=true
    try { const result=await apiFetch("/api/auth/verified-email/confirm",{method:"POST",body:JSON.stringify({employeeId,email:form.email.value.trim(),otp:form.otp.value.trim()})}); msg.textContent=result.message }
    catch(err){ msg.textContent=err.message } finally {button.disabled=false}
  }
}
// Local Mailpit inbox (dev/TEST only): known before the click, opened synchronously inside it (popup-safe).
const MAILPIT_URL = "http://localhost:8025"
let localMailpitMode = false
let mailpitWindow = null
const isLocalHost = () => ["localhost", "127.0.0.1", "[::1]"].includes(location.hostname)
function loadMailpitMode() {
  if (!usesBackend || !isLocalHost()) return
  fetch("/api/auth/password-recovery/mode", { cache: "no-store" }).then((r) => r.ok ? r.json() : null).then((m) => { localMailpitMode = !!m?.localMailpit }).catch(() => {})
}
// Same window name -> repeated clicks reuse one Mailpit tab instead of opening new ones.
function prepareMailpitTab(messageNode) {
  let tab = null
  if (localMailpitMode && isLocalHost()) {
    // Reuse the Mailpit tab already opened from this page (no duplicates on repeated clicks).
    if (mailpitWindow && !mailpitWindow.closed) { tab = mailpitWindow; try { tab.focus() } catch (_) {} }
    else tab = mailpitWindow = window.open(MAILPIT_URL, "beanflow-mailpit")
    if (!tab) {
      const warn = document.createElement("span")
      warn.className = "setting-note"
      warn.textContent = " Trình duyệt đã chặn cửa sổ Mailpit: bấm biểu tượng chặn popup trên thanh địa chỉ, chọn \"Luôn cho phép\" với localhost:8080 rồi bấm gửi lại."
      messageNode.after(warn)
    }
  }
  return (enabled) => {
    if (!enabled || tab) return
    const link = document.createElement("a")
    link.href = MAILPIT_URL; link.target = "beanflow-mailpit"; link.rel = "noopener noreferrer"; link.textContent = "Mở hộp thư Mailpit"
    messageNode.append(" ", link)
  }
}
function orderModal(id) {
  const order = orders.find((o) => o[0] === id)
  if (!order) return
  const invoiceSettings = getSettings("invoice", { footer: "Cảm ơn quý khách và hẹn gặp lại!" })
  const lines = (order[10] || []).map((i) => `<div class="cart-item"><span><b>${escapeHtml(i.displayLabel || i.productName)}</b><small>${money(Number(i.unitPrice))} × ${i.quantity}</small></span><b>${money(Number(i.lineTotal))}</b></div>`).join("")
  showModal(
    `<h2>Hóa đơn ${escapeHtml(id)}</h2><p class="modal-subtitle">${escapeHtml(order[1])} • ${escapeHtml(order[2])}${order[12] ? ` • Thu ngân: ${escapeHtml(order[12])}` : ""}</p><div class="cart-items payment-summary">${lines}</div><div class="totals"><div><span>Phương thức</span><b>${
      order[8] === "CASH" ? "Tiền mặt" : order[8] === "QR" ? "Chuyển khoản QR" : order[8] === "VNPAY_SIMULATED" ? "Thanh toán thử nghiệm (đơn cũ, không có tiền thực)" : "Chưa thanh toán"
    }</b></div><div><span>Trạng thái</span><b>${escapeHtml(order[5])}</b></div><div class="grand"><span>Tổng cộng</span><b>${escapeHtml(order[4])}</b></div></div><p class="setting-note">${escapeHtml(invoiceSettings.footer)}</p><div class="modal-actions">${order[9] ? '<button class="outline-btn" id="downloadOrderPdf">Tải hóa đơn PDF</button>' : ''}<button class="outline-btn" data-close-modal>Đóng</button></div>`,
  )
  modalContent.querySelector("#downloadOrderPdf")?.addEventListener("click", async () => {
    try { await downloadPaidInvoiceAutomatically(order[6], order[0]) }
    catch (err) { showToast(`Không thể tải hóa đơn PDF: ${err.message}`) }
  })
}

async function saveSettings(event) {
  event.preventDefault()
  if (!(await confirmBeanFlow({
    title: "Xác nhận thay đổi cài đặt",
    message: "Bạn có muốn lưu thay đổi cài đặt này không?",
    action: "Lưu cài đặt",
  }))) return
  const data = Object.fromEntries(new FormData(event.currentTarget))
  event.currentTarget
    .querySelectorAll('input[type="checkbox"]')
    .forEach((input) => {
      data[input.name] = input.checked
    })
  localStorage.setItem(
    `beanflow_settings_${event.currentTarget.dataset.setting}`,
    JSON.stringify(data),
  )
  showToast("Đã lưu cài đặt.")
}

function loadSettingsIntoForm() {
  const form = document.querySelector(".settings-form")
  if (!form) return
  const saved = getSettings(form.dataset.setting)
  Object.entries(saved).forEach(([name, value]) => {
    const field = form.elements.namedItem(name)
    if (!field) return
    if (field.type === "checkbox") field.checked = Boolean(value)
    else field.value = value
  })
}

function getSettings(key, defaults = {}) {
  try {
    return {
      ...defaults,
      ...JSON.parse(localStorage.getItem(`beanflow_settings_${key}`) || "{}"),
    }
  } catch {
    return defaults
  }
}

document
  .querySelectorAll(".nav-item")
  .forEach((item) =>
    item.addEventListener("click", () => navigate(item.dataset.page)),
  )
document.querySelector("#mobileMenu").addEventListener("click", () => {
  document.querySelector("#sidebar").classList.add("open")
  document.querySelector("#mobileBackdrop").classList.add("show")
})
document.querySelector("#mobileBackdrop").addEventListener("click", () => {
  document.querySelector("#sidebar").classList.remove("open")
  document.querySelector("#mobileBackdrop").classList.remove("show")
})
document.addEventListener("click", (e) => {
  if (e.target.closest("[data-close-modal]")) closeModal()
})
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") closeModal()
  if (e.key === "F2") {
    e.preventDefault()
    navigate("pos")
  }
})
render()
if (usesBackend) {
  document.body.classList.add("auth-pending")
  document.querySelector(".profile button")?.addEventListener("click", logout)
  loadMailpitMode()
  bootstrapBackend()
}

function logout() {
  if (apiAuth) fetch("/api/auth/logout", { method: "POST", headers: CSRF_HEADER, cache: "no-store" }).catch(() => {})
  apiAuth = ""
  cart = []
  checkoutKey = null
  selectedPaymentMethod = null
  orders = []
  inventory = []
  employees = []
  products = []
  dashboardStats = reportStats = aiStatus = barArea = null
  aiMessages = []
  recipeStatus = {}
  currentPage = "dashboard"
  sessionStorage.removeItem("beanflow_auth")
  sessionStorage.removeItem("beanflow-auth")
  document.body.classList.add("auth-pending")
  updateAdvancedMenuRole("")
  render()
  showLogin("", "")
}

async function apiFetch(path, options = {}) {
  let response
  try {
    response = await fetch(path, {
      ...options,
      cache: "no-store",
      headers: {
        ...(options.body instanceof FormData ? {} : { "Content-Type": "application/json" }),
        ...CSRF_HEADER,
        ...(options.headers || {}),
      },
    })
  } catch (_) {
    throw new Error("Không kết nối được máy chủ BeanFlow. Kiểm tra Spring Boot đang chạy tại localhost:8080.")
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}))
    const fallback = response.status === 401
      ? "Đăng nhập không thành công. Kiểm tra tài khoản và mật khẩu."
      : response.status === 403
        ? "Tài khoản không được cấp quyền thực hiện thao tác này."
        : `Lỗi máy chủ (HTTP ${response.status}).`
    const error = new Error(body.message || fallback)
    error.status = response.status
    error.shortages = body.shortages
    throw error
  }
  return response.status === 204 ? null : response.json()
}

function updateSidebarProfile(role) {
  const labels = {
    MANAGER: { title: "Quản lý", badge: "QL" },
    ADMIN: { title: "Quản trị viên", badge: "QT" },
    CASHIER: { title: "Thu ngân", badge: "TN" },
    BARISTA: { title: "Pha chế", badge: "PC" },
    SERVER: { title: "Phục vụ", badge: "PV" },
  }
  const profile = labels[String(role || "").toUpperCase()] || { title: "Nhân viên", badge: "NV" }
  const nameElement = document.querySelector(".profile b")
  const avatarElement = document.querySelector(".profile .avatar")
  if (nameElement) nameElement.textContent = profile.title
  if (avatarElement) avatarElement.textContent = profile.badge
  return profile.title
}

function updateAdvancedMenuRole(role) {
  loggedInRole = String(role || "").toUpperCase()
  const isManager = String(role || "").toUpperCase() === "MANAGER"
  document.querySelectorAll("[data-manager-only]").forEach(node => {
    node.hidden = !isManager
  })
  // Ẩn mục menu không thuộc vai trò (API vẫn chặn 403 nếu gọi trực tiếp).
  const hiddenPages = []
  if (loggedInRole && !canSell()) hiddenPages.push("dashboard", "pos", "reports")
  if (loggedInRole && !isManager) hiddenPages.push("employees")
  if (loggedInRole === "CASHIER") hiddenPages.push(...CASHIER_HIDDEN_PAGES) // Thu ngân chỉ bán hàng, xem đơn và doanh thu
  document.querySelectorAll(".nav-item").forEach(item => { item.hidden = hiddenPages.includes(item.dataset.page) })
  if (hiddenPages.includes(currentPage)) currentPage = "orders"
}

async function bootstrapBackend() {
  if (!apiAuth) return showLogin()
  try {
    const user = await apiFetch("/api/auth/me")
    updateAdvancedMenuRole(user.role)
    updateSidebarProfile(user.role)
  } catch (err) {
    apiAuth = ""
    return showLogin(err.message)
  }
  // A data-load error is not an authentication error. Keep the authenticated session.
  try {
    await loadBackendData()
  } catch (err) {
    showToast(`Đã đăng nhập, nhưng tải dữ liệu thất bại: ${err.message}`)
  }
}

function showLogin(error = "", rememberedUsername = "manager") {
  // The login form uses an in-page message; unsuccessful attempts must not recreate the modal.
  showModal(`
    <h2>Đăng nhập BeanFlow</h2>
    <p id="loginError" class="inventory-alert" role="alert" ${error ? "" : "hidden"}></p>
    <form class="form-grid" id="loginForm">
      <div class="field full"><label for="loginUsername">Tên đăng nhập</label>
        <input id="loginUsername" name="username" required autocomplete="username" /></div>
      <div class="field full"><label for="loginPassword">Mật khẩu</label>
        <div class="beanflow-password-row">
          <input id="loginPassword" name="password" type="password" required autocomplete="current-password" />
          <button type="button" class="outline-btn" id="toggleLoginPassword" aria-pressed="false">Hiện</button>
        </div>
      </div>
      <div class="field full"><button class="primary-btn checkout" id="loginSubmit" type="submit">Đăng nhập</button></div>
      <div class="field full"><button class="action-link" type="button" id="forgotPassword">Quên mật khẩu?</button></div>
    </form>
  `)
  modal.querySelector(".modal-close").style.display = "none"
  const form = modalContent.querySelector("#loginForm")
  modalContent.querySelector("#forgotPassword").addEventListener("click", showForgotPassword)
  const errorNode = modalContent.querySelector("#loginError")
  const usernameInput = form.elements.namedItem("username")
  const passwordInput = form.elements.namedItem("password")
  const submitButton = modalContent.querySelector("#loginSubmit")
  usernameInput.value = rememberedUsername
  usernameInput.focus()
  const setError = (message) => {
    errorNode.textContent = message
    errorNode.hidden = !message
  }
  setError(error)
  modalContent.querySelector("#toggleLoginPassword").addEventListener("click", event => {
    const visible = passwordInput.type === "password"
    passwordInput.type = visible ? "text" : "password"
    event.currentTarget.textContent = visible ? "Ẩn" : "Hiện"
    event.currentTarget.setAttribute("aria-pressed", String(visible))
  })
  form.addEventListener("submit", async (event) => {
    event.preventDefault()
    if (submitButton.disabled) return
    const username = usernameInput.value.trim()
    const password = passwordInput.value
    if (!username || !password) {
      setError("Vui lòng nhập đầy đủ tên đăng nhập và mật khẩu.")
      return
    }
    setError("")
    submitButton.disabled = true
    submitButton.textContent = "Đang xác thực..."
    try {
      const user = await apiFetch("/api/auth/login", { method: "POST", body: JSON.stringify({ username, password }) })
      apiAuth = "session"
      const roleLabel = updateSidebarProfile(user.role)
      updateAdvancedMenuRole(user.role)
      document.body.classList.remove("auth-pending")
      modal.querySelector(".modal-close").style.display = ""
      closeModal()
      showToast(`Đăng nhập thành công với vai trò ${roleLabel}.`)
      // Only load data after auth has succeeded; a later fetch failure must not log out.
      try {
        await loadBackendData()
      } catch (err) {
        showToast(`Đã đăng nhập, nhưng tải dữ liệu thất bại: ${err.message}`)
      }
    } catch (err) {
      apiAuth = ""
      const message = /đăng nhập|401|mật khẩu|tài khoản/i.test(err.message)
        ? "Không xác thực được tài khoản. Kiểm tra tên đăng nhập, mật khẩu và việc khởi tạo nhân viên trong PostgreSQL."
        : err.message
      setError(message)
      passwordInput.focus()
      passwordInput.select()
    } finally {
      submitButton.disabled = false
      submitButton.textContent = "Đăng nhập"
    }
  })
}

function showForgotPassword() {
  let resetToken = null, email = ""
  loadMailpitMode()
  showModal(`<h2>Khôi phục mật khẩu</h2><p class="modal-subtitle">Nhập email đã được xác minh cho tài khoản nhân viên. Ở chế độ Mailpit, mã chỉ xuất hiện trong hộp thư thử trên máy, không gửi email thật.</p><p id="resetMessage" class="setting-note" role="status"></p><form class="form-grid" id="resetForm"><div class="field full"><label>Email</label><input type="email" name="email" maxlength="254" required autocomplete="email"></div><div class="field full"><button type="button" class="outline-btn" id="requestReset">Gửi mã xác nhận</button></div><div class="field full"><label>Mã OTP</label><input name="otp" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" autocomplete="one-time-code"></div><div class="field full"><button type="button" class="outline-btn" id="verifyReset">Xác nhận mã</button></div><div class="field full"><label>Mật khẩu mới</label><input name="password" type="password" autocomplete="new-password" disabled></div><div class="field full"><label>Nhập lại mật khẩu mới</label><input name="confirmation" type="password" autocomplete="new-password" disabled></div><div class="modal-actions field full"><button type="button" class="outline-btn" id="resetBack">Quay lại đăng nhập</button><button type="submit" class="primary-btn" id="resetSubmit" disabled>Đặt lại mật khẩu</button></div></form>`)
  modal.querySelector(".modal-close").style.display = "none"
  const form=modalContent.querySelector("#resetForm"), message=modalContent.querySelector("#resetMessage")
  const say = value => { message.textContent=value }
  modalContent.querySelector("#resetBack").onclick=()=>showLogin("", "")
  form.email.addEventListener("input",()=>{ resetToken=null; form.password.disabled=form.confirmation.disabled=true; modalContent.querySelector("#resetSubmit").disabled=true })
  modalContent.querySelector("#requestReset").onclick=async event=>{
    if (!form.email.reportValidity()) return
    const button=event.currentTarget; button.disabled=true; resetToken=null
    form.password.disabled=form.confirmation.disabled=true; modalContent.querySelector("#resetSubmit").disabled=true
    const finishTab=prepareMailpitTab(message)
    try { email=form.email.value.trim(); const result=await apiFetch("/api/auth/forgot-password",{method:"POST",body:JSON.stringify({email})}); say(result.message); finishTab(result.localMailpit) }
    catch(err){ finishTab(false); say(err.message) } finally { button.disabled=false }
  }
  modalContent.querySelector("#verifyReset").onclick=async event=>{
    const button=event.currentTarget; button.disabled=true
    try { const result=await apiFetch("/api/auth/verify-reset-otp",{method:"POST",body:JSON.stringify({email:form.email.value.trim(),otp:form.otp.value.trim()})}); resetToken=result.resetToken; email=form.email.value.trim(); form.password.disabled=form.confirmation.disabled=false; modalContent.querySelector("#resetSubmit").disabled=false; say("Đã xác minh mã. Hãy nhập mật khẩu mới.") }
    catch(err){ say(err.message) } finally { button.disabled=false }
  }
  form.onsubmit=async event=>{
    event.preventDefault()
    if (!resetToken || form.email.value.trim()!==email) return say("Hãy xác minh mã trước.")
    if (form.password.value!==form.confirmation.value) return say("Hai mật khẩu không trùng nhau.")
    const submit=modalContent.querySelector("#resetSubmit"); submit.disabled=true
    try { await apiFetch("/api/auth/reset-password",{method:"POST",body:JSON.stringify({token:resetToken,password:form.password.value,confirmation:form.confirmation.value})}); resetToken=null; showLogin("Đã đặt lại mật khẩu. Hãy đăng nhập bằng mật khẩu mới.","") }
    catch(err){ say(err.message); submit.disabled=false }
  }
}

async function loadBackendData() {
  const [apiProducts, apiInventory, apiOrders, apiEmployees, apiWarnings, apiCategories] =
    await Promise.all([
      apiFetch("/api/products"),
      apiFetch("/api/inventory").catch(() => []),
      apiFetch("/api/orders"),
      apiFetch("/api/employees").catch(() => null),
      apiFetch("/api/inventory/warnings").catch(() => null),
      apiFetch("/api/product-categories"),
    ])
  productCategories = apiCategories
  await loadRecipeStatus()
  products = apiProducts.map((p) => ({
    ...p,
    short: p.name.split(" ").slice(-2).join(" "),
    sold: 0,
  }))
  const warningById = new Map((apiWarnings || []).map((warning) => [warning.id, warning]))
  inventory = apiInventory.map((i) => {
    const row = {
      ...i,
      warning: warningById.get(i.id) || null,
      quantity: Number(i.quantity),
      minimumQuantity: Number(i.minimumQuantity),
      barQuantity: i.barQuantity == null ? null : Number(i.barQuantity),
      barMinimumQuantity: i.barMinimumQuantity == null ? null : Number(i.barMinimumQuantity),
    }
    row.storageLow = row.quantity <= row.minimumQuantity
    row.barLow = row.barQuantity != null && row.barMinimumQuantity != null && row.barQuantity <= row.barMinimumQuantity
    return row
  })
  orders = apiOrders.map((o) => [
    o.code || `#${o.id}`,
    o.orderType === "TAKEAWAY" ? "Mang đi" : "Tại quán",
    new Date(o.paidAt || o.createdAt).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" }),
    o.items.map((i) => `${i.displayLabel || i.productName} × ${i.quantity}`).join(", "),
    money(o.total),
    orderStatusLabel(o.status, o.paid, o.internalConfirmed, o.qrPaymentStatus),
    o.id,
    o.status,
    o.paymentMethod,
    o.paid,
    o.items,
    o.paidAt,
    o.cashierName,
    o.internalConfirmed,
    o.qrPaymentStatus,
    o.createdAt,
    o.internalConfirmedAt,
  ])
  if (apiEmployees) {
    const roleLabel = {
      MANAGER: "Quản lý",
      CASHIER: "Thu ngân",
      BARISTA: "Pha chế",
      SERVER: "Phục vụ",
    }
    employees = apiEmployees.map((e) => [
      e.fullName,
      e.fullName
        .split(" ")
        .map((word) => word[0])
        .slice(-2)
        .join(""),
      `Nhân viên ${roleLabel[e.role].toLowerCase()}`,
      roleLabel[e.role],
      "Theo lịch phân công",
      e.id,
      e.username,
      e.role,
      e.phone,
    ])
  }
  const badge = document.querySelector('.nav-item[data-page="orders"] i')
  if (badge) {
    const open = orders.filter((o) => !isLegacyOrder(o) && ["PENDING", "PREPARING"].includes(o[7])).length
    badge.textContent = open
    badge.hidden = !open
  }
  await loadDashboardStats(false)
  if (currentPage === "reports") await loadReport(false)
  if (currentPage === "ai") await loadAi(false)
  if (currentPage === "bar" || barArea) await loadBarArea(false)
  render()
}

// Công thức vừa lưu ở trang Công thức pha chế có hiệu lực ngay khi quay lại Bán hàng.
async function loadRecipeStatus() {
  try {
    const coverage = await apiFetch("/api/v1/recipes/coverage")
    recipeStatus = {}
    coverage.forEach((c) => c.sizes.forEach((z) => { recipeStatus[recipeKey(c.productId, z.size === "DEFAULT" ? null : z.size)] = z.status }))
  } catch (_) {
    recipeStatus = {}
  }
}

// Dashboard, Báo cáo và Trợ lý AI cùng dùng /api/reports/summary (StatsService ở backend).
async function loadDashboardStats(rerender = true) {
  if (!canSell()) return // Pha chế không xem doanh thu; API trả 403.
  try {
    dashboardStats = await apiFetch("/api/reports/summary?period=day")
    if (dashboardStats.stock) {
      const stockById = new Map(dashboardStats.stock.map((item) => [item.id, item]))
      inventory.forEach((item) => { if (stockById.has(item.id)) item.barLow = stockById.get(item.id).barLow })
    }
    // Số món bán hôm nay cho trang Thực đơn.
    products.forEach((p) => { p.sold = dashboardStats.topProducts.find((t) => t.productName === p.name)?.quantity || 0 })
  } catch (err) {
    showToast(`Không tải được số liệu tổng quan: ${err.message}`)
  }
  if (rerender && currentPage === "dashboard") render()
}

async function loadReport(rerender = true) {
  if (!canSell()) return
  try {
    reportStats = null
    if (rerender && currentPage === "reports") render()
    reportStats = await apiFetch(`/api/reports/summary?period=${encodeURIComponent(reportPeriod)}${reportDate ? `&date=${encodeURIComponent(reportDate)}` : ""}`)
  } catch (err) {
    showToast(`Không tải được báo cáo: ${err.message}`)
  }
  if (rerender && currentPage === "reports") render()
}

// Other devices can confirm QR while this screen remains open.
let summaryRefreshInFlight = false
setInterval(async () => {
  if (!usesBackend || !apiAuth || document.hidden || summaryRefreshInFlight || modal.classList.contains("show") || !["dashboard", "reports"].includes(currentPage)) return
  if (["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName)) return
  const page = currentPage, period = reportPeriod, date = reportDate
  summaryRefreshInFlight = true
  try {
    const path = page === "dashboard" ? "/api/reports/summary?period=day" : `/api/reports/summary?period=${encodeURIComponent(period)}${date ? `&date=${encodeURIComponent(date)}` : ""}`
    const fresh = await apiFetch(path)
    if (currentPage !== page || (page === "reports" && (period !== reportPeriod || date !== reportDate)) || modal.classList.contains("show")) return
    const previous = page === "dashboard" ? dashboardStats : reportStats
    const stable = (s) => { if (!s) return ""; const { generatedAt, ...rest } = s; return JSON.stringify(rest) }
    if (stable(previous) !== stable(fresh)) {
      if (page === "dashboard") dashboardStats = fresh; else reportStats = fresh
      const scroll = window.scrollY
      render()
      window.scrollTo(0, scroll)
    }
  } catch (_) { /* Existing data remains visible; the next poll retries. */ }
  finally { summaryRefreshInFlight = false }
}, 5000)

// Vẽ lại trang AI nhưng giữ vị trí cuộn của trang, và cuộn khung chat xuống tin mới nhất (render() mặc định cuộn lên đầu).
function renderAiKeepScroll() {
  const y = window.scrollY
  render()
  window.scrollTo({ top: y })
  const log = document.querySelector("#aiLog")
  if (log) log.scrollTop = log.scrollHeight
}

async function loadAi(rerender = true) {
  try {
    const [status, history] = await Promise.all([apiFetch("/api/ai/status"), apiFetch("/api/ai/history")])
    aiStatus = status
    aiMessages = history
  } catch (err) {
    showToast(`Không tải được Trợ lý AI: ${err.message}`)
  }
  if (rerender && currentPage === "ai") {
    // Loading history must not erase a question typed while the request was pending.
    const draft = document.querySelector("#aiInput")?.value || ""
    renderAiKeepScroll()
    const input = document.querySelector("#aiInput")
    if (input && !aiBusy) input.value = draft
  }
}

async function sendAiMessage(event) {
  event.preventDefault()
  if (aiBusy) return
  const input = event.currentTarget.elements.namedItem("message")
  const message = input.value.trim()
  if (!message) return
  if (!usesBackend || !apiAuth) return showToast("Vui lòng đăng nhập để dùng Trợ lý AI.")
  aiBusy = true
  aiMessages.push({ sender: "USER", status: "OK", content: message, createdAt: new Date().toISOString() })
  renderAiKeepScroll()
  try {
    const result = await apiFetch("/api/ai/chat", { method: "POST", body: JSON.stringify({ message }) })
    aiMessages.pop()
    aiMessages.push(result.question, result.answer)
    if (aiStatus) aiStatus.remainingToday = result.remainingToday
    aiStatus = await apiFetch("/api/ai/status").catch(() => aiStatus)
  } catch (err) {
    aiMessages.push({ sender: "ASSISTANT", status: "ERROR", content: err.message, createdAt: new Date().toISOString() })
  } finally {
    aiBusy = false
    if (currentPage === "ai") renderAiKeepScroll()
  }
}

const statusUpdating = new Set()
async function updateOrderStatus(id, status) {
  const labels = ORDER_STATUS_LABEL
  // Chặn bấm lặp khi request trước chưa xong (máy chủ cũng khóa dòng đơn, trừ nguyên liệu đúng 1 lần).
  if (statusUpdating.has(id)) return
  statusUpdating.add(id)
  try {
    if (usesBackend && !apiAuth) {
      showLogin("Đăng nhập BeanFlow một lần để cập nhật trạng thái đơn hàng.")
      return
    }
    if (usesBackend) {
      // The existing BeanFlow session is automatically sent by apiFetch.
      // Nguyên liệu đã được trừ ở khu pha chế ngay khi thanh toán; đổi trạng thái không đụng tới kho.
      await apiFetch(
        `/api/orders/${id}/status?status=${encodeURIComponent(status)}`,
        { method: "PATCH" },
      )
      await loadBackendData()
    } else {
      return showToast("Chưa kết nối hệ thống.")
    }
    showToast(status === "COMPLETED"
      ? `Đơn đã Hoàn thành. Đã trừ nguyên liệu tại Khu pha chế theo công thức.`
      : `Đã cập nhật đơn sang “${labels[status]}”.`)
  } catch (err) {
    if (err.shortages?.length) showShortageModal(err.shortages, "Khu pha chế không đủ nguyên liệu", "Chưa hoàn thành đơn, chưa trừ nguyên liệu. Hãy xuất thêm từ Quản lý kho rồi bấm Hoàn thành lại.")
    else showToast(err.message)
    if (usesBackend) await loadBackendData().catch(() => {})
  } finally {
    statusUpdating.delete(id)
  }
}

// Tải phiếu thanh toán từ dữ liệu đơn đã lưu trong PostgreSQL.
// Chỉ gọi sau khi backend xác nhận giao dịch thành công.
function showInvoiceRetry(order, error) {
  showModal(`<h2>Đã thanh toán đơn ${escapeHtml(order.code)}</h2><p class="modal-subtitle">Đơn và doanh thu đã được ghi nhận, nhưng tải bill PDF thất bại: ${escapeHtml(error.message)}</p><p class="setting-note">Bấm "Tải lại bill" chỉ tải lại PDF của đơn này – không thanh toán lại, không tạo đơn mới.</p><div class="modal-actions"><button class="outline-btn" data-close-modal>Đóng</button><button class="primary-btn" id="retryInvoice">Tải lại bill</button></div>`)
  modalContent.querySelector("#retryInvoice")?.addEventListener("click", async (event) => {
    event.currentTarget.disabled = true
    try {
      await downloadPaidInvoiceAutomatically(order.id, order.code)
      closeModal()
      showToast(`Đã tải bill PDF đơn ${order.code}.`)
    } catch (err) {
      showInvoiceRetry(order, err)
    }
  })
}

function showInternalReceiptRetry(order, error) {
  showModal(`<h2>Đã xác nhận nội bộ</h2><p>Chưa tải được chứng từ: ${escapeHtml(error.message)}. Không xác nhận đã nhận tiền ngân hàng.</p><div class="modal-actions"><button class="outline-btn" data-close-modal>Đóng</button><button class="primary-btn" id="retryInternalReceipt">Tải lại chứng từ</button></div>`)
  modalContent.querySelector("#retryInternalReceipt")?.addEventListener("click", async () => {
    try { await downloadPaidInvoiceAutomatically(order.id, order.code, true); closeModal() }
    catch (err) { showInternalReceiptRetry(order, err) }
  })
}

async function downloadPaidInvoiceAutomatically(orderId, orderCode, internal = false) {
  const urlPath = internal ? `/api/internal-qr/receipts/${encodeURIComponent(orderId)}` : `/api/v1/invoices/${encodeURIComponent(orderId)}/pdf`
  const response = await fetch(urlPath, {
    headers: CSRF_HEADER,
    cache: "no-store",
  })
  if (!response.ok) {
    const error = await response.json().catch(() => ({}))
    throw new Error(error.message || `Không thể xuất hóa đơn PDF (HTTP ${response.status}).`)
  }
  const blob = await response.blob()
  if (blob.type && !blob.type.includes("pdf")) {
    throw new Error("Máy chủ trả về tệp không phải PDF.")
  }
  const url = URL.createObjectURL(new Blob([blob], { type: "application/pdf" }))
  try {
    const link = document.createElement("a")
    link.href = url
    link.download = `${String(orderCode || `BF-${orderId}`).replace(/[^a-zA-Z0-9_-]/g, "_")}.pdf`
    document.body.appendChild(link)
    link.click()
    link.remove()
  } finally {
    // Giữ blob URL đủ lâu để trình duyệt hoàn tất tải file.
    setTimeout(() => URL.revokeObjectURL(url), 120000)
  }
}

let checkoutInProgress = false
// Tổng quan / Báo cáo opened on another screen: refresh figures every 30 s while visible (not while typing).
setInterval(async () => {
  if (!usesBackend || !apiAuth || document.visibilityState !== "visible" || !["dashboard", "reports"].includes(currentPage)) return
  if (document.activeElement?.matches?.("input, select, textarea")) return
  try { await loadDashboardStats(false); if (currentPage === "reports") await loadReport(false); render() } catch (_) {}
}, 30000)
async function startInternalQr() {
  if (checkoutInProgress || !internalQrEnabled) return
  if (cart.find(item => hasSizes(item) && !item.sizeLabel)) return showToast("Vui lòng chọn size cho từng món.")
  checkoutInProgress = true
  const button = modalContent.querySelector("#startInternalQr")
  if (button) button.disabled = true
  try {
    if (!checkoutKey) checkoutKey = crypto.randomUUID()
    const result = await apiFetch("/api/internal-qr/requests", { method: "POST", body: JSON.stringify({
      idempotencyKey: checkoutKey,
      cart: { orderType, note: null, items: cart.map(item => ({ productId: item.id, quantity: item.qty, sizeLabel: item.sizeLabel || null })) },
    }) })
    const total = cart.reduce((sum, item) => sum + item.price * item.qty, 0)
    await loadBackendData().catch(() => {})
    showBankQrModal({ id: result.orderId, code: result.orderCode, amount: total }, true)
  } catch (err) { showToast(err.message) }
  finally { checkoutInProgress = false; if (button?.isConnected) button.disabled = false }
}
// Bank QR (owner-supplied image). Staff confirm after checking the bank account, or cancel the payment.
async function showBankQrModal(order, clearCart) {
  let amount = order.amount
  if (amount == null) { try { amount = (await apiFetch(`/api/internal-qr/orders/${order.id}`)).amount } catch (err) { return showToast(err.message) } }
  const imageResponse = await fetch("/api/internal-qr/bank-qr.png", { headers: CSRF_HEADER, cache: "no-store" }).catch(() => null)
  const qrUrl = imageResponse?.ok ? URL.createObjectURL(await imageResponse.blob()) : ""
  showModal(`<h2>Chuyển khoản QR</h2><p>Đơn <b>${escapeHtml(order.code)}</b></p><p>Số tiền cần chuyển: <b style="font-size:1.4em">${money(Number(amount))}</b></p>${qrUrl ? `<img class="qr-payment-image" src="${escapeHtml(qrUrl)}" alt="Mã QR ngân hàng" style="width:300px;max-width:100%;display:block;margin:8px auto;image-rendering:pixelated" />` : `<p class="inventory-alert">Không tải được ảnh QR.</p>`}<p class="setting-note">Khách quét mã bằng ứng dụng ngân hàng và nhập đúng số tiền ${money(Number(amount))}. Chỉ bấm xác nhận sau khi đã kiểm tra tiền vào tài khoản.</p><div class="modal-actions"><button class="outline-btn" id="cancelBankQr">Hủy thanh toán</button><button class="primary-btn" id="confirmBankQr">Xác nhận đã nhận tiền</button></div>`)
  const confirmBtn = modalContent.querySelector("#confirmBankQr"), cancelBtn = modalContent.querySelector("#cancelBankQr")
  const lock = (v) => { confirmBtn.disabled = v; cancelBtn.disabled = v }
  confirmBtn.addEventListener("click", async () => {
    if (confirmBtn.disabled) return
    lock(true)
    if (!(await confirmBeanFlow({ title: "Xác nhận đã nhận tiền", message: `Đơn ${order.code} • ${money(Number(amount))}. Chỉ xác nhận khi tiền đã vào tài khoản ngân hàng.`, action: "Đã nhận tiền" }))) return lock(false)
    try {
      const state = await apiFetch(`/api/internal-qr/orders/${order.id}/confirm`, { method: "POST" })
      if (state.status !== "CONFIRMED_INTERNAL") { showToast(state.status === "EXPIRED" ? "Giao dịch đã hết hạn." : "Giao dịch đã hủy, không thể xác nhận."); lock(false); return }
      if (clearCart) { cart = []; checkoutKey = null }
      if (qrUrl) URL.revokeObjectURL(qrUrl)
      closeModal()
      reportStats = null
      await Promise.all([loadDashboardStats(true), currentPage === "reports" ? loadReport(true) : null, loadBackendData()])
      try { await downloadPaidInvoiceAutomatically(order.id, order.code, true); showToast(`Đã xác nhận nhận tiền đơn ${order.code} (Chờ pha chế) và xuất bill PDF.`) }
      catch (err) { showInternalReceiptRetry({ id: order.id, code: order.code }, err) }
    } catch (err) { showToast(err.message); lock(false) }
  })
  cancelBtn.addEventListener("click", async () => {
    if (cancelBtn.disabled) return
    lock(true)
    if (!(await confirmBeanFlow({ title: "Hủy thanh toán", message: `Hủy thanh toán QR của đơn ${order.code} (${money(Number(amount))})? Không ghi nhận doanh thu, không xuất bill.`, action: "Hủy thanh toán" }))) return lock(false)
    try {
      await apiFetch(`/api/internal-qr/orders/${order.id}/cancel`, { method: "POST" })
      if (clearCart) checkoutKey = null
      if (qrUrl) URL.revokeObjectURL(qrUrl)
      closeModal()
      await loadBackendData()
      showToast(`Đã hủy thanh toán đơn ${order.code}. Có thể chọn lại phương thức thanh toán.`)
    } catch (err) { showToast(err.message); lock(false) }
  })
}
async function completeCheckout() {
  if (checkoutInProgress) return
  if (selectedPaymentMethod === "QR") return startInternalQr()
  // Không được tạo đơn hay thanh toán nếu chưa chọn phương thức hợp lệ.
  if (!["CASH", "QR"].includes(selectedPaymentMethod)) {
    showToast("Vui lòng chọn Tiền mặt hoặc Chuyển khoản trước khi xác nhận.")
    return
  }
  if (selectedPaymentMethod === "QR" && !getSettings("qr", { enabled: true }).enabled) {
    showToast("Phương thức thanh toán QR đang tạm tắt.")
    return
  }
  if (!usesBackend) {
    showToast("Chưa kết nối hệ thống. Không thể xác nhận thanh toán khi backend chưa hoạt động.")
    return
  }
  // Món nước bắt buộc có size trước khi thanh toán.
  const missingSize = cart.find((item) => hasSizes(item) && !item.sizeLabel)
  if (missingSize) {
    showToast(`Vui lòng chọn size cho món ${missingSize.name}.`)
    return
  }
  const checkoutTotal = cart.reduce((sum, item) => sum + item.price * item.qty, 0)
  const methodLabel = selectedPaymentMethod === "CASH" ? "Tiền mặt" : "Chuyển khoản QR"
  const itemCount = cart.reduce((sum, item) => sum + item.qty, 0)
  checkoutInProgress = true
  const confirmed = await confirmBeanFlow({
    title: "Xác nhận thanh toán",
    message: `${itemCount} món • ${methodLabel} • Tổng cộng ${money(checkoutTotal)}. Khi thanh toán thành công, hệ thống tạo đơn (Chờ pha chế) và xuất bill PDF.`,
    action: "Xác nhận & xuất bill",
  })
  if (!confirmed) {
    checkoutInProgress = false
    return
  }
  const button = modalContent.querySelector("#confirmPayment")
  if (button) button.disabled = true
  // Khóa idempotency giữ nguyên khi bấm lại sau lỗi mạng → máy chủ không tạo đơn/trừ kho lần hai.
  if (!checkoutKey) checkoutKey = (crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(36).slice(2)}`) + `-${selectedPaymentMethod}`
  const cartBody = {
    orderType,
    note: null,
    items: cart.map((item) => ({ productId: item.id, quantity: item.qty, sizeLabel: item.sizeLabel || null })),
  }
  try {
    const order = await apiFetch("/api/orders/checkout", {
        method: "POST",
        body: JSON.stringify({ ...cartBody, paymentMethod: "CASH", idempotencyKey: checkoutKey }),
      })
    // Đã thanh toán thành công trong PostgreSQL: tải bill PDF ngay.
    cart = []
    checkoutKey = null
    closeModal()
    // Refresh business data immediately; a slow PDF request must not delay revenue.
    // Doanh thu Dashboard/Báo cáo làm mới riêng, không phụ thuộc danh sách đơn/sản phẩm.
    reportStats = null
    const refresh = Promise.all([
      loadDashboardStats(true),
      currentPage === "reports" ? loadReport(true) : null,
      loadBackendData().catch((refreshError) => {
        showToast(`Đã ghi nhận đơn ${order.code}, nhưng danh sách chưa cập nhật: ${refreshError.message}`)
      }),
    ])
    try {
      await downloadPaidInvoiceAutomatically(order.id, order.code)
      showToast(`Thanh toán thành công. Đã tạo đơn ${order.code} (Chờ pha chế) và xuất bill PDF.`)
    } catch (invoiceError) {
      // Không thực hiện lại thanh toán khi chỉ bước xuất PDF bị lỗi: chỉ tải lại bill của đơn đã thanh toán.
      showInvoiceRetry(order, invoiceError)
    }
    await refresh
  } catch (err) {
    // Thất bại: không có đơn chính thức, không trừ kho. Lỗi nghiệp vụ (thiếu nguyên liệu…) cần tạo khóa mới khi thử lại.
    if (err.status && err.status < 500) checkoutKey = null
    if (err.shortages?.length) {
      showModal(`<h2>Khu pha chế không đủ nguyên liệu</h2><p class="modal-subtitle">Chưa thanh toán, chưa tạo đơn. "Có thể dùng" đã trừ lượng giữ chỗ cho đơn chờ pha chế. Vào Quản lý kho → "Xuất kho sang khu pha chế" rồi thử lại.</p><div class="table-card"><table><thead><tr><th>NGUYÊN LIỆU</th><th>CẦN</th><th>CÓ THỂ DÙNG</th><th>THIẾU</th></tr></thead><tbody>${err.shortages.map((x) => `<tr><td><b>${escapeHtml(x.name)}</b></td><td>${escapeHtml(x.required)} ${escapeHtml(x.unit)}</td><td>${escapeHtml(x.available)} ${escapeHtml(x.unit)}</td><td><b>${escapeHtml(x.missing)} ${escapeHtml(x.unit)}</b></td></tr>`).join("")}</tbody></table></div><div class="modal-actions"><button class="outline-btn" data-close-modal>Đóng</button></div>`)
    } else showToast(err.message)
  } finally {
    checkoutInProgress = false
    if (button?.isConnected) button.disabled = false
  }
}

async function saveProduct(event) {
  event.preventDefault()
  const form = Object.fromEntries(new FormData(event.currentTarget))
  const id = Number(event.currentTarget.dataset.id) || null
  const imageFile = event.currentTarget.elements.namedItem("imageFile").files[0]
  const removeImage = form.removeImage === "true"
  delete form.imageFile
  delete form.removeImage
  const sizePrices = {}
  const drink = isDrinkCategory(form.category)
  const fallbackSizes = defaultSizePrices(form.price)
  const sizeVolumes = {}
  for (const size of ["S", "M", "L"]) {
    const volume = String(form[`vol${size}`] ?? "").trim()
    if (drink) sizeVolumes[size] = volume !== "" ? Number(volume) : DEFAULT_SIZE_VOLUMES[size]
    delete form[`vol${size}`]
    const value = String(form[`size${size}`] ?? "").trim()
    // Món nước luôn đủ 3 size; ô trống lấy giá mặc định. Món bánh không lưu giá size.
    if (drink) sizePrices[size] = value !== "" ? Number(value) : fallbackSizes[size]
    delete form[`size${size}`]
  }
  if (drink) form.price = sizePrices.S // giá gốc của món nước = giá size S
  if (!(await confirmBeanFlow({
    title: id ? "Xác nhận sửa món" : "Xác nhận thêm món",
    message: id ? "Bạn có muốn lưu các thay đổi của món này không?" : "Bạn có muốn thêm món mới vào hệ thống không?",
    action: id ? "Lưu thay đổi" : "Thêm món",
  }))) return
  if (!usesBackend) {
    if (id)
      Object.assign(
        products.find((item) => item.id === id),
        { ...form, price: Number(form.price), sizePrices, sizeVolumes },
      )
    else
      products.push({
        id: Date.now(),
        ...form,
        price: Number(form.price),
        sizePrices,
        sizeVolumes,
        active: true,
        short: form.name,
        sold: 0,
      })
    closeModal()
    render()
    return showToast("Đã lưu thông tin món.")
  }
  try {
    const savedProduct = await apiFetch(id ? `/api/products/${id}` : "/api/products", {
      method: id ? "PUT" : "POST",
      body: JSON.stringify({
        ...form,
        price: Number(form.price),
        sizePrices,
        sizeVolumes,
        active: true,
      }),
    })
    try {
      if (imageFile) {
        const upload = new FormData(); upload.append("file", imageFile)
        await apiFetch(`/api/products/${savedProduct.id}/image`, { method: "POST", body: upload })
      } else if (removeImage && id) await apiFetch(`/api/products/${savedProduct.id}/image`, { method: "DELETE" })
    } catch (imageError) {
      closeModal(); await loadBackendData(); showToast(`Đã lưu món nhưng chưa lưu ảnh: ${imageError.message}. Hãy sửa món để thử lại.`); return
    }
    closeModal()
    await loadBackendData()
    showToast("Đã lưu thông tin món.")
  } catch (err) {
    showToast(err.message)
  }
}

async function deleteProduct(id) {
  if (!(await confirmBeanFlow({
    title: "Xác nhận xóa món",
    message: "Bạn có chắc chắn muốn xóa món này khỏi thực đơn? Thao tác này có thể ảnh hưởng đến dữ liệu liên quan.",
    action: "Xóa món",
    destructive: true,
  }))) return
  try {
    if (usesBackend) await apiFetch(`/api/products/${id}`, { method: "DELETE" })
    else products = products.filter((item) => item.id !== id)
    if (usesBackend) await loadBackendData()
    else render()
    showToast("Đã xóa món khỏi thực đơn.")
  } catch (err) {
    showToast(err.message)
  }
}

function isoToVnDate(value) {
  const m = /^([0-9]{4})-([0-9]{2})-([0-9]{2})$/.exec(String(value || ""))
  return m ? m[3] + "/" + m[2] + "/" + m[1] : ""
}
// "" -> null (không nhập); hợp lệ -> yyyy-MM-dd; sai định dạng/ngày không tồn tại -> undefined
function vnDateToIso(value) {
  const text = String(value || "").trim()
  if (!text) return null
  const m = /^([0-9]{1,2})[/]([0-9]{1,2})[/]([0-9]{4})$/.exec(text)
  if (!m) return undefined
  const d = Number(m[1]), mo = Number(m[2]), y = Number(m[3])
  const dt = new Date(Date.UTC(y, mo - 1, d))
  if (dt.getUTCFullYear() !== y || dt.getUTCMonth() !== mo - 1 || dt.getUTCDate() !== d) return undefined
  return y + "-" + String(mo).padStart(2, "0") + "-" + String(d).padStart(2, "0")
}
function bindVnDateInputs(form) {
  form.querySelectorAll("[data-vn-date]").forEach((input) => input.addEventListener("input", () => {
    const digits = input.value.replace(/[^0-9]/g, "").slice(0, 8)
    input.value = digits.length > 4 ? digits.slice(0, 2) + "/" + digits.slice(2, 4) + "/" + digits.slice(4)
      : digits.length > 2 ? digits.slice(0, 2) + "/" + digits.slice(2) : digits
  }))
}
async function saveIngredient(event) {
  event.preventDefault()
  const form = Object.fromEntries(new FormData(event.currentTarget))
  const id = Number(event.currentTarget.dataset.id) || null
  const original = id ? inventory.find(item => Number(item.id) === id) : null
  const expiryIso = vnDateToIso(form.nearestExpiryDate)
  if (expiryIso === undefined) return showToast("Hạn gần nhất không hợp lệ. Nhập theo dạng ngày/tháng/năm, ví dụ 31/12/2026.")
  const newCost = form.unitCost === "" ? null : Number(form.unitCost)
  const oldCost = original?.unitCost == null ? null : Number(original.unitCost)
  const costChanged = id && newCost !== oldCost
  if (costChanged && !String(form.costNote || "").trim()) return showToast("Vui lòng nhập căn cứ thay đổi giá vốn.")
  if (!(await confirmBeanFlow({
    title: id ? "Xác nhận sửa nguyên liệu" : "Xác nhận thêm nguyên liệu",
    message: id ? "Bạn có muốn lưu các thay đổi của nguyên liệu này không?" : "Bạn có muốn thêm nguyên liệu mới vào hệ thống không?",
    action: id ? "Lưu thay đổi" : "Thêm nguyên liệu",
  }))) return
  const payload = {
    ...form,
    quantity: Number(form.quantity),
    minimumQuantity: Number(form.minimumQuantity),
    barQuantity: form.barQuantity === "" ? null : Number(form.barQuantity),
    barMinimumQuantity: form.barMinimumQuantity === "" ? null : Number(form.barMinimumQuantity),
    unitCost: form.unitCost === "" ? null : Number(form.unitCost),
    nearestExpiryDate: expiryIso,
  }
  delete payload.costNote
  if (!usesBackend) return showToast("Chưa kết nối hệ thống.")
  try {
    const query = id ? `?${new URLSearchParams({ confirmed: "true", expectedUnitCost: oldCost == null ? "NULL" : String(oldCost), costNote: form.costNote || "" })}` : ""
    await apiFetch(
      id ? `/api/inventory/ingredients/${id}${query}` : "/api/inventory/ingredients",
      { method: id ? "PUT" : "POST", body: JSON.stringify(payload) },
    )
    await loadBackendData()
    closeModal()
    showToast("Đã lưu nguyên liệu.")
  } catch (err) {
    showToast(err.message)
  }
}

async function deleteIngredient(id) {
  if (!(await confirmBeanFlow({
    title: "Xác nhận xóa nguyên liệu",
    message: "Bạn có chắc chắn muốn xóa nguyên liệu này? Thao tác này có thể ảnh hưởng đến dữ liệu liên quan.",
    action: "Xóa nguyên liệu",
    destructive: true,
  }))) return
  try {
    if (usesBackend) {
      await apiFetch(`/api/inventory/ingredients/${id}`, { method: "DELETE" })
      await loadBackendData()
    } else return showToast("Chưa kết nối hệ thống.")
    showToast("Đã xóa nguyên liệu.")
  } catch (err) {
    showToast(err.message)
  }
}

async function saveStock(event, type, title) {
  event.preventDefault()
  const element = event.currentTarget
  if (element.dataset.saving === "true") return
  const form = Object.fromEntries(new FormData(element))
  const ingredientId = Number(form.ingredientId)
  const quantity = Number(form.quantity)
  if (!Number.isSafeInteger(ingredientId) || ingredientId <= 0 || !Number.isFinite(quantity) || quantity <= 0 || !/^\d+(?:\.\d{1,3})?$/.test(String(form.quantity)))
    return showToast("Hãy chọn nguyên liệu và nhập số lượng dương, tối đa 3 chữ số thập phân.")
  const expiryIso = vnDateToIso(form.expiryDate)
  if (expiryIso === undefined) return showToast("Hạn sử dụng không hợp lệ. Nhập theo dạng ngày/tháng/năm, ví dụ 31/12/2026.")
  if (!usesBackend) return showToast("Chưa kết nối hệ thống.")
  element.dataset.saving = "true"
  const submit = element.querySelector('[type="submit"]')
  if (submit) submit.disabled = true
  try {
    await apiFetch("/api/inventory/transactions", {
      method: "POST",
      body: JSON.stringify({
        ...form,
        type,
        ingredientId,
        quantity,
        expiryDate: expiryIso,
      }),
    })
    closeModal()
    await loadBackendData()
    showToast(`Đã tạo phiếu ${title.toLowerCase()} thành công.`)
  } catch (err) {
    showToast(err.message)
  } finally {
    delete element.dataset.saving
    if (submit) submit.disabled = false
  }
}

async function saveEmployee(event) {
  event.preventDefault()
  const form = Object.fromEntries(new FormData(event.currentTarget))
  const id = Number(event.currentTarget.dataset.id) || null
  if (!(await confirmBeanFlow({
    title: id ? "Xác nhận sửa nhân viên" : "Xác nhận thêm nhân viên",
    message: id ? "Bạn có muốn lưu các thay đổi của nhân viên này không?" : "Bạn có muốn thêm nhân viên mới vào hệ thống không?",
    action: id ? "Lưu thay đổi" : "Thêm nhân viên",
  }))) return
  if (!usesBackend) {
    const labels = {
      MANAGER: "Quản lý",
      CASHIER: "Thu ngân",
      BARISTA: "Pha chế",
      SERVER: "Phục vụ",
    }
    const row = [
      form.fullName,
      form.fullName
        .split(" ")
        .map((word) => word[0])
        .slice(-2)
        .join(""),
      `Nhân viên ${labels[form.role].toLowerCase()}`,
      labels[form.role],
      "Theo lịch phân công",
      id || Date.now(),
      form.username,
      form.role,
      form.phone,
    ]
    if (id)
      employees[
        employees.findIndex(
          (item, index) => Number(item[5] || index + 1) === id,
        )
      ] = row
    else employees.push(row)
    closeModal()
    render()
    return showToast("Đã lưu thông tin nhân viên.")
  }
  try {
    await apiFetch(id ? `/api/employees/${id}` : "/api/employees", {
      method: id ? "PUT" : "POST",
      body: JSON.stringify({ ...form, active: true }),
    })
    closeModal()
    await loadBackendData()
    showToast("Đã lưu thông tin nhân viên.")
  } catch (err) {
    showToast(err.message)
  }
}

async function deleteEmployee(id) {
  if (!(await confirmBeanFlow({
    title: "Xác nhận xóa nhân viên",
    message: "Bạn có chắc chắn muốn xóa nhân viên này? Thao tác này có thể ảnh hưởng đến dữ liệu liên quan.",
    action: "Xóa nhân viên",
    destructive: true,
  }))) return
  try {
    if (usesBackend) {
      await apiFetch(`/api/employees/${id}`, { method: "DELETE" })
      await loadBackendData()
    } else {
      employees = employees.filter(
        (item, index) => Number(item[5] || index + 1) !== id,
      )
      render()
    }
    showToast("Đã xóa nhân viên.")
  } catch (err) {
    showToast(err.message)
  }
}

