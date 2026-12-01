/**
 * Комплектующие: закупка/продажа деталей и сборных лотов.
 */

let currentView = 'items';
let selectedItemIds = new Set();
let sellContext = null; // { type: 'item'|'lot', id, title }
let allItemsCache = [];
let lastLoadedLots = [];

const SOLD_CATEGORY = '__sold__';

document.addEventListener('DOMContentLoaded', () => {
    switchView('items');
    loadStats();
    loadBudget();
});

// ===== Переключение вида =====

function switchView(view) {
    currentView = view;
    document.getElementById('itemsView').style.display = view === 'items' ? '' : 'none';
    document.getElementById('lotsView').style.display = view === 'lots' ? '' : 'none';
    document.getElementById('viewTabItems').className = 'btn btn-sm ' + (view === 'items' ? 'btn-primary' : 'btn-secondary');
    document.getElementById('viewTabLots').className = 'btn btn-sm ' + (view === 'lots' ? 'btn-primary' : 'btn-secondary');
    if (view === 'items') loadItems(); else loadLots();
}

// ===== Статистика и бюджет =====

async function loadStats() {
    const period = document.getElementById('periodSelect').value;
    let from = null;
    const now = new Date();
    if (period === 'today') { from = new Date(now); from.setHours(0, 0, 0, 0); }
    else if (period === 'week') { from = new Date(now.getTime() - 7 * 86400000); }
    else if (period === 'month') { from = new Date(now.getTime() - 30 * 86400000); }

    const stats = await PartsAPI.getStats(from, null);
    if (!stats) { showNotification('Ошибка загрузки статистики', 'error'); return; }
    document.getElementById('statBalance').textContent = formatCurrency(stats.currentBalance);
    document.getElementById('statProfit').textContent = formatCurrency(stats.profitSum);
    document.getElementById('statRevenue').textContent = formatCurrency(stats.revenueSum);
    document.getElementById('statPurchased').textContent = formatCurrency(stats.purchasedSum);
    document.getElementById('statInventory').textContent = formatCurrency(stats.inventoryValue);
}

async function loadBudget() {
    const budget = await PartsAPI.getBudget();
    if (budget) document.getElementById('budgetInput').value = budget.startingAmount;
}

async function saveBudget() {
    const amount = parseFloat(document.getElementById('budgetInput').value);
    if (Number.isNaN(amount)) { showNotification('Введите число', 'warning'); return; }
    await PartsAPI.setBudget(amount);
    showNotification('Стартовый бюджет сохранён', 'success');
    loadStats();
}

// ===== Детали =====

async function loadItems() {
    const status = document.getElementById('itemStatusFilter').value;
    try {
        const items = await PartsAPI.getAll(status);
        allItemsCache = items;
        selectedItemIds.clear();
        updateMakeLotButton();

        populateCategoryOptions(items);
        renderItemsGrouped();
    } catch (e) {
        console.error('Error loading parts:', e);
        showNotification('Ошибка загрузки комплектующих', 'error');
        const grid = document.getElementById('itemsGrid');
        if (grid) grid.innerHTML = '<p class="empty">Не удалось загрузить — проверьте соединение</p>';
    }
}

function getItemCategories() {
    return Array.from(new Set(allItemsCache.map(i => (i.category || '').trim()).filter(c => c)))
        .sort((a, b) => a.localeCompare(b, 'ru'));
}

function getInStockCategories() {
    return Array.from(new Set(allItemsCache.filter(i => i.status === 'IN_STOCK').map(i => (i.category || '').trim()).filter(c => c)))
        .sort((a, b) => a.localeCompare(b, 'ru'));
}

function populateCategoryOptions(items) {
    const select = document.getElementById('itemCategoryFilter');
    const current = select.value;
    const categories = getInStockCategories();
    const soldCount = allItemsCache.filter(i => i.status === 'SOLD' || i.status === 'USED').length;
    select.innerHTML = '<option value="">Все категории</option>' +
        categories.map(c => `<option value="${escHtml(c)}">${escHtml(c)}</option>`).join('') +
        (soldCount ? `<option value="${SOLD_CATEGORY}">🔴 Продано (${soldCount})</option>` : '');
    if (current === SOLD_CATEGORY || categories.includes(current)) select.value = current;

    const datalist = document.getElementById('categoryList');
    if (datalist) datalist.innerHTML = getItemCategories().map(c => `<option value="${escHtml(c)}">`).join('');
}

// Пагинация для «🔴 Продано» — единственный список на этой странице, который
// растёт неограниченно (проданное не архивируется/не чистится).
const soldItemsPage = { page: 0, size: loadPageSize('parts-sold'), totalPages: 0, totalElements: 0 };

async function renderItemsGrouped() {
    const categoryFilter = document.getElementById('itemCategoryFilter').value;
    const grid = document.getElementById('itemsGrid');

    if (categoryFilter === SOLD_CATEGORY) {
        await loadSoldItemsPage(0);
        return;
    }
    clearSoldItemsPagination();

    if (categoryFilter) {
        const items = allItemsCache.filter(i => i.status === 'IN_STOCK' && (i.category || '').trim() === categoryFilter);
        grid.innerHTML = items.length ? items.map(renderItemCard).join('') : '<p class="empty">Пока нет деталей</p>';
        return;
    }

    const items = allItemsCache.filter(i => i.status === 'IN_STOCK');
    const soldItems = allItemsCache.filter(i => i.status === 'SOLD' || i.status === 'USED');

    if (!items.length && !soldItems.length) { grid.innerHTML = '<p class="empty">Пока нет деталей</p>'; return; }

    const groups = new Map();
    items.forEach(i => {
        const cat = (i.category || '').trim() || 'Без категории';
        if (!groups.has(cat)) groups.set(cat, []);
        groups.get(cat).push(i);
    });
    const sortedCats = Array.from(groups.keys()).sort((a, b) => {
        if (a === 'Без категории') return 1;
        if (b === 'Без категории') return -1;
        return a.localeCompare(b, 'ru');
    });

    // В каждой категории сначала первые STOCK_PREVIEW деталей и «Показать ещё» —
    // обычная пагинация разбила бы группировку по категориям.
    let html = sortedCats.map(cat => {
        const list = groups.get(cat);
        const expanded = expandedStockCategories.has(cat);
        const shown = expanded ? list : list.slice(0, STOCK_PREVIEW);
        const rest = list.length - shown.length;
        return `
        <div class="parts-category-header">${escHtml(cat)}<span class="parts-category-count">${list.length}</span></div>
        ${shown.map(renderItemCard).join('')}
        ${rest > 0 ? `<div class="parts-show-more"><button type="button" class="btn btn-sm btn-secondary"
            onclick="expandStockCategory(${jsArg(cat)})">Показать ещё ${rest}</button></div>` : ''}`;
    }).join('');

    // Тут — только превью последних 20 (allItemsCache и так уже полный список,
    // но не рендерим его целиком без ограничения). Вся история — в отдельном
    // постраничном виде через фильтр «🔴 Продано».
    if (soldItems.length) {
        const preview = soldItems.slice(0, 20);
        html += `
        <div class="parts-category-header" style="color:var(--c-muted);">
            🔴 Продано<span class="parts-category-count">${soldItems.length}</span>
        </div>
        ${preview.map(renderItemCard).join('')}
        ${soldItems.length > preview.length ? `<p class="hint" style="padding:8px 4px;">
            Показаны последние ${preview.length} из ${soldItems.length} —
            <a href="#" onclick="selectSoldCategory();return false;">открыть все</a>
        </p>` : ''}`;
    }

    grid.innerHTML = html;
}

/** Сколько деталей категории показывать сразу (остальное — по кнопке). */
const STOCK_PREVIEW = 12;
const expandedStockCategories = new Set();

function expandStockCategory(cat) {
    expandedStockCategories.add(cat);
    renderItemsGrouped();
}

function selectSoldCategory() {
    const select = document.getElementById('itemCategoryFilter');
    select.value = SOLD_CATEGORY;
    renderItemsGrouped();
}

async function loadSoldItemsPage(page) {
    const grid = document.getElementById('itemsGrid');
    try {
        const result = await PartsAPI.getPage({ page, size: soldItemsPage.size, status: 'SOLD' });
        const items = Array.isArray(result.content) ? result.content : [];
        soldItemsPage.page = result.number || 0;
        soldItemsPage.totalPages = result.totalPages || 0;
        soldItemsPage.totalElements = result.totalElements || 0;
        grid.innerHTML = items.length ? items.map(renderItemCard).join('') : '<p class="empty">Проданных деталей нет</p>';
        renderSoldItemsPagination(items.length);
    } catch (e) {
        console.error('Error loading sold items:', e);
        showNotification('Ошибка загрузки проданных деталей', 'error');
        grid.innerHTML = '<p class="empty">Не удалось загрузить — проверьте соединение</p>';
        clearSoldItemsPagination();
    }
}

function renderSoldItemsPagination(pageItemCount) {
    renderPager(document.getElementById('soldItemsPagination'), soldItemsPage, pageItemCount, {
        onPage: loadSoldItemsPage,
        onSize: (size) => {
            soldItemsPage.size = size;
            savePageSize('parts-sold', size);
            loadSoldItemsPage(0);
        }
    });
}

function clearSoldItemsPagination() {
    const el = document.getElementById('soldItemsPagination');
    if (el) el.innerHTML = '';
}

function renderItemCard(item) {
    const canSell = item.status === 'IN_STOCK' && !item.lotId;
    const canSelect = item.status === 'IN_STOCK' && !item.lotId;
    const soldBlock = item.status === 'USED' ? usedInOrderBlock(item) : item.salePrice != null ? `
        <div class="part-price">Продано: ${formatCurrency(item.salePrice)}
            <span class="${item.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${item.profit >= 0 ? '+' : ''}${formatCurrency(item.profit)})</span>
        </div>` : '';
    const lotBadge = item.lotId ? `<span class="badge" style="background:#ede9fe;color:#6d28d9;">В лоте: ${escHtml(item.lotTitle || '')}</span>` : '';

    return `
    <div class="part-card" style="cursor:pointer;" onclick="openItemCard(${item.id})">
        <div class="part-title">${escHtml(item.title)}</div>
        <div class="part-meta">${escHtml(item.category || '—')}${item.source ? ' · ' + escHtml(item.source) : ''}</div>
        <div class="part-price">Закупка: ${formatCurrency(item.purchasePrice)} · ${formatDate(item.purchaseDate)}</div>
        ${soldBlock}
        <div>
            <span class="status-badge status-${item.status.toLowerCase()}">${partStatusLabel(item)}</span>
            ${lotBadge}
        </div>
        <div class="card-actions" onclick="event.stopPropagation();">
            ${canSelect ? `<label class="checkbox-select"><input type="checkbox" onchange="toggleSelect(${item.id}, this.checked)"> в лот</label>` : ''}
            <button class="btn btn-sm btn-secondary" onclick="openItemPhotos(${item.id}, ${jsArg(item.title)})">📷 Фото</button>
            ${canSell ? `<button class="btn btn-sm btn-success" onclick="openSell('item', ${item.id}, ${jsArg(item.title)})">Продано</button>` : ''}
            ${item.status === 'IN_STOCK' && !item.lotId ? `<button class="btn btn-sm btn-danger" onclick="deleteItem(${item.id})">Удалить</button>` : ''}
        </div>
    </div>`;
}

function toggleSelect(id, checked) {
    if (checked) selectedItemIds.add(id); else selectedItemIds.delete(id);
    updateMakeLotButton();
}

function updateMakeLotButton() {
    document.getElementById('btnMakeLot').style.display = selectedItemIds.size >= 2 ? '' : 'none';
}

async function deleteItem(id) {
    if (!(await confirmAction('Удалить деталь без возможности восстановления?'))) return;
    await PartsAPI.delete(id);
    loadItems();
    loadStats();
}

// ===== Карточка детали (просмотр/редактирование) =====

let currentCardItemId = null;

function openItemCard(id) {
    const item = allItemsCache.find(i => i.id === id);
    if (!item) return;
    currentCardItemId = id;

    set('editItemTitle', item.title);
    set('editItemCategory', item.category);
    set('editItemSource', item.source);
    set('editItemPurchasePrice', item.purchasePrice);
    set('editItemPurchaseDate', item.purchaseDate ? toLocalInputValue(item.purchaseDate) : '');
    set('editItemNotes', item.notes);

    const canSell = item.status === 'IN_STOCK' && !item.lotId;
    const canDelete = item.status === 'IN_STOCK' && !item.lotId;
    document.getElementById('itemCardSellBtn').style.display = canSell ? '' : 'none';
    document.getElementById('itemCardDeleteBtn').style.display = canDelete ? '' : 'none';

    const lotBadge = item.lotId ? `<span class="badge" style="background:#ede9fe;color:#6d28d9;">В лоте: ${escHtml(item.lotTitle || '')}</span>` : '';
    const soldInfo = item.status === 'USED' ? usedInOrderBlock(item) : item.salePrice != null ? `
        <div class="part-price">Продано: ${formatCurrency(item.salePrice)} · ${formatDate(item.saleDate)}
            <span class="${item.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${item.profit >= 0 ? '+' : ''}${formatCurrency(item.profit)})</span>
        </div>` : '';
    document.getElementById('itemCardStatusRow').innerHTML = `
        <span class="status-badge status-${item.status.toLowerCase()}">${partStatusLabel(item)}</span>
        ${lotBadge}
        ${soldInfo}`;

    openModal('itemCardModal');
}

async function submitEditItem(event) {
    event.preventDefault();
    const data = {
        title: val('editItemTitle').trim(),
        category: val('editItemCategory').trim(),
        source: val('editItemSource').trim(),
        purchasePrice: parseFloat(val('editItemPurchasePrice')),
        purchaseDate: val('editItemPurchaseDate') ? toLocalDateTimeParam(val('editItemPurchaseDate')) : null,
        notes: val('editItemNotes').trim()
    };
    const res = await PartsAPI.update(currentCardItemId, data);
    if (!res || res.error) { showNotification('Ошибка: ' + (res ? res.error : 'сервер недоступен'), 'error'); return; }

    closeModal('itemCardModal');
    showNotification('Деталь обновлена', 'success');
    loadItems();
    loadStats();
}

async function deleteItemFromCard() {
    if (!(await confirmAction('Удалить деталь без возможности восстановления?'))) return;
    await PartsAPI.delete(currentCardItemId);
    closeModal('itemCardModal');
    loadItems();
    loadStats();
}

// ===== Создание детали =====

function openCreateItemModal() {
    document.getElementById('createItemForm').reset();
    document.getElementById('itemPurchaseDate').value = nowLocalInputValue();
    document.getElementById('itemSource').value = 'Авито';
    openModal('createItemModal');
}

async function submitCreateItem(event) {
    event.preventDefault();
    const data = {
        title: val('itemTitle').trim(),
        category: val('itemCategory').trim(),
        source: val('itemSource').trim(),
        purchasePrice: parseFloat(val('itemPurchasePrice')),
        purchaseDate: val('itemPurchaseDate') ? toLocalDateTimeParam(val('itemPurchaseDate')) : null,
        notes: val('itemNotes').trim()
    };
    const created = await PartsAPI.create(data);
    if (!created || created.error) { showNotification('Ошибка: ' + (created ? created.error : 'сервер недоступен'), 'error'); return; }

    const photoInput = document.getElementById('itemPhotos');
    if (photoInput.files && photoInput.files.length) {
        await PartsAPI.uploadPhotos(created.id, photoInput.files);
    }

    closeModal('createItemModal');
    showNotification('Деталь добавлена', 'success');
    loadItems();
    loadStats();
}

// ===== Фото детали =====

let currentPhotosItemId = null;

async function openItemPhotos(id, title) {
    currentPhotosItemId = id;
    document.getElementById('itemPhotosTitle').textContent = 'Фото: ' + title;
    document.getElementById('itemPhotosUploadInput').value = '';
    await loadItemPhotos();
    openModal('itemPhotosModal');
}

async function loadItemPhotos() {
    const list = await PartsAPI.getPhotos(currentPhotosItemId);
    const grid = document.getElementById('itemPhotosGrid');
    grid.innerHTML = list.length ? list.map(p => `
        <figure class="photo-cell">
            <img src="${p.url}" alt="фото" loading="lazy">
            <button class="icon-btn photo-del" title="Удалить" onclick="deleteItemPhoto(${p.id})">×</button>
        </figure>`).join('') : '<div class="empty">Фото пока нет</div>';
}

async function uploadItemPhotos() {
    const input = document.getElementById('itemPhotosUploadInput');
    if (!input.files || !input.files.length) { showNotification('Выберите файлы', 'warning'); return; }
    const res = await PartsAPI.uploadPhotos(currentPhotosItemId, input.files);
    if (res && res.error) { showNotification('Ошибка: ' + res.error, 'error'); return; }
    input.value = '';
    loadItemPhotos();
    showNotification('Фото загружены', 'success');
}

async function deleteItemPhoto(photoId) {
    if (!(await confirmAction('Удалить фото?'))) return;
    await PartsAPI.deletePhoto(currentPhotosItemId, photoId);
    loadItemPhotos();
}

// ===== Продажа (деталь или лот) =====

function openSell(type, id, title) {
    sellContext = { type, id, title };
    document.getElementById('sellModalTitle').textContent = 'Продажа: ' + title;
    document.getElementById('sellForm').reset();
    document.getElementById('sellDate').value = nowLocalInputValue();
    openModal('sellModal');
}

async function submitSell(event) {
    event.preventDefault();
    const price = parseFloat(val('sellPrice'));
    const date = val('sellDate');
    const res = sellContext.type === 'item'
        ? await PartsAPI.sell(sellContext.id, price, date)
        : await PartsAPI.sellLot(sellContext.id, price, date);
    if (!res || res.error) { showNotification('Ошибка: ' + (res ? res.error : 'сервер недоступен'), 'error'); return; }

    closeModal('sellModal');
    showNotification('Отмечено как проданное', 'success');
    if (sellContext.type === 'item') loadItems(); else loadLots();
    loadStats();
}

// ===== Лоты =====

async function loadLots() {
    const lots = await PartsAPI.getLots();
    lastLoadedLots = lots;
    const box = document.getElementById('lotsList');
    if (!lots.length) { box.innerHTML = '<p class="empty">Лотов пока нет</p>'; return; }

    box.innerHTML = lots.map(lot => {
        const soldBlock = lot.salePrice != null ? `
            <div class="part-price">Продано: ${formatCurrency(lot.salePrice)}
                <span class="${lot.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${lot.profit >= 0 ? '+' : ''}${formatCurrency(lot.profit)})</span>
            </div>` : `<div class="part-price">Себестоимость: ${formatCurrency(lot.costTotal)}</div>`;
        const itemsHtml = (lot.items || []).map(i => `<li>${escHtml(i.title)} — ${formatCurrency(i.purchasePrice)}</li>`).join('');
        const canSell = lot.status === 'IN_STOCK';

        return `
        <div class="lot-card">
            <div class="part-title">🧩 ${escHtml(lot.title)}
                <span class="status-badge status-${lot.status.toLowerCase()}">${lot.status === 'SOLD' ? 'Продано' : 'В наличии'}</span>
            </div>
            <ul class="lot-items-list">${itemsHtml}</ul>
            ${soldBlock}
            <div class="card-actions">
                ${canSell ? `<button class="btn btn-sm btn-secondary" onclick="openEditLotModal(${lot.id})">✏️ Переименовать</button>` : ''}
                ${canSell ? `<button class="btn btn-sm btn-success" onclick="openSell('lot', ${lot.id}, ${jsArg(lot.title)})">Продано</button>` : ''}
                ${canSell ? `<button class="btn btn-sm btn-danger" onclick="disbandLot(${lot.id})">Разобрать</button>` : ''}
            </div>
        </div>`;
    }).join('');
}

async function disbandLot(id) {
    if (!(await confirmAction('Разобрать лот? Детали вернутся в самостоятельную продажу.', { danger: false, confirmText: 'Разобрать' }))) return;
    const res = await PartsAPI.disbandLot(id);
    if (res && res.error) { showNotification('Ошибка: ' + res.error, 'error'); return; }
    loadLots();
}

function openCreateLotModal() {
    document.getElementById('createLotForm').reset();
    const selected = allItemsCache.filter(i => selectedItemIds.has(i.id));
    document.getElementById('lotItemsPreview').innerHTML = selected.map(i => `<li>${escHtml(i.title)} — ${formatCurrency(i.purchasePrice)}</li>`).join('');
    openModal('createLotModal');
}

async function submitCreateLot(event) {
    event.preventDefault();
    const title = val('lotTitle').trim();
    const itemIds = Array.from(selectedItemIds);
    const res = await PartsAPI.createLot(title, itemIds);
    if (!res || res.error) { showNotification('Ошибка: ' + (res ? res.error : 'сервер недоступен'), 'error'); return; }

    closeModal('createLotModal');
    showNotification('Лот создан', 'success');
    switchView('lots');
    loadStats();
}

/** Переименовать уже собранный лот (без изменения состава) — состав лот,
    в отличие от создания, здесь не трогаем: берём id деталей как есть,
    PartsAPI.updateLot требует их явно, иначе бэкенд обнулит состав лота. */
function openEditLotModal(id) {
    const lot = lastLoadedLots.find(l => l.id === id);
    if (!lot) { showNotification('Лот не найден — обновите список', 'error'); return; }
    document.getElementById('editLotForm').dataset.lotId = String(id);
    document.getElementById('editLotForm').dataset.itemIds = JSON.stringify((lot.items || []).map(i => i.id));
    document.getElementById('editLotTitle').value = lot.title;
    openModal('editLotModal');
}

async function submitEditLot(event) {
    event.preventDefault();
    const form = document.getElementById('editLotForm');
    const id = Number(form.dataset.lotId);
    const itemIds = JSON.parse(form.dataset.itemIds || '[]');
    const title = val('editLotTitle').trim();
    if (!title) { showNotification('Введите название лота', 'warning'); return; }

    const res = await PartsAPI.updateLot(id, title, itemIds);
    if (!res || res.error) { showNotification('Ошибка: ' + (res ? res.error : 'сервер недоступен'), 'error'); return; }

    closeModal('editLotModal');
    showNotification('Лот переименован', 'success');
    loadLots();
}

// ===== Вспомогательное =====
// openModal/closeModal — общие, см. static/js/ui-common.js

function set(id, v) { const el = document.getElementById(id); if (el) el.value = v == null ? '' : v; }
function val(id) { const el = document.getElementById(id); return el ? el.value : ''; }
function escHtml(s) { const d = document.createElement('div'); d.appendChild(document.createTextNode(s == null ? '' : s)); return d.innerHTML; }

function nowLocalInputValue() {
    return toLocalInputValue(new Date());
}

function toLocalInputValue(value) {
    const d = value instanceof Date ? value : new Date(value);
    if (Number.isNaN(d.getTime())) return '';
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** Подпись статуса детали: на складе / продана / стоит в заказе клиента. */
function partStatusLabel(item) {
    if (item.status === 'SOLD') return 'Продано';
    if (item.status === 'USED') return 'В заказе';
    return 'В наличии';
}

/** Деталь поставлена в ремонт: ссылка на заказ вместо «прибыли» (прибыль считается в заказе). */
function usedInOrderBlock(item) {
    const link = item.usedOrderId
        ? `<a href="/orders?open=${Number(item.usedOrderId)}" onclick="event.stopPropagation();">открыть заказ</a>`
        : '';
    return `<div class="part-price">Поставлена в ремонт ${formatDate(item.saleDate)} по себестоимости ${link}</div>`;
}
