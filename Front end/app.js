const state = {
  menu: [],
  adminMenu: [],
  orders: [],
  cart: {},
  category: "All",
  student: JSON.parse(localStorage.getItem("campusbite_student") || "null"),
  admin: false,
  currentPanel: "student",
  authMode: "login"
};

const STATUS_FLOW = ["PENDING", "PREPARING", "READY", "COLLECTED"];

document.addEventListener("DOMContentLoaded", () => {
  bindEvents();
  syncStudentSessionUI();
  checkAdminSession().then(() => refreshAll());
  setInterval(refreshOrdersOnly, 4000);
});

function bindEvents() {
  document.getElementById("openAdminBtn").addEventListener("click", () => {
    document.getElementById("adminAuthMessage").textContent = "";
    document.getElementById("adminAuthModal").classList.remove("hidden");
  });
  document.getElementById("closeAdminAuthBtn").addEventListener("click", () => document.getElementById("adminAuthModal").classList.add("hidden"));
  document.getElementById("adminAuthForm").addEventListener("submit", handleAdminLogin);
  document.getElementById("adminLogoutBtn").addEventListener("click", logoutAdmin);
  document.getElementById("logoutBtn").addEventListener("click", logoutStudent);

  document.querySelectorAll("#categoryFilters .pill").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll("#categoryFilters .pill").forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      state.category = btn.dataset.cat;
      renderMenu();
    });
  });

  document.getElementById("placeOrderBtn").addEventListener("click", placeOrder);

  document.getElementById("openAuthBtn").addEventListener("click", () => {
    document.getElementById("authModal").classList.remove("hidden");
  });
  document.getElementById("closeAuthBtn").addEventListener("click", () => {
    document.getElementById("authModal").classList.add("hidden");
  });
  document.getElementById("switchLoginBtn").addEventListener("click", () => setAuthMode("login"));
  document.getElementById("switchRegisterBtn").addEventListener("click", () => setAuthMode("register"));
  document.getElementById("authForm").addEventListener("submit", handleAuthSubmit);

  document.getElementById("menuForm").addEventListener("submit", handleMenuSave);
  document.getElementById("clearMenuFormBtn").addEventListener("click", resetMenuForm);
}

function switchTab(tab) {
  if (tab === "admin" && !state.admin) return;
  const isAdmin = tab === "admin";
  state.currentPanel = tab;
  document.getElementById("studentView").classList.toggle("hidden", isAdmin);
  document.getElementById("adminView").classList.toggle("hidden", !isAdmin);
  refreshAll();
}

async function checkAdminSession() {
  try {
    const res = await fetch("/api/admin/status");
    const data = await res.json();
    state.admin = Boolean(data.authenticated);
    if (state.admin) {
      document.getElementById("openAdminBtn").classList.add("hidden");
      document.getElementById("adminLogoutBtn").classList.remove("hidden");
      switchTab("admin");
    }
  } catch (_) { state.admin = false; }
}

async function handleAdminLogin(e) {
  e.preventDefault();
  const res = await fetch("/api/admin/login", {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: document.getElementById("adminUsername").value.trim(), password: document.getElementById("adminPassword").value })
  });
  const data = await res.json();
  if (!res.ok) {
    document.getElementById("adminAuthMessage").textContent = data.error || "Admin sign-in failed";
    return;
  }
  state.admin = true;
  document.getElementById("adminAuthForm").reset();
  document.getElementById("adminAuthModal").classList.add("hidden");
  document.getElementById("openAdminBtn").classList.add("hidden");
  document.getElementById("adminLogoutBtn").classList.remove("hidden");
  switchTab("admin");
}

async function logoutAdmin() {
  await fetch("/api/admin/logout", { method: "POST" });
  state.admin = false;
  document.getElementById("adminLogoutBtn").classList.add("hidden");
  document.getElementById("openAdminBtn").classList.remove("hidden");
  switchTab("student");
}

function logoutStudent() {
  state.student = null;
  localStorage.removeItem("campusbite_student");
  document.getElementById("orderStudentName").value = "";
  document.getElementById("orderRollNo").value = "";
  syncStudentSessionUI();
  refreshOrdersOnly();
}

function setAuthMode(mode) {
  state.authMode = mode;
  const isReg = mode === "register";
  document.getElementById("authTitle").textContent = isReg ? "Student Register" : "Student Login";
  document.getElementById("switchLoginBtn").classList.toggle("active", !isReg);
  document.getElementById("switchRegisterBtn").classList.toggle("active", isReg);
  document.getElementById("authName").classList.toggle("hidden", !isReg);
  document.getElementById("authMessage").textContent = "";
}

function syncStudentSessionUI() {
  const badge = document.getElementById("studentSessionBadge");
  if (state.student) {
    document.getElementById("logoutBtn").classList.remove("hidden");
    badge.textContent = `${state.student.name} (${state.student.rollNo})`;
    document.getElementById("orderStudentName").value = state.student.name;
    document.getElementById("orderRollNo").value = state.student.rollNo;
  } else {
    document.getElementById("logoutBtn").classList.add("hidden");
    badge.textContent = "Guest Student";
  }
}

async function handleAuthSubmit(e) {
  e.preventDefault();
  const payload = {
    mode: state.authMode,
    name: document.getElementById("authName").value.trim(),
    rollNo: document.getElementById("authRollNo").value.trim(),
    password: document.getElementById("authPassword").value
  };
  const res = await fetch("/api/auth", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload)
  });
  const data = await res.json();
  if (!res.ok) {
    document.getElementById("authMessage").textContent = data.error || "Authentication failed";
    return;
  }
  state.student = data;
  localStorage.setItem("campusbite_student", JSON.stringify(data));
  syncStudentSessionUI();
  document.getElementById("authModal").classList.add("hidden");
  document.getElementById("authForm").reset();
  refreshOrdersOnly();
}

async function refreshAll() {
  const tasks = [loadMenu(), refreshOrdersOnly()];
  if (state.admin) tasks.push(loadAdminMenu(), loadStats());
  await Promise.all(tasks);
}

async function refreshOrdersOnly() {
  const tasks = [loadOrders()];
  if (state.admin) tasks.push(loadStats());
  await Promise.all(tasks);
}

async function loadMenu() {
  const res = await fetch("/api/menu");
  state.menu = await res.json();
  renderMenu();
  renderCart();
}

async function loadAdminMenu() {
  const res = await fetch("/api/menu?true");
  state.adminMenu = await res.json();
  renderAdminMenu();
}

async function loadOrders() {
  const rollNo = state.admin ? "" : (state.student?.rollNo || document.getElementById("orderRollNo").value.trim() || "GUEST");
  const res = await fetch(rollNo ? `/api/orders?rollNo=${encodeURIComponent(rollNo)}` : "/api/orders");
  if (!res.ok) return;
  state.orders = await res.json();
  renderLiveQueue();
  renderAdminOrders();
  renderOrderHistory();
}

async function loadStats() {
  if (!state.admin) return;
  const res = await fetch("/api/stats");
  const stats = await res.json();
  document.getElementById("statDailyOrders").textContent = stats.dailyOrders ?? 0;
  document.getElementById("statTotalSales").textContent = `₹${Number(stats.totalSales || 0).toFixed(2)}`;
}

function renderMenu() {
  const grid = document.getElementById("menuGrid");
  const filtered = state.menu.filter(
    (item) => state.category === "All" || item.category === state.category
  );

  if (!filtered.length) {
    grid.innerHTML = `<p class="muted">No available items in this category.</p>`;
    return;
  }

  grid.innerHTML = filtered
    .map((item) => {
      const qty = state.cart[item.id]?.qty || 0;
      return `
        <div class="card food-card">
          <div>
            <div class="food-top">
              <div class="food-emoji">${item.emoji}</div>
              <span class="tag-peach">${item.prepTime} min</span>
            </div>
            <div class="food-name">${escapeHtml(item.name)}</div>
            <div class="muted">${escapeHtml(item.category)}</div>
          </div>
          <div class="food-meta">
            <span class="price-tag">₹${Number(item.price).toFixed(0)}</span>
            <div class="qty-box">
              <button class="qty-btn" onclick="changeQty(${item.id}, -1)">-</button>
              <span>${qty}</span>
              <button class="qty-btn" onclick="changeQty(${item.id}, 1)">+</button>
            </div>
          </div>
        </div>
      `;
    })
    .join("");
}

function changeQty(itemId, delta) {
  const item = state.menu.find((m) => m.id === itemId);
  if (!item) return;
  const currentQty = state.cart[itemId]?.qty || 0;
  const nextQty = Math.max(0, currentQty + delta);
  if (nextQty === 0) {
    delete state.cart[itemId];
  } else {
    state.cart[itemId] = { item, qty: nextQty };
  }
  renderMenu();
  renderCart();
}

function renderCart() {
  const list = document.getElementById("cartItemsList");
  const entries = Object.values(state.cart);

  if (!entries.length) {
    list.innerHTML = `<p class="muted">Your cart is empty. Use + to add food items.</p>`;
    document.getElementById("cartPrepTime").textContent = "0 mins";
    document.getElementById("cartTotal").textContent = "₹0.00";
    return;
  }

  let total = 0;
  let maxPrep = 0;

  list.innerHTML = entries
    .map(({ item, qty }) => {
      const lineTotal = item.price * qty;
      total += lineTotal;
      maxPrep = Math.max(maxPrep, item.prepTime);
      return `
        <div class="cart-row">
          <span>${item.emoji} ${escapeHtml(item.name)} × ${qty}</span>
          <strong>₹${lineTotal.toFixed(0)}</strong>
        </div>
      `;
    })
    .join("");

  document.getElementById("cartPrepTime").textContent = `${maxPrep} mins`;
  document.getElementById("cartTotal").textContent = `₹${total.toFixed(2)}`;
}

async function placeOrder() {
  const entries = Object.values(state.cart);
  if (!entries.length) {
    alert("Add at least one food item to your cart first.");
    return;
  }
  const studentName = document.getElementById("orderStudentName").value.trim() || "Student";
  const rollNo = document.getElementById("orderRollNo").value.trim() || "GUEST";
  const itemsSummary = entries.map(({ item, qty }) => `${item.name} × ${qty}`).join(", ");
  const total = entries.reduce((sum, { item, qty }) => sum + item.price * qty, 0);

  const res = await fetch("/api/orders", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ studentName, rollNo, itemsSummary, total })
  });
  const data = await res.json();
  if (res.ok) {
    state.cart = {};
    renderMenu();
    renderCart();
    const banner = document.getElementById("lastTokenBanner");
    banner.classList.remove("hidden");
    banner.textContent = `Order Confirmed! Token: ${data.token} (${data.status})`;
    refreshOrdersOnly();
  }
}

function renderLiveQueue() {
  const tbody = document.getElementById("liveQueueBody");
  const active = state.orders.filter((o) => o.status !== "COLLECTED");
  if (!active.length) {
    tbody.innerHTML = `<tr><td colspan="4" class="muted">No active orders in queue.</td></tr>`;
    return;
  }
  tbody.innerHTML = active
    .map(
      (o) => `
      <tr>
        <td><strong>${escapeHtml(o.token)}</strong></td>
        <td>${escapeHtml(o.items)}</td>
        <td>${escapeHtml(o.studentName)}</td>
        <td><span class="status-badge status-${o.status}">${o.status}</span></td>
      </tr>
    `
    )
    .join("");
}

function renderOrderHistory() {
  const container = document.getElementById("orderHistoryList");
  const rollNo = (state.student?.rollNo || document.getElementById("orderRollNo").value || "").trim();
  const mine = rollNo
    ? state.orders.filter((o) => o.rollNo.toLowerCase() === rollNo.toLowerCase()).reverse()
    : state.orders.slice(-5).reverse();

  if (!mine.length) {
    container.innerHTML = `<p class="muted">No previous orders found yet.</p>`;
    return;
  }

  container.innerHTML = mine
    .map(
      (o) => `
      <div class="history-item">
        <div>
          <strong>${escapeHtml(o.token)}</strong> — ${escapeHtml(o.items)}
          <div class="muted">₹${Number(o.total).toFixed(2)}</div>
        </div>
        <span class="status-badge status-${o.status}">${o.status}</span>
      </div>
    `
    )
    .join("");
}

function renderAdminOrders() {
  const tbody = document.getElementById("adminOrdersBody");
  if (!state.orders.length) {
    tbody.innerHTML = `<tr><td colspan="5" class="muted">No orders yet.</td></tr>`;
    return;
  }

  tbody.innerHTML = state.orders
    .map((o) => {
      const idx = STATUS_FLOW.indexOf(o.status);
      const nextStatus = idx >= 0 && idx < STATUS_FLOW.length - 1 ? STATUS_FLOW[idx + 1] : null;
      return `
        <tr>
          <td><strong>${escapeHtml(o.token)}</strong></td>
          <td>${escapeHtml(o.items)}</td>
          <td>₹${Number(o.total).toFixed(0)}</td>
          <td><span class="status-badge status-${o.status}">${o.status}</span></td>
          <td>
            ${
              nextStatus
                ? `<button class="btn-small" onclick="updateOrderStatus('${o.token}', '${nextStatus}')">→ ${nextStatus}</button>`
                : `<span class="muted">Done</span>`
            }
          </td>
        </tr>
      `;
    })
    .join("");
}

async function updateOrderStatus(token, status) {
  await fetch("/api/orders", {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ token, status })
  });
  refreshOrdersOnly();
}

function renderAdminMenu() {
  const tbody = document.getElementById("adminMenuBody");
  tbody.innerHTML = state.adminMenu
    .map(
      (item) => `
      <tr>
        <td>${item.emoji} <strong>${escapeHtml(item.name)}</strong></td>
        <td>${escapeHtml(item.category)}</td>
        <td>₹${Number(item.price).toFixed(0)}</td>
        <td>${item.available ? "Available" : "Unavailable"}</td>
        <td>
          <button class="btn-small" onclick="editMenuItem(${item.id})">Edit</button>
          <button class="btn-small" onclick="deleteMenuItem(${item.id})">Delete</button>
        </td>
      </tr>
    `
    )
    .join("");
}

function editMenuItem(id) {
  const item = state.adminMenu.find((m) => m.id === id);
  if (!item) return;
  document.getElementById("editItemId").value = item.id;
  document.getElementById("menuName").value = item.name;
  document.getElementById("menuCategory").value = item.category;
  document.getElementById("menuEmoji").value = item.emoji;
  document.getElementById("menuPrice").value = item.price;
  document.getElementById("menuPrep").value = item.prepTime;
  document.getElementById("menuAvailable").checked = Boolean(item.available);
}

function resetMenuForm() {
  document.getElementById("editItemId").value = "";
  document.getElementById("menuForm").reset();
  document.getElementById("menuEmoji").value = "🥪";
  document.getElementById("menuAvailable").checked = true;
}

async function handleMenuSave(e) {
  e.preventDefault();
  const id = document.getElementById("editItemId").value;
  const payload = {
    id: id ? Number(id) : 0,
    name: document.getElementById("menuName").value.trim(),
    category: document.getElementById("menuCategory").value,
    emoji: document.getElementById("menuEmoji").value.trim() || "🍽️",
    price: Number(document.getElementById("menuPrice").value),
    prepTime: Number(document.getElementById("menuPrep").value),
    available: document.getElementById("menuAvailable").checked
  };

  await fetch("/api/menu", {
    method: id ? "PUT" : "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload)
  });

  resetMenuForm();
  refreshAll();
}

async function deleteMenuItem(id) {
  await fetch(`/api/menu?id=${id}`, { method: "DELETE" });
  refreshAll();
}

function escapeHtml(str) {
  return String(str || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}
