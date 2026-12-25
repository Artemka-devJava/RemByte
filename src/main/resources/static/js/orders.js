/**
 * FixByte CRM — Управление заказами
 */

let allOrders   = []; // текущая страница заказов (не вся таблица — см. loadOrders)
let allServices = [];

// Состояние серверной пагинации/фильтра/сортировки таблицы заказов
const ordersPage = {
    page: 0, size: loadPageSize('orders'), totalPages: 0, totalElements: 0,
    status: '', q: '', assignee: '', overdue: false, sort: 'createdAt', dir: 'desc'
};
let currentViewOrderId = null; // ID заказа в модале просмотра
let currentViewOrder   = null; // полный объект заказа для чека

// Состав нового/редактируемого заказа:
// [{ tempId, serviceId|null, partItemId|null, name, unitPrice, quantity }]
let orderLines = [];
let lineTempSeq = 0;

// Сотрудники для выбора мастера: [{id, username, name, me}]
let staff = [];
// Устройства выбранного в форме клиента
let formClientDevices = [];
// Деталь, выбранная для добавления в открытый заказ (ждёт цену)
let pendingPart = null;

// Autocomplete-контроллеры
let clientAc = null;
let serviceAc = null;
let viewServiceAc = null;
let viewPartAc = null;

const pendingAttachmentFiles = {
    createAttachmentFiles: [],
    vAttachmentFiles: []
};

const ALLOWED_IMAGE_EXTENSIONS = new Set(['.jpg', '.jpeg', '.png', '.webp', '.gif']);
const ALLOWED_VIDEO_EXTENSIONS = new Set(['.mp4', '.webm', '.mov', '.m4v']);
const ALLOWED_FILE_EXTENSIONS  = new Set(['.txt', '.pdf', '.doc', '.docx', '.xls', '.xlsx', '.csv', '.rtf']);
const MAX_IMAGE_SIZE_BYTES = 15 * 1024 * 1024;
const MAX_VIDEO_SIZE_BYTES = 120 * 1024 * 1024;
const MAX_FILE_SIZE_BYTES  = 20 * 1024 * 1024;

const STATUS_LABELS = {
    'NEW':               '🆕 Новый',
    'IN_PROGRESS':       '🔧 В работе',
    'WAITING_FOR_PARTS': '⏳ Ожидание деталей',
    'READY':             '✅ Готов',
    'COMPLETED':         '🏁 Завершён',
    'CANCELLED':         '❌ Отменён'
};

/** Дата без времени ("2026-12-10") → «10.12.2026» без сдвига часового пояса. */
function formatDueDate(isoDate) {
    if (!isoDate) return '';
    const d = new Date(String(isoDate).slice(0, 10) + 'T00:00:00');
    return Number.isNaN(d.getTime()) ? String(isoDate) : d.toLocaleDateString('ru-RU');
}

// Ключ настроек чека в localStorage (совпадает с admin.html)
const RECEIPT_SETTINGS_KEY = 'rembyte_receipt_settings';
function loadReceiptSettings() {
    try { return JSON.parse(localStorage.getItem(RECEIPT_SETTINGS_KEY) || '{}'); }
    catch { return {}; }
}

document.addEventListener('DOMContentLoaded', () => {
    loadStaff();
    loadOrders();
    loadServicesForSelect();
    setupClientAutocomplete();
    setupServiceAutocomplete();
    setupViewServiceAutocomplete();
    setupViewPartAutocomplete();

    const searchInput = document.getElementById('searchOrder');
    if (searchInput) {
        searchInput.addEventListener('keyup', e => { if (e.key === 'Enter') searchOrders(); });
    }

    const materialCostInput = document.getElementById('orderMaterialCost');
    if (materialCostInput) {
        materialCostInput.addEventListener('input', updateOrderNetProfitPreview);
    }

    const newClientPhoneInput = document.getElementById('newClientPhone');
    if (newClientPhoneInput) {
        newClientPhoneInput.addEventListener('input', () => checkPhoneDuplicate(newClientPhoneInput.value, 'newClientPhoneDuplicateWarning'));
    }

    initAttachmentInputAndDropzone('createAttachmentFiles', 'createAttachmentFilesList', 'createAttachmentDropzone');
    initAttachmentInputAndDropzone('vAttachmentFiles', 'vAttachmentFilesList', 'vAttachmentDropzone');

    // Открыть форму нового заказа сразу, если пришли по /orders?new=1
    const params = new URLSearchParams(window.location.search);
    if (params.get('new')) {
        openCreateOrderForm();
        const clientId = params.get('clientId');
        if (clientId) {
            ClientAPI.getById(clientId).then(c => { if (c && c.id) selectClient(c); });
        }
    }
    // Открыть конкретный заказ: /orders?open=<id>
    const openId = params.get('open');
    if (openId) viewOrder(Number(openId));
    // Ссылка с дашборда «Просроченные»: /orders?overdue=1
    if (params.get('overdue')) {
        const box = document.getElementById('overdueFilter');
        if (box) { box.checked = true; filterOrders(); }
    }
});

// ===== СОТРУДНИКИ (мастера) =====

async function loadStaff() {
    staff = await StaffAPI.list();
    const filter = document.getElementById('assigneeFilter');
    const formSelect = document.getElementById('orderAssignee');
    staff.forEach(s => {
        const label = s.me ? `${s.name} (я)` : s.name;
        if (filter) filter.add(new Option(label, String(s.id)));
        if (formSelect) formSelect.add(new Option(label, String(s.id)));
    });
    // Ссылка «заказы мастера» с дашборда: /orders?assignee=<id>
    const fromLink = new URLSearchParams(window.location.search).get('assignee');
    if (fromLink && filter) {
        filter.value = fromLink;
        if (filter.value === fromLink) filterOrders();
    }
}

function currentStaffId() {
    const me = staff.find(s => s.me);
    return me ? me.id : null;
}

// ===== ЗАГРУЗКА =====

async function loadOrders() {
    try {
        const result = await OrderAPI.getPage({
            page: ordersPage.page,
            size: ordersPage.size,
            status: ordersPage.status,
            q: ordersPage.q,
            assignee: ordersPage.assignee,
            overdue: ordersPage.overdue,
            sort: `${ordersPage.sort},${ordersPage.dir}`
        });
        allOrders = Array.isArray(result.content) ? result.content : [];
        ordersPage.totalPages = result.totalPages || 0;
        ordersPage.totalElements = result.totalElements || 0;
        renderOrdersTable(allOrders);
        renderOrdersPagination();
        updateSortArrows();
    } catch (error) {
        console.error('Error loading orders:', error);
        showNotification('Ошибка загрузки заказов', 'error');
    }
}

/** Клик по заголовку столбца — сортировка на сервере (тот же клик второй раз меняет направление). */
function sortOrdersBy(field) {
    if (ordersPage.sort === field) {
        ordersPage.dir = ordersPage.dir === 'asc' ? 'desc' : 'asc';
    } else {
        ordersPage.sort = field;
        ordersPage.dir = field === 'orderNumber' ? 'asc' : 'desc';
    }
    ordersPage.page = 0;
    loadOrders();
}

function updateSortArrows() {
    document.querySelectorAll('.data-table .sort-arrow').forEach(el => { el.textContent = ''; });
    const arrow = document.getElementById('sortArrow-' + ordersPage.sort);
    if (arrow) arrow.textContent = ordersPage.dir === 'asc' ? '▲' : '▼';
}

function renderOrdersPagination() {
    renderPager(document.getElementById('ordersPagination'), ordersPage, allOrders.length, {
        onPage: goToOrdersPage,
        onSize: (size) => {
            ordersPage.size = size;
            ordersPage.page = 0;
            savePageSize('orders', size);
            loadOrders();
        }
    });
}

function goToOrdersPage(page) {
    if (page < 0 || page >= ordersPage.totalPages) return;
    ordersPage.page = page;
    loadOrders();
}

/** Выгрузить в Excel заказы под текущими фильтрами (все страницы). */
function exportOrders() {
    window.location.href = OrderAPI.exportUrl({
        status: ordersPage.status,
        q: ordersPage.q,
        assignee: ordersPage.assignee,
        overdue: ordersPage.overdue
    });
}

async function loadServicesForSelect() {
    try {
        const services = await ServiceAPI.getActive();
        allServices = Array.isArray(services) ? services : [];
        applyCalculatorPreSelection();  // предзаполнить из калькулятора, если пришли оттуда
    } catch (error) {
        console.error('Error loading services:', error);
    }
}

// ===== РЕНДЕР ТАБЛИЦЫ =====

function renderOrdersTable(orders) {
    const tbody = document.getElementById('ordersTable');
    if (!orders || orders.length === 0) {
        tbody.innerHTML = '<tr><td colspan="12" class="empty">Нет заказов</td></tr>';
        return;
    }

    tbody.innerHTML = orders.map(order => {
        const balance = (Number(order.totalPrice) || 0) - (Number(order.paidAmount) || 0);
        const balanceStyle = balance > 0 ? 'color:var(--c-danger);font-weight:600;' : 'color:var(--c-success);font-weight:600;';
        const due = order.dueDate
            ? `<span class="${order.overdue ? 'due-overdue' : ''}">${formatDueDate(order.dueDate)}</span>${order.overdue ? '<span class="badge-overdue">просрочен</span>' : ''}`
            : '—';
        return `
        <tr class="row-clickable" onclick="viewOrder(${order.id})" title="Открыть заказ">
            <td data-label="№ Заказа"><strong>${escHtml(order.orderNumber)}</strong></td>
            <td data-label="Клиент">${escHtml(order.clientName || '—')}</td>
            <td data-label="Устройство" style="max-width:160px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;"
                title="${escHtml(order.deviceDescription || '')}">${escHtml((order.deviceDescription || '—').substring(0,30))}</td>
            <td data-label="Статус"><span class="status-badge status-${escHtml((order.status || 'new').toLowerCase())}">${escHtml(STATUS_LABELS[order.status] || order.status)}</span></td>
            <td data-label="Мастер">${escHtml(order.assigneeName || '—')}</td>
            <td data-label="Срок" style="white-space:nowrap;">${due}</td>
            <td data-label="Сумма"><strong>${formatCurrency(order.totalPrice)}</strong></td>
            <td data-label="Оплачено">${formatCurrency(order.paidAmount)}</td>
            <td data-label="Остаток"><span style="${balanceStyle}">${formatCurrency(balance)}</span></td>
            <td data-label="Расходники">${formatCurrency(order.materialCost)}</td>
            <td data-label="Дата">${formatDate(order.createdAt)}</td>
            <td data-label="" style="white-space:nowrap;" onclick="event.stopPropagation()">
                <button class="btn btn-sm btn-primary" onclick="viewOrder(${order.id})" title="Открыть заказ — просмотр, статус, оплата, редактирование">👁 Открыть</button>
            </td>
        </tr>`;
    }).join('');
}

// ============================================================
//  ВЫБОР КЛИЕНТА (поиск + создание на месте)
// ============================================================

function setupClientAutocomplete() {
    const input = document.getElementById('clientSearch');
    const menu  = document.getElementById('clientComboMenu');
    if (!input || !menu || !window.Autocomplete) return;

    clientAc = Autocomplete.attach(input, {
        menu,
        minChars: 0,
        emptyText: 'Ничего не найдено — можно создать нового',
        getItems: async (query) => {
            const list = query
                ? await ClientAPI.search(query)
                : await ClientAPI.getActive();
            return (list || []).slice(0, 20).map(c => ({
                id: c.id,
                label: c.name,
                sublabel: c.phone || '',
                data: c
            }));
        },
        footer: (query) => query
            ? [{ id: '__create__', label: `➕ Создать клиента «${query}»`, kind: 'action', data: query }]
            : [],
        onSelect: (item) => {
            if (item.id === '__create__') {
                startCreateClient(item.data);
            } else {
                selectClient(item.data);
            }
            clientAc.close();
        }
    });
}

function selectClient(client) {
    document.getElementById('clientId').value = client.id;
    const box = document.getElementById('clientChosen');
    box.innerHTML =
        `<strong>${escHtml(client.name)}</strong>` +
        (client.phone ? `<span class="combo-chosen-phone">· ${escHtml(client.phone)}</span>` : '') +
        `<button type="button" title="Сбросить" onclick="clearClient()">&times;</button>`;
    box.hidden = false;

    document.getElementById('clientSearch').value = '';
    document.getElementById('clientSearch').hidden = true;
    document.getElementById('clientCreateBox').hidden = true;
    return loadClientDevices(client.id);
}

function clearClient() {
    document.getElementById('clientId').value = '';
    document.getElementById('clientChosen').hidden = true;
    const search = document.getElementById('clientSearch');
    search.hidden = false;
    search.value = '';
    search.focus();
    formClientDevices = [];
    document.getElementById('deviceGroup').hidden = true;
    toggleNewDevice(false);
}

// ===== УСТРОЙСТВО КЛИЕНТА В ФОРМЕ =====

async function loadClientDevices(clientId, selectId) {
    formClientDevices = clientId ? await ClientAPI.getDevices(clientId) : [];
    const select = document.getElementById('orderDevice');
    select.innerHTML = '<option value="">— не выбрано —</option>';
    formClientDevices.forEach(d => select.add(new Option(deviceLabel(d), String(d.id))));
    if (selectId) select.value = String(selectId);
    document.getElementById('deviceGroup').hidden = !clientId;
}

function deviceLabel(d) {
    return [d.kind, d.model].filter(Boolean).join(' · ') + (d.serialNumber ? ` · S/N ${d.serialNumber}` : '');
}

/** Выбрали устройство — подставить его в описание, если описание ещё пустое. */
function onOrderDeviceChange() {
    const id = Number(document.getElementById('orderDevice').value);
    const d = formClientDevices.find(x => x.id === id);
    const desc = document.getElementById('deviceDescription');
    if (d && desc && !desc.value.trim()) {
        desc.value = [d.kind, d.model].filter(Boolean).join(' ') + ', ';
        desc.focus();
    }
}

function toggleNewDevice(show) {
    const box = document.getElementById('newDeviceBox');
    if (!box) return;
    box.hidden = show === undefined ? !box.hidden : !show;
    if (!box.hidden) document.getElementById('newDeviceModel').focus();
    else ['newDeviceKind', 'newDeviceModel', 'newDeviceSerial'].forEach(id => { document.getElementById(id).value = ''; });
}

async function confirmNewDevice() {
    const clientId = document.getElementById('clientId').value;
    const model = document.getElementById('newDeviceModel').value.trim();
    if (!clientId) { showNotification('Сначала выберите клиента', 'warning'); return; }
    if (!model) { showNotification('Укажите модель устройства', 'warning'); return; }
    const created = await ClientAPI.addDevice(clientId, {
        kind: document.getElementById('newDeviceKind').value.trim() || null,
        model,
        serialNumber: document.getElementById('newDeviceSerial').value.trim() || null
    });
    if (!created || !created.id) { showNotification('Не удалось добавить устройство', 'error'); return; }
    toggleNewDevice(false);
    await loadClientDevices(clientId, created.id);
    onOrderDeviceChange();
    showNotification('Устройство добавлено в карточку клиента', 'success');
}

function startCreateClient(prefillName) {
    const box = document.getElementById('clientCreateBox');
    box.hidden = false;
    const nameEl = document.getElementById('newClientName');
    const phoneEl = document.getElementById('newClientPhone');
    // Если запрос похож на телефон — кладём его в поле телефона, иначе в имя
    if (/^[\d\s()+-]{4,}$/.test(prefillName || '')) {
        phoneEl.value = prefillName;
        nameEl.value = '';
        nameEl.focus();
        checkPhoneDuplicate(phoneEl.value, 'newClientPhoneDuplicateWarning');
    } else {
        nameEl.value = prefillName || '';
        phoneEl.value = '';
        phoneEl.focus();
    }
    if (clientAc) clientAc.close();
}

function cancelCreateClient() {
    document.getElementById('clientCreateBox').hidden = true;
    document.getElementById('newClientName').value = '';
    document.getElementById('newClientPhone').value = '';
    const warn = document.getElementById('newClientPhoneDuplicateWarning');
    if (warn) warn.style.display = 'none';
}

async function confirmCreateClient() {
    const name  = document.getElementById('newClientName').value.trim();
    const phone = document.getElementById('newClientPhone').value.trim();

    if (!name)  { showNotification('Введите имя клиента', 'warning'); document.getElementById('newClientName').focus(); return; }
    if (!phone) { showNotification('Введите телефон клиента', 'warning'); document.getElementById('newClientPhone').focus(); return; }

    const created = await ClientAPI.create({ name, phone, isActive: true });

    if (created && created.id) {
        showNotification('Клиент создан', 'success');
        cancelCreateClient();
        selectClient(created);
        return;
    }

    // Дубль по телефону — сервер вернул существующую карточку.
    if (created && created.duplicate && created.existing) {
        showNotification('Клиент с этим телефоном уже есть — выбран существующий', 'info');
        cancelCreateClient();
        selectClient(created.existing);
        return;
    }

    showNotification('Не удалось создать клиента', 'error');
}

// ============================================================
//  СОСТАВ ЗАКАЗА (поиск услуг + строки)
// ============================================================

function serviceItemsForQuery(query) {
    const q = (query || '').toLowerCase().trim();
    const matched = allServices
        .filter(s => !q
            || (s.name || '').toLowerCase().includes(q)
            || (s.category || '').toLowerCase().includes(q))
        .sort((a, b) => (a.category || 'Прочее').localeCompare(b.category || 'Прочее', 'ru')
            || (a.name || '').localeCompare(b.name || '', 'ru'));

    return matched.slice(0, 40).map(s => ({
        id: s.id,
        label: s.name,
        sublabel: formatCurrency(s.basePrice),
        group: s.category || 'Прочее',
        data: s
    }));
}

function setupServiceAutocomplete() {
    const input = document.getElementById('serviceSearch');
    const menu  = document.getElementById('serviceComboMenu');
    if (!input || !menu || !window.Autocomplete) return;

    serviceAc = Autocomplete.attach(input, {
        menu,
        minChars: 0,
        emptyText: 'Нет такой услуги — впишите название и нажмите Enter',
        getItems: (query) => serviceItemsForQuery(query),
        footer: (query) => {
            const q = query.trim();
            if (!q) return [];
            const exact = allServices.some(s => (s.name || '').toLowerCase() === q.toLowerCase());
            return exact ? [] : [{ id: '__oneoff__', label: `➕ Разовая услуга «${q}»`, kind: 'action', data: q }];
        },
        onSelect: (item) => {
            if (item.id === '__oneoff__') {
                addOneOffLine(item.data);
            } else {
                addCatalogLine(item.data);
            }
            input.value = '';
            serviceAc.close();
            input.focus();
        }
    });
}

function addCatalogLine(service) {
    const existing = orderLines.find(l => l.serviceId === service.id);
    if (existing) {
        existing.quantity += 1;
    } else {
        orderLines.push({
            tempId: ++lineTempSeq,
            serviceId: service.id,
            name: service.name,
            unitPrice: Number(service.basePrice) || 0,
            quantity: 1
        });
    }
    renderOrderLines();
}

function addOneOffLine(name) {
    orderLines.push({
        tempId: ++lineTempSeq,
        serviceId: null,
        name: name,
        unitPrice: 0,
        quantity: 1
    });
    renderOrderLines();
    // Фокус на цену только что добавленной строки
    const last = document.querySelector('#orderLines .order-line:last-child input[data-field="price"]');
    if (last) { last.focus(); last.select(); }
}

function renderOrderLines() {
    const box = document.getElementById('orderLines');
    if (!box) return;

    if (orderLines.length === 0) {
        box.innerHTML = '<div class="order-lines-empty">Позиции не добавлены. Найдите услугу выше или впишите свою.</div>';
        updateOrderTotal();
        return;
    }

    box.innerHTML = orderLines.map(line => `
        <div class="order-line" data-temp="${line.tempId}">
            <span class="order-line-name" title="${escHtml(line.name)}">
                ${lineTag(line)}${escHtml(line.name)}
            </span>
            <input type="number" data-field="price" min="0" step="50" value="${line.unitPrice}" aria-label="Цена">
            <span class="order-line-qty">
                <input type="number" data-field="qty" min="1" step="1" value="${line.quantity}" aria-label="Количество"
                       ${line.partItemId ? 'disabled title="Деталь со склада — всегда 1 шт."' : ''}>
            </span>
            <button type="button" class="order-line-del" title="Убрать" onclick="removeOrderLine(${line.tempId})">🗑</button>
        </div>
    `).join('');

    box.querySelectorAll('.order-line').forEach(row => {
        const tempId = Number(row.dataset.temp);
        const line = orderLines.find(l => l.tempId === tempId);
        if (!line) return;
        row.querySelector('[data-field="price"]').addEventListener('input', e => {
            line.unitPrice = Math.max(0, Number(e.target.value) || 0);
            updateOrderTotal();
        });
        row.querySelector('[data-field="qty"]').addEventListener('input', e => {
            line.quantity = Math.max(1, Math.floor(Number(e.target.value) || 1));
            updateOrderTotal();
        });
    });

    updateOrderTotal();
}

/** Метка строки: деталь со склада / разовая позиция / услуга из справочника. */
function lineTag(line) {
    if (line.partItemId) return '<span class="order-line-part">деталь</span>';
    return line.serviceId ? '' : '<span class="order-line-oneoff">разовая</span>';
}

function removeOrderLine(tempId) {
    orderLines = orderLines.filter(l => l.tempId !== tempId);
    renderOrderLines();
}

function computeOrderTotal() {
    return orderLines.reduce((sum, l) => sum + (Number(l.unitPrice) || 0) * (Number(l.quantity) || 1), 0);
}

function updateOrderTotal() {
    const el = document.getElementById('orderTotalPrice');
    if (el) el.textContent = formatCurrency(computeOrderTotal());
    updateOrderNetProfitPreview();
}

function updateOrderNetProfitPreview() {
    const el = document.getElementById('orderNetProfit');
    if (!el) return;
    const materialCost = Number(document.getElementById('orderMaterialCost')?.value) || 0;
    const partsCost = orderLines.reduce((sum, l) => sum + (Number(l.partCost) || 0), 0);
    el.textContent = formatCurrency(computeOrderTotal() - materialCost - partsCost);
}

/** Явная кнопка «вычесть расходники»: пересчитать превью и наглядно подтвердить сумму. */
function applyMaterialCostDeduction() {
    const materialCost = Math.max(0, Number(document.getElementById('orderMaterialCost')?.value) || 0);
    updateOrderNetProfitPreview();
    const el = document.getElementById('orderNetProfit');
    if (el) {
        el.style.transition = 'none';
        el.style.color = 'var(--c-danger)';
        requestAnimationFrame(() => {
            el.style.transition = 'color .6s';
            el.style.color = '';
        });
    }
    showNotification(`Из прибыли вычтено ${formatCurrency(materialCost)} расходников`, 'info');
}

/** Собрать состав заказа для отправки; при необходимости — записать новые позиции в справочник. */
async function buildLinesPayload() {
    const saveToCatalog = document.getElementById('saveNewToCatalog')?.checked;
    const payload = [];

    for (const line of orderLines) {
        let serviceId = line.serviceId;

        if (!serviceId && !line.partItemId && saveToCatalog && line.name.trim()) {
            const created = await ServiceAPI.create({
                name: line.name.trim(),
                basePrice: Number(line.unitPrice) || 0,
                category: 'Прочее',
                description: null,
                isActive: true
            });
            if (created && created.id) {
                serviceId = created.id;
                allServices.push(created);
            }
        }

        payload.push({
            service: serviceId ? { id: serviceId } : null,
            partItemId: line.partItemId || null,
            name: line.name.trim() || 'Позиция',
            unitPrice: Number(line.unitPrice) || 0,
            quantity: line.partItemId ? 1 : Math.max(1, Math.floor(Number(line.quantity) || 1))
        });
    }

    return payload;
}

// ===== ПРОСМОТР ЗАКАЗА (МОДАЛ С ВОЗМОЖНОСТЬЮ МЕНЯТЬ СТАТУС) =====

/** Открыть/сформировать акт приёма оборудования в ремонт (PDF). */
function openAcceptanceAct() {
    if (!currentViewOrderId) { showNotification('Сначала откройте заказ', 'error'); return; }
    window.open('/api/orders/' + currentViewOrderId + '/act', '_blank', 'noopener');
}

/** Создать напоминание «перезвонить по заказу» (появится на дашборде). */
async function remindAboutOrder() {
    if (!currentViewOrderId) { showNotification('Сначала откройте заказ', 'error'); return; }
    const num = currentViewOrder?.orderNumber || ('№' + currentViewOrderId);
    const client = currentViewOrder?.client?.name || '';
    const dateInput = document.getElementById('vReminderDate');
    const d = (dateInput?.value || '').trim();
    const body = {
        text: `Перезвонить по заказу ${num}${client ? ' — ' + client : ''}`,
        orderId: currentViewOrderId,
        clientId: currentViewOrder?.client?.id || null
    };
    // datetime-local отдаёт "YYYY-MM-DDTHH:mm" (без секунд) — дополняем под ISO.
    if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(d)) body.dueAt = d + ':00';
    try {
        const r = await fetch('/api/reminders', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        showNotification(r.ok ? 'Напоминание добавлено' : 'Не удалось добавить напоминание', r.ok ? 'success' : 'error');
    } catch (e) {
        showNotification('Ошибка сети: ' + e.message, 'error');
    }
}

/* ── Вкладки карточки заказа ─────────────────────────────── */
function switchOrderTab(name) {
    const modal = document.getElementById('viewOrderModal');
    if (!modal) return;
    modal.querySelectorAll('.order-tab').forEach(btn => {
        const active = btn.dataset.orderTab === name;
        btn.classList.toggle('active', active);
        btn.setAttribute('aria-selected', active ? 'true' : 'false');
    });
    modal.querySelectorAll('.order-tab-panel').forEach(panel => {
        panel.classList.toggle('active', panel.dataset.orderPanel === name);
    });
    const content = modal.querySelector('.modal-content');
    if (content) content.scrollTop = 0;
}

function setOrderTabCount(id, count) {
    const el = document.getElementById(id);
    if (!el) return;
    const n = Number(count) || 0;
    el.textContent = n > 0 ? String(n) : '';
    el.hidden = !(n > 0);
}

function switchOrderFormTab(name) {
    const modal = document.getElementById('createOrderModal');
    if (!modal) return;
    modal.querySelectorAll('.order-tab').forEach(btn => {
        const active = btn.dataset.orderFormTab === name;
        btn.classList.toggle('active', active);
        btn.setAttribute('aria-selected', active ? 'true' : 'false');
    });
    modal.querySelectorAll('.order-tab-panel').forEach(panel => {
        panel.classList.toggle('active', panel.dataset.orderFormPanel === name);
    });
    const content = modal.querySelector('.modal-content');
    if (content) content.scrollTop = 0;
}

async function viewOrder(id) {
    const order = await OrderAPI.getById(id);
    if (!order) { showNotification('Заказ не найден', 'error'); return; }

    currentViewOrderId = id;
    renderOrderDetails(order);
    cancelAddPart();

    renderOrderMedia(order);
    const viewAttachmentInput = document.getElementById('vAttachmentFiles');
    if (viewAttachmentInput) viewAttachmentInput.value = '';
    clearPendingFiles('vAttachmentFiles');
    renderSelectedFileList('vAttachmentFiles', 'vAttachmentFilesList');
    resetUploadProgress('view');

    const statusSelect = document.getElementById('vOrderStatus');
    statusSelect.value = order.status || 'NEW';
    const commentInput = document.getElementById('vOrderComment');
    if (commentInput) commentInput.value = order.publicComment || '';
    document.getElementById('vPaymentAmount').value = '';
    const paymentMethodSelect = document.getElementById('vPaymentMethod');
    if (paymentMethodSelect) paymentMethodSelect.value = 'CASH';
    loadPaymentHistory(id);
    const vsearch = document.getElementById('vServiceSearch');
    if (vsearch) vsearch.value = '';
    const vReminderDate = document.getElementById('vReminderDate');
    if (vReminderDate) vReminderDate.value = '';

    switchOrderTab('overview');
    document.getElementById('viewOrderModal').style.display = 'block';
}

/**
 * Заполнить карточку открытого заказа: реквизиты, мастер, срок, гарантия,
 * суммы, состав, кнопки гарантии и история. Вызывается при открытии и после
 * любого изменения заказа (сервер возвращает заказ целиком).
 */
function renderOrderDetails(order) {
    currentViewOrder = order;
    togglePrintReceiptBtn(order.status === 'COMPLETED');

    document.getElementById('viewOrderTitle').textContent = `Заказ ${order.orderNumber}`;
    document.getElementById('vOrderNumber').textContent  = order.orderNumber;
    document.getElementById('vOrderClient').textContent  = order.client
        ? `${order.client.name} ${order.client.phone ? '· ' + order.client.phone : ''}`
        : '—';
    document.getElementById('vOrderDevice').textContent  = order.deviceDescription || '—';
    document.getElementById('vOrderNotes').textContent   = order.notes || '—';
    document.getElementById('vOrderTotal').textContent   = formatCurrency(order.totalPrice);
    document.getElementById('vOrderPaid').textContent    = formatCurrency(order.paidAmount);
    document.getElementById('vOrderCreated').textContent = formatDate(order.createdAt);
    document.getElementById('vOrderAssignee').textContent = order.assigneeName || '— не назначен —';

    const linkRow = document.getElementById('vOrderDeviceLinkRow');
    linkRow.hidden = !order.deviceLabel;
    document.getElementById('vOrderDeviceLink').textContent = order.deviceLabel || '';

    const dueEl = document.getElementById('vOrderDue');
    dueEl.innerHTML = order.dueDate
        ? `<span class="${order.overdue ? 'due-overdue' : ''}">${formatDueDate(order.dueDate)}</span>${order.overdue ? '<span class="badge-overdue">просрочен</span>' : ''}`
        : '— не задан —';

    const warrantyEl = document.getElementById('vOrderWarranty');
    if (!order.warrantyDays) {
        warrantyEl.textContent = 'нет';
    } else if (order.warrantyUntil) {
        warrantyEl.innerHTML = `${order.warrantyDays} дн. · <span class="warranty-chip ${order.warrantyActive ? '' : 'expired'}">`
            + `${order.warrantyActive ? 'действует до' : 'истекла'} ${formatDueDate(order.warrantyUntil)}</span>`;
    } else {
        warrantyEl.textContent = `${order.warrantyDays} дн. (отсчёт с даты завершения)`;
    }

    const parentRow = document.getElementById('vOrderWarrantyParentRow');
    parentRow.hidden = !order.warrantyParentId;
    if (order.warrantyParentId) {
        document.getElementById('vOrderWarrantyParent').innerHTML =
            `<a href="#" onclick="viewOrder(${Number(order.warrantyParentId)});return false;">открыть исходный заказ</a>`;
    }

    const cardBtn = document.getElementById('btnWarrantyCard');
    const canCard = order.status === 'COMPLETED' && !!order.warrantyDays;
    cardBtn.disabled = !canCard;
    document.getElementById('warrantyCardHint').textContent = canCard
        ? 'формируется и сохраняется в заказ'
        : (order.warrantyDays ? 'доступен после статуса «Завершён»' : 'укажите гарантию в заказе');
    document.getElementById('btnWarrantyClaim').disabled = !!order.warrantyParentId;

    renderViewOrderLines(order);
    setOrderTabCount('orderTabCountLines', Array.isArray(order.lines) ? order.lines.length : 0);

    const balance = (Number(order.totalPrice) || 0) - (Number(order.paidAmount) || 0);
    const balEl = document.getElementById('vOrderBalance');
    balEl.textContent = formatCurrency(balance);
    balEl.style.color = balance > 0 ? 'var(--c-danger)' : 'var(--c-success)';

    const costs = (Number(order.materialCost) || 0) + (Number(order.partsCost) || 0);
    const netProfit = Number(order.netProfit);
    const costEl = document.getElementById('vOrderMaterialCost');
    costEl.textContent = formatCurrency(costs);
    costEl.title = `Расходники ${formatCurrency(order.materialCost)} + детали со склада ${formatCurrency(order.partsCost)}`;
    const profitEl = document.getElementById('vOrderProfit');
    profitEl.textContent = formatCurrency(netProfit);
    profitEl.style.color = netProfit < 0 ? 'var(--c-danger)' : 'var(--c-success)';

    const statusSelect = document.getElementById('vOrderStatus');
    if (statusSelect) statusSelect.value = order.status || 'NEW';

    loadOrderHistory(order.id);
}

const HISTORY_ICONS = {
    CREATED: '🆕', EDITED: '✏️', STATUS: '🔄', PAYMENT: '💰', LINES: '🧾',
    ATTACHMENT: '📎', PART: '📦', WARRANTY: '🛡', DELETED: '🗑'
};

async function loadOrderHistory(orderId) {
    const box = document.getElementById('vOrderHistory');
    if (!box) return;
    const events = await OrderAPI.getHistory(orderId);
    if (orderId !== currentViewOrderId) return; // пока грузили, открыли другой заказ
    if (!events.length) {
        box.innerHTML = '<li class="order-history-empty">Изменений пока не было (история ведётся с версии 2.1).</li>';
        return;
    }
    box.innerHTML = events.map(e => `
        <li>
            <span>${HISTORY_ICONS[e.type] || '•'}</span>
            <div>
                <div>${escHtml(e.message)}</div>
                <div class="oh-meta">${formatDate(e.createdAt)} · ${escHtml(e.username)}</div>
            </div>
        </li>`).join('');
}

function renderViewOrderLines(order) {
    const box = document.getElementById('vOrderLines');
    if (!box) return;
    const lines = Array.isArray(order.lines) ? order.lines : [];

    if (lines.length === 0) {
        box.innerHTML = '<div class="order-lines-empty">Пока без услуг</div>';
        return;
    }

    box.innerHTML = lines.map(l => `
        <div class="order-line" style="grid-template-columns:1fr auto 40px;">
            <span class="order-line-name" title="${escHtml(l.name)}${l.partItemId ? ' — закупка ' + formatCurrency(l.partCost) : ''}">
                ${lineTag(l)}${escHtml(l.name)}
            </span>
            <span style="font-size:13px;color:var(--c-muted);white-space:nowrap;">
                ${l.quantity > 1 ? l.quantity + ' × ' : ''}${formatCurrency(l.unitPrice)} = <strong style="color:var(--c-text);">${formatCurrency(l.lineTotal)}</strong>
            </span>
            <button type="button" class="order-line-del" title="Убрать из заказа" onclick="deleteLineFromOpenOrder(${l.id})">🗑</button>
        </div>
    `).join('');
}

function setupViewServiceAutocomplete() {
    const input = document.getElementById('vServiceSearch');
    const menu  = document.getElementById('vServiceComboMenu');
    if (!input || !menu || !window.Autocomplete) return;

    viewServiceAc = Autocomplete.attach(input, {
        menu,
        minChars: 0,
        emptyText: 'Нет такой услуги — впишите название и нажмите Enter',
        getItems: (query) => serviceItemsForQuery(query),
        footer: (query) => {
            const q = query.trim();
            if (!q) return [];
            const exact = allServices.some(s => (s.name || '').toLowerCase() === q.toLowerCase());
            return exact ? [] : [{ id: '__oneoff__', label: `➕ Разовая услуга «${q}»`, kind: 'action', data: q }];
        },
        onSelect: async (item) => {
            input.value = '';
            viewServiceAc.close();
            if (item.id === '__oneoff__') {
                await addLineToOpenOrder({ service: null, name: item.data, unitPrice: 0, quantity: 1 });
            } else {
                await addLineToOpenOrder({
                    service: { id: item.data.id },
                    name: item.data.name,
                    unitPrice: Number(item.data.basePrice) || 0,
                    quantity: 1
                });
            }
        }
    });
}

async function addLineToOpenOrder(linePayload, successText = 'Услуга добавлена в заказ') {
    if (!currentViewOrderId) return false;
    const updated = await OrderAPI.addLine(currentViewOrderId, linePayload);
    if (updated && updated.id) {
        afterOpenOrderChanged(updated);
        showNotification(successText, 'success');
        return true;
    }
    showNotification(updated?.error || 'Не удалось добавить позицию', 'error');
    return false;
}

async function deleteLineFromOpenOrder(lineId) {
    if (!currentViewOrderId || !lineId) return;
    const line = (currentViewOrder?.lines || []).find(l => l.id === lineId);
    const question = line?.partItemId
        ? 'Убрать деталь из заказа? Она вернётся на склад.'
        : 'Убрать эту позицию из заказа?';
    if (!(await confirmAction(question))) return;
    const updated = await OrderAPI.deleteLine(currentViewOrderId, lineId);
    if (updated && updated.id) {
        afterOpenOrderChanged(updated);
        showNotification(line?.partItemId ? 'Деталь возвращена на склад' : 'Позиция убрана', 'success');
    } else {
        showNotification('Не удалось убрать позицию', 'error');
    }
}

/** Заказ изменился на сервере — перерисовать карточку и строку в таблице. */
function afterOpenOrderChanged(order) {
    renderOrderDetails(order);
    loadOrders();
}

// ===== ДЕТАЛЬ СО СКЛАДА В ОТКРЫТЫЙ ЗАКАЗ =====

let stockPartsCache = null;

async function loadStockParts() {
    try {
        const items = await PartsAPI.getAll('IN_STOCK');
        // В лоте — продаётся комплектом, в ремонт по одной не ставится.
        stockPartsCache = (items || []).filter(p => !p.lotId);
    } catch {
        stockPartsCache = [];
    }
    return stockPartsCache;
}

function setupViewPartAutocomplete() {
    const input = document.getElementById('vPartSearch');
    const menu  = document.getElementById('vPartComboMenu');
    if (!input || !menu || !window.Autocomplete) return;

    // Склад мог измениться, пока страница открыта — перечитываем при фокусе.
    input.addEventListener('focus', () => { stockPartsCache = null; });

    viewPartAc = Autocomplete.attach(input, {
        menu,
        minChars: 0,
        emptyText: 'На складе нет подходящих деталей',
        getItems: async (query) => {
            const parts = stockPartsCache || await loadStockParts();
            const q = (query || '').toLowerCase().trim();
            return parts
                .filter(p => !q || (p.title || '').toLowerCase().includes(q) || (p.category || '').toLowerCase().includes(q))
                .slice(0, 40)
                .map(p => ({
                    id: p.id,
                    label: p.title,
                    sublabel: `закупка ${formatCurrency(p.purchasePrice)}`,
                    group: p.category || 'Без категории',
                    data: p
                }));
        },
        onSelect: (item) => {
            input.value = '';
            viewPartAc.close();
            startAddPart(item.data);
        }
    });
}

function startAddPart(part) {
    pendingPart = part;
    document.getElementById('vPartPriceInfo').innerHTML =
        `📦 <strong>${escHtml(part.title)}</strong> · закупка ${formatCurrency(part.purchasePrice)}`;
    const price = document.getElementById('vPartPrice');
    price.value = Number(part.purchasePrice) || 0;
    document.getElementById('vPartPriceBox').hidden = false;
    price.focus();
    price.select();
}

function cancelAddPart() {
    pendingPart = null;
    const box = document.getElementById('vPartPriceBox');
    if (box) box.hidden = true;
}

async function confirmAddPart() {
    if (!pendingPart) return;
    const price = Number(document.getElementById('vPartPrice').value);
    if (!(price >= 0)) { showNotification('Укажите цену для клиента', 'warning'); return; }
    const ok = await addLineToOpenOrder(
        { partItemId: pendingPart.id, name: pendingPart.title, unitPrice: price, quantity: 1 },
        'Деталь поставлена в заказ и списана со склада');
    if (ok) {
        stockPartsCache = null;
        cancelAddPart();
    }
}

// ===== ГАРАНТИЯ И ССЫЛКА ДЛЯ КЛИЕНТА =====

function openWarrantyCard() {
    if (!currentViewOrderId) return;
    window.open('/api/orders/' + currentViewOrderId + '/warranty', '_blank', 'noopener');
}

async function createWarrantyClaim() {
    const order = currentViewOrder;
    if (!order) return;
    const until = order.warrantyUntil ? ` Гарантия ${order.warrantyActive ? 'до' : 'истекла'} ${formatDueDate(order.warrantyUntil)}.` : '';
    if (!(await confirmAction(`Оформить гарантийный случай по заказу ${order.orderNumber}?${until}`,
        { title: 'Гарантийный случай', confirmText: 'Оформить', danger: false }))) return;
    const created = await OrderAPI.warrantyClaim(order.id);
    if (created && created.id) {
        showNotification(`Создан заказ ${created.orderNumber}`, 'success');
        loadOrders();
        viewOrder(created.id);
    } else {
        showNotification(created?.error || 'Не удалось оформить гарантийный случай', 'error');
    }
}

/** Скопировать ссылку на страницу «Статус ремонта» (клиенту нужен ещё телефон). */
async function copyClientStatusLink() {
    const order = currentViewOrder;
    if (!order) return;
    const link = `${location.origin}/status?n=${encodeURIComponent(order.orderNumber)}`;
    let copied = false;
    try {
        await navigator.clipboard.writeText(link);
        copied = true;
    } catch {
        // На локальной сети по http буфер обмена недоступен — запасной способ.
        const ta = document.createElement('textarea');
        ta.value = link;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        try { copied = document.execCommand('copy'); } catch { copied = false; }
        ta.remove();
    }
    showNotification(copied
        ? `Ссылка скопирована: ${link} — клиент вводит последние 4 цифры телефона`
        : `Ссылка для клиента: ${link}`, copied ? 'success' : 'info');
}

function closeViewOrderModal() {
    document.getElementById('viewOrderModal').style.display = 'none';
    clearPendingFiles('vAttachmentFiles');
    renderSelectedFileList('vAttachmentFiles', 'vAttachmentFilesList');
    resetUploadProgress('view');
    cancelAddPart();
    currentViewOrderId = null;
    currentViewOrder   = null;
}

// ===== УДАЛИТЬ ЗАКАЗ =====

async function deleteCurrentOrder() {
    if (!currentViewOrderId) return;
    const order = currentViewOrder;
    const label = order ? `заказ ${order.orderNumber}` : 'этот заказ';
    if (!(await confirmAction(`Удалить ${label} безвозвратно? Все позиции, платежи, вложения и напоминания по нему тоже удалятся. Действие нельзя отменить.`))) return;

    try {
        const ok = await OrderAPI.delete(currentViewOrderId);
        if (ok) {
            showNotification('Заказ удалён', 'success');
            closeViewOrderModal();
            loadOrders();
        } else {
            showNotification('Не удалось удалить заказ', 'error');
        }
    } catch (error) {
        console.error('Error deleting order:', error);
        showNotification('Ошибка при удалении заказа', 'error');
    }
}

// ===== СОХРАНИТЬ СТАТУС =====

async function saveOrderStatus() {
    if (!currentViewOrderId) return;

    const newStatus = document.getElementById('vOrderStatus').value;
    // Комментарий для клиента: виден на странице «Статус ремонта».
    const commentEl = document.getElementById('vOrderComment');
    const comment = commentEl ? commentEl.value : null;
    try {
        const result = await OrderAPI.updateStatus(currentViewOrderId, newStatus, comment);
        if (result && result.id) {
            showNotification(`Статус изменён: ${STATUS_LABELS[newStatus] || newStatus}`, 'success');
            // Сервер вернул заказ без строк в нужном виде не всегда — перечитываем целиком.
            const fresh = await OrderAPI.getById(currentViewOrderId);
            if (fresh && fresh.id) renderOrderDetails(fresh);
            loadOrders();
        } else {
            showNotification(result?.error || 'Не удалось изменить статус', 'error');
        }
    } catch (error) {
        console.error('Error updating status:', error);
        showNotification('Ошибка при изменении статуса', 'error');
    }
}

// ===== ДОБАВИТЬ ОПЛАТУ ИЗ МОДАЛА =====

async function addPaymentFromModal() {
    if (!currentViewOrderId) return;
    const amountStr = document.getElementById('vPaymentAmount').value;
    const amount = parseFloat(amountStr);
    if (!amount || amount <= 0) { showNotification('Введите корректную сумму оплаты', 'warning'); return; }
    const method = document.getElementById('vPaymentMethod')?.value || 'CASH';

    try {
        const result = await OrderAPI.addPayment(currentViewOrderId, amount, method);
        if (result && result.id) {
            showNotification(`Оплата ${formatCurrency(amount)} добавлена`, 'success');
            document.getElementById('vPaymentAmount').value = '';
            const fresh = await OrderAPI.getById(currentViewOrderId);
            if (fresh && fresh.id) renderOrderDetails(fresh);
            loadPaymentHistory(currentViewOrderId);
            loadOrders();
        } else {
            showNotification(result?.error || 'Ошибка при добавлении оплаты', 'error');
        }
    } catch (error) {
        console.error('Error adding payment:', error);
        showNotification('Ошибка при добавлении оплаты', 'error');
    }
}

const PAYMENT_METHOD_LABELS = {
    CASH: '💵 Наличные',
    CARD: '💳 Карта',
    TRANSFER: '🏦 Перевод',
    INSTALLMENT: '📅 Рассрочка'
};

async function loadPaymentHistory(orderId) {
    const box = document.getElementById('vPaymentHistory');
    if (!box) return;
    const payments = await OrderAPI.getPayments(orderId);

    if (!Array.isArray(payments) || payments.length === 0) {
        box.innerHTML = '<div class="payment-history-empty">Платежей ещё не было</div>';
        return;
    }

    box.innerHTML = payments.map(p => `
        <div class="payment-history-row">
            <span class="payment-history-amount">${formatCurrency(p.amount)}</span>
            <span class="payment-history-meta">${PAYMENT_METHOD_LABELS[p.method] || p.method} · ${formatDate(p.paymentDate)}</span>
            ${IS_ADMIN ? `<button type="button" class="payment-history-del" title="Удалить платёж (только администратор)" onclick="deletePaymentFromHistory(${p.id})">🗑</button>` : ''}
        </div>
    `).join('');
}

async function deletePaymentFromHistory(paymentId) {
    if (!currentViewOrderId) return;
    if (!confirm('Удалить этот платёж? Сумма будет вычтена из «Оплачено».')) return;

    const result = await OrderAPI.deletePayment(currentViewOrderId, paymentId);
    if (result && result.id) {
        showNotification('Платёж удалён', 'success');
        const fresh = await OrderAPI.getById(currentViewOrderId);
        if (fresh && fresh.id) renderOrderDetails(fresh);
        loadPaymentHistory(currentViewOrderId);
        loadOrders();
    } else {
        showNotification('Не удалось удалить платёж', 'error');
    }
}

function openEditFromView() {
    const id = currentViewOrderId;
    closeViewOrderModal();
    editOrder(id);
}


// ===== СОЗДАНИЕ / РЕДАКТИРОВАНИЕ ЗАКАЗА =====

function resetOrderForm() {
    const form = document.getElementById('createOrderForm');
    form.reset();
    delete form.dataset.editingId;

    document.getElementById('clientId').value = '';
    document.getElementById('clientChosen').hidden = true;
    document.getElementById('clientSearch').hidden = false;
    document.getElementById('clientSearch').value = '';
    cancelCreateClient();

    formClientDevices = [];
    document.getElementById('orderDevice').innerHTML = '<option value="">— не выбрано —</option>';
    document.getElementById('deviceGroup').hidden = true;
    toggleNewDevice(false);
    document.getElementById('orderAssignee').value = '';
    document.getElementById('orderDueDate').value = '';
    document.getElementById('orderWarrantyDays').value = '';

    orderLines = [];
    renderOrderLines();
    const saveToggle = document.getElementById('saveNewToCatalog');
    if (saveToggle) saveToggle.checked = false;

    const attachmentInput = document.getElementById('createAttachmentFiles');
    if (attachmentInput) attachmentInput.value = '';
    clearPendingFiles('createAttachmentFiles');
    renderSelectedFileList('createAttachmentFiles', 'createAttachmentFilesList');
    resetUploadProgress('create');
}

function openCreateOrderForm() {
    resetOrderForm();
    switchOrderFormTab('client');
    // По умолчанию мастер — тот, кто оформляет заказ (можно сменить).
    const me = currentStaffId();
    if (me) document.getElementById('orderAssignee').value = String(me);
    document.getElementById('orderModalTitle').textContent = '➕ Новый заказ';
    document.getElementById('createOrderModal').style.display = 'block';
    setTimeout(() => document.getElementById('clientSearch')?.focus(), 50);
}

function closeCreateOrderForm() {
    document.getElementById('createOrderModal').style.display = 'none';
    clearPendingFiles('createAttachmentFiles');
    renderSelectedFileList('createAttachmentFiles', 'createAttachmentFilesList');
    resetUploadProgress('create');
    cancelCreateClient();
}

async function submitOrder(event) {
    event.preventDefault();

    const form = document.getElementById('createOrderForm');
    const editingId = form.dataset.editingId;

    const clientId = document.getElementById('clientId').value;
    if (!clientId) { showNotification('Выберите или создайте клиента', 'warning'); switchOrderFormTab('client'); return; }

    const deviceDescription = document.getElementById('deviceDescription').value.trim();
    if (!deviceDescription) { showNotification('Опишите устройство и проблему', 'warning'); switchOrderFormTab('client'); return; }

    const notes = document.getElementById('orderNotes').value.trim();
    const materialCost = Math.max(0, Number(document.getElementById('orderMaterialCost').value) || 0);
    const lines = await buildLinesPayload();
    const assigneeId = Number(document.getElementById('orderAssignee').value) || null;
    const deviceId = Number(document.getElementById('orderDevice').value) || null;
    const dueDate = document.getElementById('orderDueDate').value || null;
    const warrantyRaw = document.getElementById('orderWarrantyDays').value.trim();
    const warrantyDays = warrantyRaw === '' ? null : Math.max(0, Math.floor(Number(warrantyRaw) || 0));

    const basePayload = {
        client: { id: clientId },
        deviceDescription,
        notes: notes || null,
        materialCost,
        assigneeId,
        deviceId,
        dueDate,
        warrantyDays,
        lines
    };

    try {
        if (editingId) {
            const result = await OrderAPI.update(editingId, basePayload);
            if (result && result.id) {
                await uploadOrderFiles(editingId, 'createAttachmentFiles');
                showNotification('Заказ обновлён!', 'success');
                closeCreateOrderForm();
                loadOrders();
            } else {
                showNotification(result?.error || 'Ошибка при обновлении заказа', 'error');
            }
        } else {
            const result = await OrderAPI.create({ ...basePayload, status: 'NEW', paidAmount: 0 });
            if (result && result.id) {
                await uploadOrderFiles(result.id, 'createAttachmentFiles');
                showNotification('Заказ создан успешно!', 'success');
                closeCreateOrderForm();
                loadOrders();
            } else {
                showNotification(result?.error || 'Ошибка при создании заказа', 'error');
            }
        }
    } catch (error) {
        console.error('Error saving order:', error);
        showNotification('Ошибка при сохранении заказа', 'error');
    }
}

async function editOrder(id) {
    const order = await OrderAPI.getById(id);
    if (!order) { showNotification('Заказ не найден', 'error'); return; }

    resetOrderForm();
    switchOrderFormTab('client');
    document.getElementById('createOrderForm').dataset.editingId = String(id);
    document.getElementById('orderModalTitle').textContent = `✏️ Редактирование заказа ${order.orderNumber}`;
    document.getElementById('createOrderModal').style.display = 'block';

    if (order.client) await selectClient(order.client);
    if (order.deviceId) document.getElementById('orderDevice').value = String(order.deviceId);
    document.getElementById('deviceDescription').value = order.deviceDescription || '';
    document.getElementById('orderNotes').value = order.notes || '';
    document.getElementById('orderMaterialCost').value = Number(order.materialCost) || 0;
    document.getElementById('orderAssignee').value = order.assigneeId ? String(order.assigneeId) : '';
    document.getElementById('orderDueDate').value = order.dueDate ? String(order.dueDate).slice(0, 10) : '';
    document.getElementById('orderWarrantyDays').value = order.warrantyDays ?? '';

    orderLines = (order.lines || []).map(l => ({
        tempId: ++lineTempSeq,
        serviceId: l.serviceId || null,
        partItemId: l.partItemId || null,
        partCost: Number(l.partCost) || 0,
        name: l.name,
        unitPrice: Number(l.unitPrice) || 0,
        quantity: Math.max(1, Number(l.quantity) || 1)
    }));
    renderOrderLines();
}

// ===== ПОИСК И ФИЛЬТР (на сервере — см. OrderRepository.searchOrders) =====

function searchOrders() {
    ordersPage.q = document.getElementById('searchOrder')?.value?.trim() || '';
    ordersPage.page = 0;
    loadOrders();
}

function filterOrders() {
    ordersPage.status = document.getElementById('statusFilter')?.value || '';
    ordersPage.assignee = document.getElementById('assigneeFilter')?.value || '';
    ordersPage.overdue = !!document.getElementById('overdueFilter')?.checked;
    ordersPage.page = 0;
    loadOrders();
}

// ===== ПРЕДЗАПОЛНЕНИЕ ИЗ КАЛЬКУЛЯТОРА =====

function applyCalculatorPreSelection() {
    const params = new URLSearchParams(window.location.search);
    if (!params.get('fromCalculator')) return;

    const raw = sessionStorage.getItem('calculatorData');
    if (!raw) return;

    let calcData;
    try { calcData = JSON.parse(raw); } catch { return; }
    sessionStorage.removeItem('calculatorData');

    openCreateOrderForm();

    const ids = calcData.serviceIds || [];
    ids.forEach(id => {
        const svc = allServices.find(s => Number(s.id) === Number(id));
        if (svc) addCatalogLine(svc);
    });

    if (calcData.extras && calcData.extras.length) {
        const notesEl = document.getElementById('orderNotes');
        if (notesEl) notesEl.value = `[Калькулятор] ${calcData.extras.join(', ')}`;
    }

    showNotification(
        `Из калькулятора: ${ids.length} услуг · Итого ~${formatCurrency(calcData.totalPrice || 0)}`,
        'info'
    );
}

function initAttachmentInputAndDropzone(inputId, listId, dropzoneId) {
    const input = document.getElementById(inputId);
    const dropzone = document.getElementById(dropzoneId);
    if (!input) return;

    input.addEventListener('change', () => {
        setPendingFiles(inputId, Array.from(input.files || []));
        renderSelectedFileList(inputId, listId);
    });

    if (!dropzone) return;

    dropzone.addEventListener('click', () => input.click());
    dropzone.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            input.click();
        }
    });

    ['dragenter', 'dragover'].forEach(evt => {
        dropzone.addEventListener(evt, (event) => {
            event.preventDefault();
            event.stopPropagation();
            dropzone.classList.add('is-dragover');
        });
    });

    ['dragleave', 'drop'].forEach(evt => {
        dropzone.addEventListener(evt, (event) => {
            event.preventDefault();
            event.stopPropagation();
            dropzone.classList.remove('is-dragover');
        });
    });

    dropzone.addEventListener('drop', (event) => {
        const files = Array.from(event.dataTransfer?.files || []);
        setPendingFiles(inputId, files);
        renderSelectedFileList(inputId, listId);
    });
}

function setPendingFiles(inputId, files) {
    pendingAttachmentFiles[inputId] = Array.from(files || []);
}

function clearPendingFiles(inputId) {
    pendingAttachmentFiles[inputId] = [];
}

function getFilesForInput(inputId) {
    const pending = pendingAttachmentFiles[inputId] || [];
    if (pending.length) return pending;

    const input = document.getElementById(inputId);
    return Array.from((input && input.files) || []);
}

function renderSelectedFileList(inputId, listId) {
    const list = document.getElementById(listId);
    if (!list) return;

    const files = getFilesForInput(inputId);
    if (!files.length) {
        list.textContent = '';
        return;
    }

    list.textContent = `Выбрано файлов: ${files.length} (${files.map(f => f.name).join(', ')})`;
}

function getDocIcon(url) {
    const ext = getFileExtension(url || '');
    if (ext === '.pdf')                        return '📄';
    if (ext === '.doc' || ext === '.docx')     return '📝';
    if (ext === '.xls' || ext === '.xlsx')     return '📊';
    if (ext === '.csv')                        return '📋';
    if (ext === '.txt' || ext === '.rtf')      return '📃';
    return '📎';
}

function getUrlFileName(url) {
    if (!url) return 'файл';
    const parts = url.split('/');
    const raw = parts[parts.length - 1] || 'файл';
    const match = raw.match(/_[0-9a-f-]+(\.[a-z0-9]+)$/i);
    return match ? 'Документ' + match[1] : raw;
}

function renderOrderMedia(order) {
    const container = document.getElementById('vOrderMedia');
    if (!container) return;

    const photos = Array.isArray(order.photoUrls) ? order.photoUrls : [];
    const videos = Array.isArray(order.videoUrls) ? order.videoUrls : [];
    const files  = Array.isArray(order.fileUrls)  ? order.fileUrls  : [];
    setOrderTabCount('orderTabCountFiles', photos.length + videos.length + files.length);

    if (!photos.length && !videos.length && !files.length) {
        container.innerHTML = '<div class="order-media-empty">Нет вложений</div>';
        return;
    }

    const esc = s => (s || '').replace(/'/g, "\\'");

    const photoCards = photos.map((url, i) => `
        <div class="order-media-card">
          <div class="order-media-preview">
            <img src="${url}" alt="Фото ${i + 1}" loading="lazy" onclick="openMediaLightbox('image','${esc(url)}')">
            <div class="order-media-actions">
              <button class="order-media-btn" type="button" onclick="openMediaLightbox('image','${esc(url)}')">👁️ Открыть</button>
              <button class="order-media-btn danger" type="button" onclick="deleteOrderAttachment('${esc(url)}')">🗑️ Удалить</button>
            </div>
          </div>
          <a class="order-media-link" href="#" onclick="openMediaLightbox('image','${esc(url)}');return false;">Фото ${i + 1}</a>
        </div>`).join('');

    const videoCards = videos.map((url, i) => `
        <div class="order-media-card">
          <div class="order-media-preview">
            <video src="${url}" controls preload="metadata"></video>
            <div class="order-media-actions">
              <button class="order-media-btn" type="button" onclick="openMediaLightbox('video','${esc(url)}')">👁️ Открыть</button>
              <button class="order-media-btn danger" type="button" onclick="deleteOrderAttachment('${esc(url)}')">🗑️ Удалить</button>
            </div>
          </div>
          <a class="order-media-link" href="#" onclick="openMediaLightbox('video','${esc(url)}');return false;">Видео ${i + 1}</a>
        </div>`).join('');

    const fileCards = files.map(url => `
        <div class="order-media-card doc-card">
          <div class="order-media-preview">
            <div class="order-media-doc-icon">${getDocIcon(url)}</div>
            <div class="order-media-doc-name">${getUrlFileName(url)}</div>
            <div class="order-media-actions">
              <a class="order-media-btn" href="${url}" target="_blank" download>⬇️ Скачать</a>
              <button class="order-media-btn danger" type="button" onclick="deleteOrderAttachment('${esc(url)}')">🗑️ Удалить</button>
            </div>
          </div>
          <a class="order-media-link" href="${url}" target="_blank" title="${getUrlFileName(url)}">${getUrlFileName(url)}</a>
        </div>`).join('');

    container.innerHTML = photoCards + videoCards + fileCards;
}

async function uploadOrderFiles(orderId, inputId) {
    const input = document.getElementById(inputId);
    const files = getFilesForInput(inputId);
    if (!files.length) return;

    const validation = validateFilesForUpload(files);
    if (!validation.ok) {
        showNotification(validation.message, 'warning');
        return;
    }

    try {
        const scope = inputId === 'createAttachmentFiles' ? 'create' : 'view';
        await uploadAttachmentsWithProgress(orderId, validation.files, scope);
        if (input) input.value = '';
        clearPendingFiles(inputId);
        if (inputId === 'createAttachmentFiles') {
            renderSelectedFileList('createAttachmentFiles', 'createAttachmentFilesList');
        }
        if (inputId === 'vAttachmentFiles') {
            renderSelectedFileList('vAttachmentFiles', 'vAttachmentFilesList');
        }
    } catch (error) {
        showNotification(`Вложения не загружены: ${error.message || 'ошибка'}`, 'warning');
    } finally {
        const scope = inputId === 'createAttachmentFiles' ? 'create' : 'view';
        setTimeout(() => resetUploadProgress(scope), 600);
    }
}

async function uploadAttachmentsFromView() {
    if (!currentViewOrderId) {
        notify('Сначала откройте конкретный заказ через кнопку "👁 Открыть"', 'warning');
        return;
    }

    setUploadProgress('view', 0, 'Проверка файлов...');

    const input = document.getElementById('vAttachmentFiles');
    const files = getFilesForInput('vAttachmentFiles');
    if (!files.length) {
        notify('Выберите файлы для загрузки', 'warning');
        resetUploadProgress('view');
        return;
    }

    const validation = validateFilesForUpload(files);
    if (!validation.ok) {
        notify(validation.message, 'warning');
        resetUploadProgress('view');
        return;
    }

    try {
        const updatedOrder = await uploadAttachmentsWithProgress(currentViewOrderId, validation.files, 'view');
        notify('Вложения загружены', 'success');
        renderOrderMedia(updatedOrder || {});
        loadOrderHistory(currentViewOrderId);
        if (input) input.value = '';
        clearPendingFiles('vAttachmentFiles');
        renderSelectedFileList('vAttachmentFiles', 'vAttachmentFilesList');
        // Вложения не показаны в таблице списка — обновлять allOrders не нужно.
    } catch (error) {
        console.error('Error uploading attachments from view:', error);
        notify(`Ошибка загрузки: ${error.message || 'неизвестно'}`, 'error');
    } finally {
        setTimeout(() => resetUploadProgress('view'), 600);
    }
}

function notify(message, type = 'info') {
    if (typeof showNotification === 'function') {
        showNotification(message, type);
        return;
    }
    window.alert(message);
}

function uploadAttachmentsWithProgress(orderId, files, scope) {
    return new Promise((resolve, reject) => {
        const formData = new FormData();
        files.forEach(file => formData.append('files', file));

        const xhr = new XMLHttpRequest();
        xhr.open('POST', `/api/orders/${orderId}/attachments`);

        const csrf = (typeof getCsrfToken === 'function') ? getCsrfToken() : '';
        const csrfHeader = (typeof getCsrfHeaderName === 'function') ? getCsrfHeaderName() : 'X-CSRF-TOKEN';
        if (csrf && csrfHeader) xhr.setRequestHeader(csrfHeader, csrf);

        xhr.upload.onprogress = (event) => {
            if (!event.lengthComputable) {
                setUploadProgress(scope, 0, 'Загрузка...');
                return;
            }
            const percent = Math.min(100, Math.round((event.loaded / event.total) * 100));
            setUploadProgress(scope, percent, `Загрузка: ${percent}%`);
        };

        xhr.onload = () => {
            if (xhr.status >= 200 && xhr.status < 300) {
                setUploadProgress(scope, 100, 'Готово');
                try {
                    const parsed = JSON.parse(xhr.responseText || '{}');
                    resolve(parsed);
                } catch (e) {
                    reject(new Error('Ошибка чтения ответа сервера'));
                }
                return;
            }

            const message = xhr.responseText || 'Ошибка загрузки вложений';
            reject(new Error(message));
        };

        xhr.onerror = () => reject(new Error('Сетевая ошибка при загрузке'));
        xhr.onabort = () => reject(new Error('Загрузка прервана'));

        setUploadProgress(scope, 0, 'Подготовка загрузки...');
        xhr.send(formData);
    });
}

function setUploadProgress(scope, percent, text) {
    const block = document.getElementById(`${scope}UploadProgress`);
    const bar = document.getElementById(`${scope}UploadProgressBar`);
    const label = document.getElementById(`${scope}UploadProgressText`);
    if (!block || !bar || !label) return;

    block.style.display = 'block';
    bar.style.width = `${Math.max(0, Math.min(100, percent || 0))}%`;
    label.textContent = text || `${percent || 0}%`;
}

function resetUploadProgress(scope) {
    const block = document.getElementById(`${scope}UploadProgress`);
    const bar = document.getElementById(`${scope}UploadProgressBar`);
    const label = document.getElementById(`${scope}UploadProgressText`);
    if (!block || !bar || !label) return;

    bar.style.width = '0%';
    label.textContent = '0%';
    block.style.display = 'none';
}

function validateFilesForUpload(files) {
    const normalized = Array.from(files || []);
    if (!normalized.length) {
        return { ok: false, message: 'Выберите файлы для загрузки', files: [] };
    }

    const validFiles = [];
    for (const file of normalized) {
        const ext = getFileExtension(file.name);
        const isImage    = (file.type || '').startsWith('image/');
        const isVideo    = (file.type || '').startsWith('video/');
        const isDocument = !isImage && !isVideo;

        if (isDocument && !ALLOWED_FILE_EXTENSIONS.has(ext)) {
            return {
                ok: false,
                message: `Недопустимый тип файла: ${file.name}. Разрешены: фото, видео, pdf, doc(x), xls(x), txt, csv, rtf`,
                files: []
            };
        }

        if (isImage && !ALLOWED_IMAGE_EXTENSIONS.has(ext)) {
            return { ok: false, message: `Недопустимое расширение фото: ${file.name}`, files: [] };
        }
        if (isVideo && !ALLOWED_VIDEO_EXTENSIONS.has(ext)) {
            return { ok: false, message: `Недопустимое расширение видео: ${file.name}`, files: [] };
        }

        if (isImage && file.size > MAX_IMAGE_SIZE_BYTES) {
            return { ok: false, message: `Фото слишком большое: ${file.name} (макс. 15MB)`, files: [] };
        }
        if (isVideo && file.size > MAX_VIDEO_SIZE_BYTES) {
            return { ok: false, message: `Видео слишком большое: ${file.name} (макс. 120MB)`, files: [] };
        }
        if (isDocument && file.size > MAX_FILE_SIZE_BYTES) {
            return { ok: false, message: `Файл слишком большой: ${file.name} (макс. 20MB)`, files: [] };
        }

        validFiles.push(file);
    }

    return { ok: true, message: '', files: validFiles };
}

function getFileExtension(fileName) {
    if (!fileName) return '';
    const dot = fileName.lastIndexOf('.');
    if (dot < 0 || dot === fileName.length - 1) return '';
    return fileName.substring(dot).toLowerCase();
}

async function deleteOrderAttachment(attachmentUrl) {
    if (!currentViewOrderId || !attachmentUrl) return;
    const confirmed = await confirmAction('Удалить это вложение из заказа?');
    if (!confirmed) return;

    try {
        const updatedOrder = await OrderAPI.deleteAttachment(currentViewOrderId, attachmentUrl);
        showNotification('Вложение удалено', 'success');
        renderOrderMedia(updatedOrder || {});
        loadOrderHistory(currentViewOrderId);
        // Вложения не показаны в таблице списка — обновлять allOrders не нужно.
    } catch (error) {
        console.error('Error deleting attachment:', error);
        showNotification(`Ошибка удаления: ${error.message || 'неизвестно'}`, 'error');
    }
}

function openMediaLightbox(type, url) {
    const lightbox = document.getElementById('mediaLightbox');
    const content = document.getElementById('mediaLightboxContent');
    if (!lightbox || !content || !url) return;

    if (type === 'video') {
        content.innerHTML = `<video src="${url}" controls autoplay></video>`;
    } else {
        content.innerHTML = `<img src="${url}" alt="Превью">`;
    }

    lightbox.style.display = 'flex';
}

function closeMediaLightbox() {
    const lightbox = document.getElementById('mediaLightbox');
    const content = document.getElementById('mediaLightboxContent');
    if (!lightbox || !content) return;

    lightbox.style.display = 'none';
    content.innerHTML = '';
}

// ===== ЗАКРЫТИЕ МОДАЛОВ =====

window.onclick = function(event) {
    const viewModal   = document.getElementById('viewOrderModal');
    const receiptMod  = document.getElementById('receiptModal');
    const lightbox    = document.getElementById('mediaLightbox');
    // Форму создания/редактирования по клику на фон не закрываем — чтобы не терять введённое.
    if (event.target === viewModal)   closeViewOrderModal();
    if (event.target === receiptMod)  closeReceiptModal();
    if (event.target === lightbox)    closeMediaLightbox();
};

window.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') closeMediaLightbox();
});

// ===== ЧЕК / КВИТАНЦИЯ =====

function togglePrintReceiptBtn(show) {
    const btn = document.getElementById('btnPrintReceipt');
    if (btn) btn.style.display = show ? 'inline-flex' : 'none';
}

function openCurrentReceipt() {
    if (currentViewOrder) openReceiptModal(currentViewOrder);
}

let companySettingsCache = null;
async function getCompanySettings() {
    if (companySettingsCache) return companySettingsCache;
    try {
        const r = await fetch('/api/settings/company', { cache: 'no-store' });
        companySettingsCache = r.ok ? await r.json() : {};
    } catch (e) { companySettingsCache = {}; }
    return companySettingsCache;
}

async function openReceiptModal(order) {
    if (!order) return;
    const isAdmin = (typeof IS_ADMIN !== 'undefined' && IS_ADMIN);
    const ce = isAdmin ? 'true' : 'false';

    const cfg = loadReceiptSettings();
    const company = await getCompanySettings();

    const hint = document.getElementById('receiptEditHint');
    if (hint) hint.style.display = isAdmin ? 'block' : 'none';

    setRField('rCompanyName',    company.name     || cfg.companyName    || 'FixByte');
    setRField('rCompanySub',     company.subtitle || cfg.companySub     || 'Сервисный центр · ремонт техники');
    setRField('rCompanyAddress', company.address  || cfg.companyAddress || '');
    const contacts = [
        company.phone ? 'тел. ' + company.phone : '',
        company.email || ''
    ].filter(Boolean).join('   ');
    setRField('rCompanyContacts', contacts);
    setRField('rOrderNumber',    order.orderNumber  || '—');
    setRField('rOrderDate',      formatDate(order.completedAt || order.updatedAt || order.createdAt || ''));
    setRField('rClientName',     order.client?.name    || '—');
    setRField('rClientPhone',    order.client?.phone   || '');
    setRField('rClientAddress',  order.client?.address || '');
    setRField('rDevice',         order.deviceDescription || '—');
    setRField('rNotes',          order.notes || '—');
    setRField('rTotal',          formatCurrency(order.totalPrice  || 0));
    setRField('rPaid',           formatCurrency(order.paidAmount  || 0));
    setRField('rEmployee',       company.employee || cfg.employee || '________________');

    const balance = (order.totalPrice || 0) - (order.paidAmount || 0);
    setRField('rBalance', formatCurrency(balance));
    const balRow = document.getElementById('rBalanceRow');
    if (balRow) balRow.className = 'receipt-total-row ' + (balance <= 0 ? 'balance-ok' : 'balance-due');

    const tbody = document.getElementById('rServicesTbody');
    if (tbody) {
        const lines = Array.isArray(order.lines) ? order.lines : [];
        tbody.innerHTML = lines.length
            ? lines.map(l => `<tr>
                <td contenteditable="${ce}">${escHtml(l.name || '—')}${l.quantity > 1 ? ' × ' + l.quantity : ''}</td>
                <td contenteditable="${ce}" style="text-align:right;">${formatCurrency(l.lineTotal != null ? l.lineTotal : (l.unitPrice || 0) * (l.quantity || 1))}</td>
              </tr>`).join('')
            : `<tr><td colspan="2" style="color:#94a3b8;text-align:center;padding:12px 0;">Услуги не указаны</td></tr>`;
    }

    document.querySelectorAll('#receiptContent [data-editable]').forEach(el => {
        el.contentEditable = ce;
    });

    initReceiptToggles(isAdmin, cfg.hiddenFields || []);

    document.getElementById('receiptModal').style.display = 'block';
}

function closeReceiptModal() {
    const m = document.getElementById('receiptModal');
    if (m) m.style.display = 'none';
}

function initReceiptToggles(isAdmin, savedHidden = []) {
    const panel = document.getElementById('receiptFieldToggles');
    if (!panel) return;
    panel.style.display = isAdmin ? 'block' : 'none';

    const hiddenSet = new Set(savedHidden);

    panel.querySelectorAll('input[data-toggle-section]').forEach(cb => {
        const sectionId = cb.dataset.toggleSection;
        const shouldHide = hiddenSet.has(sectionId);
        cb.checked = !shouldHide;
        const sec = document.getElementById(sectionId);
        if (sec) sec.style.display = shouldHide ? 'none' : '';
    });

    if (!isAdmin) return;

    panel.querySelectorAll('input[data-toggle-section]').forEach(cb => {
        const fresh = cb.cloneNode(true);
        cb.parentNode.replaceChild(fresh, cb);
        fresh.addEventListener('change', function () {
            const sec = document.getElementById(this.dataset.toggleSection);
            if (sec) sec.style.display = this.checked ? '' : 'none';
        });
    });
}

function setRField(id, value) {
    const el = document.getElementById(id);
    if (el) el.textContent = value;
}

/** Экранирование для innerHTML и атрибутов (кавычки тоже — см. ui-common.js). */
function escHtml(str) {
    return escapeHtml(str);
}

function printReceiptDirect() {
    const receiptEl = document.getElementById('receiptContent');
    if (!receiptEl) return;

    let receiptCss = '';
    try {
        for (const sheet of document.styleSheets) {
            try {
                for (const rule of sheet.cssRules) {
                    if (rule.cssText && /receipt/i.test(rule.selectorText || '')) {
                        receiptCss += rule.cssText + '\n';
                    }
                }
            } catch { /* cross-origin */ }
        }
    } catch { /* ignore */ }

    const win = window.open('', '_blank', 'width=820,height=1060');
    if (!win) { showNotification('Разрешите всплывающие окна для печати', 'warning'); return; }

    const orderNum = document.getElementById('rOrderNumber')?.textContent?.trim() || '';
    win.document.write(`<!DOCTYPE html>
<html lang="ru"><head><meta charset="UTF-8">
<title>Чек ${orderNum}</title>
<style>
body{margin:24px;font-family:'Segoe UI',system-ui,sans-serif;background:#fff;}
[contenteditable]{outline:none!important;background:transparent!important;box-shadow:none!important;}
${receiptCss}
</style></head><body>
${receiptEl.outerHTML}
<script>setTimeout(function(){window.print();},350);<\/script>
</body></html>`);
    win.document.close();
}

async function saveReceiptAsPdf() {
    if (!currentViewOrderId) { showNotification('Нет активного заказа', 'error'); return; }

    const btn = document.getElementById('btnSavePdf');
    const origHtml = btn ? btn.innerHTML : '';
    if (btn) { btn.disabled = true; btn.innerHTML = '⏳ Генерация PDF…'; }

    try {
        if (!window.html2canvas) throw new Error('html2canvas не загружен. Проверьте интернет-соединение и обновите страницу.');
        if (!window.jspdf?.jsPDF) throw new Error('jsPDF не загружен. Проверьте интернет-соединение и обновите страницу.');

        const receiptEl = document.getElementById('receiptContent');

        const editables = [...receiptEl.querySelectorAll('[contenteditable]')];
        editables.forEach(el => el.removeAttribute('contenteditable'));

        const canvas = await window.html2canvas(receiptEl, {
            scale: 2, useCORS: true, backgroundColor: '#ffffff', logging: false
        });

        if (typeof IS_ADMIN !== 'undefined' && IS_ADMIN) {
            editables.forEach(el => el.setAttribute('contenteditable', 'true'));
        }

        const imgData = canvas.toDataURL('image/jpeg', 0.93);
        const { jsPDF } = window.jspdf;
        const pdf = new jsPDF({ orientation: 'portrait', unit: 'mm', format: 'a4' });

        const pageW = pdf.internal.pageSize.getWidth();
        const pageH = pdf.internal.pageSize.getHeight();
        const imgH  = (canvas.height * pageW) / canvas.width;

        if (imgH <= pageH) {
            pdf.addImage(imgData, 'JPEG', 0, 0, pageW, imgH);
        } else {
            let yOffset = 0;
            while (yOffset < imgH) {
                if (yOffset > 0) pdf.addPage();
                pdf.addImage(imgData, 'JPEG', 0, -yOffset, pageW, imgH);
                yOffset += pageH;
            }
        }

        const orderNum = (document.getElementById('rOrderNumber')?.textContent?.trim() || 'order')
                            .replace(/[^a-zA-Z0-9\-_А-Яа-я]/g, '_');
        const fileName = `receipt_${orderNum}_${Date.now()}.pdf`;

        const pdfBlob = pdf.output('blob');
        const pdfFile = new File([pdfBlob], fileName, { type: 'application/pdf' });
        const formData = new FormData();
        formData.append('files', pdfFile);

        const headers = {};
        const csrf = (typeof getCsrfToken === 'function') ? getCsrfToken() : '';
        const csrfHeader = (typeof getCsrfHeaderName === 'function') ? getCsrfHeaderName() : 'X-CSRF-TOKEN';
        if (csrf && csrfHeader) headers[csrfHeader] = csrf;

        const response = await fetch(`/api/orders/${currentViewOrderId}/attachments`, {
            method: 'POST', body: formData, headers
        });

        if (!response.ok) {
            const txt = await response.text();
            throw new Error(txt || 'Ошибка прикрепления PDF к заказу');
        }

        const updatedOrder = await response.json();

        renderOrderMedia(updatedOrder);
        // Вложения не показаны в таблице списка — обновлять allOrders не нужно.

        showNotification('✅ PDF создан и прикреплён к заказу!', 'success');

    } catch (error) {
        console.error('Receipt PDF error:', error);
        showNotification(`Ошибка: ${error.message || 'не удалось создать PDF'}`, 'error');
    } finally {
        if (btn) { btn.disabled = false; btn.innerHTML = origHtml; }
    }
}
