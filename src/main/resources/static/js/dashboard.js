/**
 * JavaScript код для панели управления
 */

const DASHBOARD_STATUS_LABELS = {
    NEW: 'Новый',
    IN_PROGRESS: 'В работе',
    WAITING_FOR_PARTS: 'Ожидание деталей',
    READY: 'Готов',
    COMPLETED: 'Завершён',
    CANCELLED: 'Отменён'
};

function getStatusLabel(status) {
    return DASHBOARD_STATUS_LABELS[status] || status || 'Новый';
}

/** Диапазон дат для карточек «Выручка/Оплачено за период» — см. #statsPeriod. */
function statsPeriodRange() {
    const period = document.getElementById('statsPeriod')?.value || 'month';
    const now = new Date();

    if (period === 'custom') {
        const fromVal = document.getElementById('statsFromDate')?.value;
        const toVal = document.getElementById('statsToDate')?.value;
        const from = fromVal ? new Date(fromVal + 'T00:00:00') : new Date(now.getTime() - 30 * 86400000);
        const to = toVal ? new Date(toVal + 'T23:59:59.999') : now;
        return { from, to: to < from ? from : to };
    }

    let from;
    if (period === 'today') { from = new Date(now); from.setHours(0, 0, 0, 0); }
    else if (period === 'week') { from = new Date(now.getTime() - 7 * 86400000); }
    else if (period === 'month') { from = new Date(now.getTime() - 30 * 86400000); }
    else { from = new Date(2000, 0, 1); } // 'all'
    return { from, to: now };
}

/** Показать/скрыть выбор дат при переключении #statsPeriod на «Свой период». */
function onStatsPeriodChange() {
    const period = document.getElementById('statsPeriod')?.value;
    const customBox = document.getElementById('statsCustomRange');
    if (!customBox) return;

    if (period === 'custom') {
        customBox.hidden = false;
        const fromInput = document.getElementById('statsFromDate');
        const toInput = document.getElementById('statsToDate');
        // Подставляем стартовый диапазон (последние 30 дней), дальше пользователь правит сам.
        if (fromInput && toInput && !fromInput.value && !toInput.value) {
            const now = new Date();
            const from = new Date(now.getTime() - 30 * 86400000);
            toInput.value = toDateInputValue(now);
            fromInput.value = toDateInputValue(from);
        }
        return; // ждём, пока нажмут «Показать»
    }

    customBox.hidden = true;
    refreshPeriodStats();
}

function toDateInputValue(date) {
    const y = date.getFullYear();
    const m = String(date.getMonth() + 1).padStart(2, '0');
    const d = String(date.getDate()).padStart(2, '0');
    return `${y}-${m}-${d}`;
}

// Загрузить статистику при загрузке страницы
document.addEventListener('DOMContentLoaded', () => {
    loadDashboardData();
    loadReminders();
    setupReminderClientAutocomplete();
    // Обновлять статистику каждые 30 секунд
    setInterval(() => { loadDashboardData(); loadReminders(); }, 30000);
});

// ===== Напоминания =====

let reminderClientId = null;
let reminderClientAc = null;

function setupReminderClientAutocomplete() {
    const input = document.getElementById('reminderClientSearch');
    const menu = document.getElementById('reminderClientComboMenu');
    if (!input || !menu || !window.Autocomplete) return;

    reminderClientAc = Autocomplete.attach(input, {
        menu,
        minChars: 0,
        emptyText: 'Клиенты не найдены',
        getItems: async (query) => {
            const list = query ? await ClientAPI.search(query) : await ClientAPI.getActive();
            return (list || []).slice(0, 20).map(c => ({
                id: c.id,
                label: c.name,
                sublabel: c.phone || '',
                data: c
            }));
        },
        onSelect: (item) => {
            selectReminderClient(item.data);
            reminderClientAc.close();
        }
    });
}

function selectReminderClient(client) {
    reminderClientId = client.id;
    const box = document.getElementById('reminderClientChosen');
    box.innerHTML =
        `<strong>${escHtmlD(client.name)}</strong>` +
        (client.phone ? `<span class="combo-chosen-phone">· ${escHtmlD(client.phone)}</span>` : '') +
        `<button type="button" title="Сбросить" onclick="clearReminderClient()">&times;</button>`;
    box.hidden = false;

    const search = document.getElementById('reminderClientSearch');
    search.value = '';
    search.hidden = true;

    const textEl = document.getElementById('newReminderText');
    if (textEl && !textEl.value.trim()) textEl.value = `Перезвонить клиенту ${client.name}`;
}

function clearReminderClient() {
    reminderClientId = null;
    document.getElementById('reminderClientChosen').hidden = true;
    const search = document.getElementById('reminderClientSearch');
    search.hidden = false;
    search.value = '';
}

async function loadReminders() {
    try {
        const r = await fetch('/api/reminders', { cache: 'no-store' });
        if (!r.ok) return;
        const data = await r.json();
        const reminders = Array.isArray(data.reminders) ? data.reminders : [];
        const stale = Array.isArray(data.staleOrders) ? data.staleOrders : [];

        const count = reminders.length + stale.length;
        document.getElementById('reminderCount').textContent = count ? `(${count})` : '';

        const staleBlock = document.getElementById('staleOrdersBlock');
        const staleUl = document.getElementById('staleOrders');
        if (stale.length) {
            staleBlock.style.display = 'block';
            staleUl.innerHTML = stale.map(s => `
                <li>
                  <a href="/orders" style="color:var(--c-primary);text-decoration:none;">№ ${escHtmlD(s.orderNumber || s.orderId)}</a>
                  — ${escHtmlD(s.clientName || '')}
                  <span style="color:var(--c-muted);">· лежит с ${fmtDateD(s.since)}</span>
                </li>`).join('');
        } else {
            staleBlock.style.display = 'none';
        }

        const list = document.getElementById('reminderList');
        list.innerHTML = reminders.length ? reminders.map(x => `
            <li style="display:flex;align-items:center;gap:8px;">
              <button class="btn btn-sm btn-secondary" title="Выполнено" onclick="doneReminder(${x.id})">✓</button>
              <button class="btn btn-sm btn-secondary" title="Удалить" onclick="deleteReminder(${x.id})">🗑</button>
              <span>${escHtmlD(x.text)}${x.dueAt ? ` <span style="color:var(--c-muted);">· до ${fmtDateTimeD(x.dueAt)}</span>` : ''}</span>
            </li>`).join('') : '<li style="color:var(--c-muted)">Нет активных задач</li>';
    } catch (e) {
        /* напоминания необязательны */
    }
}

async function addReminder() {
    const textEl = document.getElementById('newReminderText');
    const dateEl = document.getElementById('newReminderDate');
    const text = (textEl.value || '').trim();
    if (!text) { showNotification('Введите текст напоминания', 'warning'); return; }
    const body = { text };
    // datetime-local отдаёт "YYYY-MM-DDTHH:mm" (без секунд) — дополняем под ISO.
    if (dateEl.value) body.dueAt = dateEl.value.length === 16 ? dateEl.value + ':00' : dateEl.value;
    if (reminderClientId) body.clientId = reminderClientId;
    try {
        const r = await fetch('/api/reminders', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        if (!r.ok) { showNotification('Не удалось добавить', 'error'); return; }
        textEl.value = ''; dateEl.value = '';
        clearReminderClient();
        loadReminders();
    } catch (e) {
        showNotification('Ошибка сети: ' + e.message, 'error');
    }
}

async function doneReminder(id) {
    try {
        await fetch('/api/reminders/' + id + '/done', { method: 'PUT' });
        loadReminders();
    } catch (e) { /* ignore */ }
}

async function deleteReminder(id) {
    const confirmed = (typeof confirmAction === 'function')
        ? await confirmAction('Удалить это напоминание?')
        : confirm('Удалить это напоминание?');
    if (!confirmed) return;
    try {
        await fetch('/api/reminders/' + id, { method: 'DELETE' });
        loadReminders();
    } catch (e) { /* ignore */ }
}

function escHtmlD(s) {
    return String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
function fmtDateD(iso) {
    const d = new Date(iso);
    return isNaN(d) ? String(iso).slice(0, 10) : d.toLocaleDateString('ru-RU');
}

function fmtDateTimeD(iso) {
    const d = new Date(iso);
    if (isNaN(d)) return String(iso).slice(0, 10);
    return d.toLocaleDateString('ru-RU') + ' ' + d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
}

// Загрузить данные панели управления одним запросом (/api/dashboard/summary):
// раньше страница каждые 30 секунд тянула ВСЕХ клиентов и ВСЕ заказы со
// строками и считала сводку в браузере. Каждый виджет рисуется в своём
// try/catch — если один упал, остальные всё равно отрисуются.
async function loadDashboardData() {
    let summary = null;
    try {
        summary = await DashboardAPI.summary();
    } catch (error) {
        console.error('Error loading dashboard summary:', error);
    }

    if (summary) {
        document.getElementById('totalClients').textContent = summary.totalClients ?? '—';
        document.getElementById('activeOrders').textContent = summary.activeOrders ?? '—';
        safeRender(() => renderRecentOrders(summary.recentOrders || []), 'recentOrders');
        safeRender(() => renderPopularServices(summary.popularServices || []), 'popularServices');
        safeRender(() => renderStatusBreakdown(summary.statusCounts || {}), 'statusBreakdown');
        safeRender(() => renderUnpaidOrders(summary.unpaidOrders || []), 'unpaidOrders');
        safeRender(() => renderOverdueOrders(summary.overdueOrders || [], summary.overdueCount || 0), 'overdueOrders');
    } else {
        const list = document.getElementById('statusBreakdown');
        if (list) list.innerHTML = '<li style="color:var(--c-danger)">Не удалось загрузить</li>';
    }

    loadChatUnread(); // сам себя защищает try/catch

    try {
        await refreshPeriodStats();
    } catch (error) {
        console.error('Error refreshing period stats:', error);
    }
}

function safeRender(fn, what) {
    try { fn(); } catch (e) { console.error('Error rendering ' + what + ':', e); }
}

/** Перечитать карточки «Выручка/Оплачено за период» под текущий выбор в #statsPeriod. */
async function refreshPeriodStats() {
    const { from, to } = statsPeriodRange();
    const [periodStats, partsStats] = await Promise.all([
        OrderAPI.getStatistics(from, to),
        PartsAPI.getStats(from, to)
    ]);
    const num = (v) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };

    document.getElementById('periodRevenue').textContent = formatCurrency(num(periodStats?.totalRevenue));
    document.getElementById('totalPaid').textContent = formatCurrency(num(periodStats?.totalPaid));
    const profitEl = document.getElementById('periodProfit');
    profitEl.textContent = formatCurrency(num(periodStats?.netProfit));
    profitEl.title = `Расходники ${formatCurrency(num(periodStats?.totalMaterialCost))}, `
        + `детали со склада ${formatCurrency(num(periodStats?.totalPartsCost))}`;
    document.getElementById('periodAvgCheck').textContent = formatCurrency(num(periodStats?.averageOrderPrice));
    document.getElementById('periodCompleted').textContent = num(periodStats?.completedOrders);

    document.getElementById('partsSoldCount').textContent = partsStats?.soldCount ?? '0';
    document.getElementById('partsRevenue').textContent = formatCurrency(partsStats?.revenueSum || 0);
    document.getElementById('partsProfit').textContent = formatCurrency(partsStats?.profitSum || 0);
    const usedEl = document.getElementById('partsUsed');
    if (usedEl) usedEl.textContent = `${partsStats?.usedCount ?? 0} шт. · ${formatCurrency(partsStats?.usedSum || 0)}`;

    renderAssigneeStats(periodStats?.byAssignee || []);
    renderPaymentMethodStats(periodStats?.byPaymentMethod || [], Number(periodStats?.paymentsReceived) || 0);
}

function renderPaymentMethodStats(rows, total) {
    const tbody = document.getElementById('paymentMethodStats');
    if (!tbody) return;
    if (!rows.length) {
        tbody.innerHTML = '<tr><td colspan="4" style="color:var(--c-muted);text-align:left;">Платежей за период не было</td></tr>';
        return;
    }
    tbody.innerHTML = rows.map(r => {
        const share = total > 0 ? Math.round((Number(r.amount) / total) * 100) : 0;
        return `<tr>
            <td>${escHtmlD(r.label)}</td>
            <td>${Number(r.payments)}</td>
            <td>${formatCurrency(r.amount)}</td>
            <td>${share}%</td>
        </tr>`;
    }).join('') + `<tr><td><strong>Итого</strong></td><td></td><td><strong>${formatCurrency(total)}</strong></td><td></td></tr>`;
}

/** Выгрузить статистику за выбранный период в Excel. */
function exportStatistics() {
    const { from, to } = statsPeriodRange();
    window.location.href = DashboardAPI.statisticsExportUrl(from, to);
}

function renderAssigneeStats(rows) {
    const tbody = document.getElementById('assigneeStats');
    if (!tbody) return;
    if (!rows.length) {
        tbody.innerHTML = '<tr><td colspan="5" style="color:var(--c-muted);text-align:left;">Нет заказов за период</td></tr>';
        return;
    }
    tbody.innerHTML = rows.map(r => `
        <tr>
            <td>${r.assigneeId
                ? `<a href="/orders?assignee=${Number(r.assigneeId)}" style="color:var(--c-primary);text-decoration:none;">${escHtmlD(r.name)}</a>`
                : `<span style="color:var(--c-muted)">${escHtmlD(r.name)}</span>`}</td>
            <td>${r.orders}</td>
            <td>${r.completed}</td>
            <td>${formatCurrency(r.revenue)}</td>
            <td>${formatCurrency(r.paid)}</td>
        </tr>`).join('');
}

/** Сколько заказов сейчас в каждом статусе — снимок текущей загрузки, не зависит от периода. */
function renderStatusBreakdown(counts) {
    const list = document.getElementById('statusBreakdown');
    if (!list) return;
    const order = ['NEW', 'IN_PROGRESS', 'WAITING_FOR_PARTS', 'READY', 'COMPLETED', 'CANCELLED'];
    const present = order.filter(status => Number(counts[status]) > 0);
    if (!present.length) {
        list.innerHTML = '<li style="color:var(--c-muted)">Нет заказов</li>';
        return;
    }
    list.innerHTML = present.map(status => `
        <li>
          <span class="status-badge status-${status.toLowerCase()}">${getStatusLabel(status)}</span>
          <span class="status-breakdown-count">${Number(counts[status])}</span>
        </li>`).join('');
}

/** Заказы, за которые уже пора получить деньги: готовы/завершены, но остаток > 0 (считает сервер). */
function renderUnpaidOrders(unpaid) {
    const block = document.getElementById('unpaidOrdersBlock');
    const list = document.getElementById('unpaidOrders');
    if (!block || !list) return;
    if (!unpaid.length) {
        block.style.display = 'none';
        return;
    }
    block.style.display = 'block';
    list.innerHTML = unpaid.map(o => `
        <li>
          <a href="/orders?open=${Number(o.id)}" style="color:var(--c-danger);text-decoration:none;font-weight:600;">№ ${escHtmlD(o.orderNumber)}</a>
          — ${escHtmlD(o.clientName || 'Без клиента')}
          <span style="color:var(--c-danger);font-weight:600;">· должен ${formatCurrency(o.balance)}</span>
        </li>`).join('');
}

/** Срок готовности прошёл, а заказ ещё в работе. */
function renderOverdueOrders(overdue, total) {
    const block = document.getElementById('overdueBlock');
    const list = document.getElementById('overdueOrders');
    if (!block || !list) return;
    if (!overdue.length) {
        block.style.display = 'none';
        return;
    }
    block.style.display = 'block';
    document.getElementById('overdueCount').textContent = `(${total})`;
    list.innerHTML = overdue.map(o => `
        <li>
          <a href="/orders?open=${Number(o.id)}" style="color:var(--c-primary);text-decoration:none;font-weight:600;">№ ${escHtmlD(o.orderNumber)}</a>
          — ${escHtmlD(o.clientName || '')}
          <span class="due-overdue">· срок был ${fmtDateD(String(o.dueDate) + 'T00:00:00')}</span>
          ${o.assigneeName ? `<span style="color:var(--c-muted);">· ${escHtmlD(o.assigneeName)}</span>` : ''}
        </li>`).join('');
}

/** Счётчик непрочитанных диалогов чата в шапке статистики. */
async function loadChatUnread() {
    const el = document.getElementById('chatUnread');
    if (!el) return;
    try {
        const summary = await ChatAPI.getSummary();
        el.textContent = summary?.unreadConversations ?? '0';
    } catch {
        el.textContent = '0';
    }
}

// Отобразить последние заказы
function renderRecentOrders(orders) {
    const tbody = document.querySelector('#recentOrders tbody');

    if (!orders || orders.length === 0) {
        tbody.innerHTML = '<tr><td colspan="5" class="empty">Нет заказов</td></tr>';
        return;
    }

    tbody.innerHTML = orders.map(order => `
        <tr class="row-clickable" onclick="location.href='/orders?open=${Number(order.id)}'">
            <td><strong>${escHtmlD(order.orderNumber)}</strong></td>
            <td>${escHtmlD(order.clientName || '-')}</td>
            <td>
                <span class="status-badge status-${escHtmlD((order.status || 'new').toLowerCase())}">
                    ${getStatusLabel(order.status)}
                </span>
            </td>
            <td>${formatCurrency(order.totalPrice)}</td>
            <td>${formatCurrency(order.paidAmount)}</td>
        </tr>
    `).join('');
}

// Популярные услуги — посчитаны на сервере по всем заказам
function renderPopularServices(items) {
    const list = document.getElementById('popularServices');
    if (!items.length) {
        list.innerHTML = '<li>Нет данных о популярных услугах</li>';
        return;
    }
    list.innerHTML = items.map(({ name, count }) =>
        `<li>📌 <strong>${escHtmlD(name)}</strong> — ${count} ${plural(count, 'раз', 'раза', 'раз')}</li>`
    ).join('');
}

function plural(n, one, few, many) {
    const m10 = n % 10, m100 = n % 100;
    if (m10 === 1 && m100 !== 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
}
