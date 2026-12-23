/**
 * Комплектующие: закупка/продажа деталей и сборных лотов.
 */

let currentView = 'items';
let selectedItemIds = new Set();
let sellContext = null; // { type: 'item'|'lot', id, title, cost }
let allItemsCache = [];
let lastLoadedLots = [];

const SOLD_CATEGORY = '__sold__';
/** Сколько деталей категории показывать сразу (остальное — по кнопке). */
const STOCK_PREVIEW = 12;
const SEARCH_PLACEHOLDER = '🔍 Найти по названию, категории, источнику, заметке…';
const expandedStockCategories = new Set();

document.addEventListener('DOMContentLoaded', () => {
    switchView('items');
    loadStats();
    loadBudget();
    loadLotsCount();
});

/** Счётчик лотов во вкладке — не ждём открытия вкладки «Лоты». */
async function loadLotsCount() {
    try {
        const lots = await PartsAPI.getLots();
        lastLoadedLots = Array.isArray(lots) ? lots : [];
        updateTabCount('tabCountLots', lastLoadedLots.length);
    } catch (e) {
        /* счётчик не критичен */
    }
}

// ===== Переключение вида =====

function switchView(view) {
    currentView = view;
    document.getElementById('itemsView').style.display = view === 'items' ? '' : 'none';
    document.getElementById('lotsView').style.display = view === 'lots' ? '' : 'none';

    const itemsTab = document.getElementById('viewTabItems');
    const lotsTab = document.getElementById('viewTabLots');
    if (itemsTab) itemsTab.classList.toggle('active', view === 'items');
    if (lotsTab) lotsTab.classList.toggle('active', view === 'lots');

    // Поиск/сортировка/фильтры относятся только к деталям.
    const toolbar = document.getElementById('itemsToolbar');
    if (toolbar) toolbar.style.display = view === 'items' ? '' : 'none';

    if (view === 'items') loadItems(); else loadLots();
    updateSelectionBar();
}

// ===== Статистика и бюджет =====

let lastQuickPeriod = 'month';

/** Переключение готового периода / «Свой период» (календарь «с» — «по»). */
function onPeriodChange() {
    const period = document.getElementById('periodSelect').value;
    const range = document.getElementById('partsDateRange');
    if (period === 'custom') {
        const fromEl = document.getElementById('statsFrom');
        const toEl = document.getElementById('statsTo');
        if (fromEl && toEl && !fromEl.value && !toEl.value) {
            const now = new Date();
            const days = lastQuickPeriod === 'today' ? 0 : lastQuickPeriod === 'week' ? 6 : 29;
            const from = new Date(now);
            from.setDate(from.getDate() - days);
            fromEl.value = toDateInputValue(from);
            toEl.value = toDateInputValue(now);
        }
        if (range) range.hidden = false;
    } else {
        lastQuickPeriod = period;
        if (range) range.hidden = true;
    }
    loadStats();
}

function toDateInputValue(date) {
    const pad = (n) => String(n).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

async function loadStats() {
    const period = document.getElementById('periodSelect').value;
    const now = new Date();
    const startOfDay = (d) => { const x = new Date(d); x.setHours(0, 0, 0, 0); return x; };
    const endOfDay = (d) => { const x = new Date(d); x.setHours(23, 59, 59, 0); return x; };

    let from = null;
    let to = null;

    if (period === 'today') { from = startOfDay(now); to = endOfDay(now); }
    else if (period === 'week') { from = startOfDay(new Date(now.getTime() - 6 * 86400000)); to = endOfDay(now); }
    else if (period === 'month') { from = startOfDay(new Date(now.getTime() - 29 * 86400000)); to = endOfDay(now); }
    else if (period === 'custom') {
        const fromVal = val('statsFrom');
        const toVal = val('statsTo');
        from = fromVal ? new Date(fromVal + 'T00:00:00') : null;
        to = toVal ? new Date(toVal + 'T23:59:59') : null;
        if (!from && !to) { showNotification('Укажите даты периода «с» и «по»', 'warning'); return; }
        if (from && to && from > to) { showNotification('Дата «с» не может быть позже даты «по»', 'warning'); return; }
        // Подсказки в календаре, чтобы нельзя было выбрать порядок наоборот
        const fromEl = document.getElementById('statsFrom');
        const toEl = document.getElementById('statsTo');
        if (fromEl && toVal) fromEl.max = toVal;
        if (toEl && fromVal) toEl.min = fromVal;
    }

    const stats = await PartsAPI.getStats(from, to);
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
    if (Number.isNaN(amount) || amount < 0) { showNotification('Введите сумму бюджета (0 или больше)', 'warning'); return; }
    await PartsAPI.setBudget(amount);
    showNotification('Стартовый бюджет сохранён', 'success');
    loadStats();
}

// ===== Детали =====

async function loadItems() {
    try {
        // Берём весь список и фильтруем на клиенте: так вкладка «Детали» и счётчики
        // всегда показывают полную картину, независимо от выбранного статуса.
        const items = await PartsAPI.getAll();
        allItemsCache = Array.isArray(items) ? items : [];
        selectedItemIds.clear();
        updateSelectionBar();

        // Противоречивые фильтры сбрасываем, чтобы не получить пустой список.
        const status = document.getElementById('itemStatusFilter')?.value || '';
        const catSelect = document.getElementById('itemCategoryFilter');
        if (catSelect) {
            if (status === 'SOLD' && catSelect.value && catSelect.value !== SOLD_CATEGORY) catSelect.value = '';
            if (status === 'IN_STOCK' && catSelect.value === SOLD_CATEGORY) catSelect.value = '';
        }

        populateCategoryOptions();
        updateTabCount('tabCountItems', allItemsCache.length);
        renderItemsGrouped();
    } catch (e) {
        console.error('Error loading parts:', e);
        showNotification('Ошибка загрузки комплектующих', 'error');
        const grid = document.getElementById('itemsGrid');
        if (grid) grid.innerHTML = '<p class="empty">Не удалось загрузить — проверьте соединение и обновите страницу</p>';
    }
}

function getItemCategories() {
    return Array.from(new Set(allItemsCache.map(i => (i.category || '').trim()).filter(c => c)))
        .sort((a, b) => a.localeCompare(b, 'ru'));
}

function updateTabCount(id, count) {
    const el = document.getElementById(id);
    if (el) el.textContent = String(count || 0);
}

function populateCategoryOptions() {
    const select = document.getElementById('itemCategoryFilter');
    if (!select) return;
    const current = select.value;

    const inStock = allItemsCache.filter(i => i.status === 'IN_STOCK');
    const counts = new Map();
    inStock.forEach(i => {
        const c = (i.category || '').trim();
        if (c) counts.set(c, (counts.get(c) || 0) + 1);
    });
    const categories = Array.from(counts.keys()).sort((a, b) => a.localeCompare(b, 'ru'));
    const soldCount = allItemsCache.filter(i => i.status === 'SOLD' || i.status === 'USED').length;

    select.innerHTML = '<option value="">Все категории</option>' +
        categories.map(c => `<option value="${escHtml(c)}">${escHtml(c)} (${counts.get(c)})</option>`).join('') +
        (soldCount ? `<option value="${SOLD_CATEGORY}">🔴 Вся история продаж (${soldCount})</option>` : '');
    select.value = (current === SOLD_CATEGORY || categories.includes(current)) ? current : '';

    const datalist = document.getElementById('categoryList');
    if (datalist) datalist.innerHTML = getItemCategories().map(c => `<option value="${escHtml(c)}">`).join('');
}

// Пагинация для «🔴 Продано» — единственный список на этой странице, который
// растёт неограниченно (проданное не архивируется/не чистится).
const soldItemsPage = { page: 0, size: loadPageSize('parts-sold'), totalPages: 0, totalElements: 0 };

/** В режиме «Продано» поиск/сортировка не работают (серверная история — постранично). */
function setSoldMode(on) {
    const search = document.getElementById('partsSearch');
    const sort = document.getElementById('partsSort');
    if (search) {
        search.disabled = on;
        search.placeholder = on ? 'Список «Продано» — поиск недоступен' : SEARCH_PLACEHOLDER;
        if (on) search.value = '';
    }
    if (sort) sort.disabled = on;
}

async function renderItemsGrouped() {
    const categoryFilter = document.getElementById('itemCategoryFilter').value;
    const statusFilter = document.getElementById('itemStatusFilter').value;
    const grid = document.getElementById('itemsGrid');
    const summary = document.getElementById('itemsSummary');

    if (categoryFilter === SOLD_CATEGORY) {
        setSoldMode(true);
        if (summary) {
            summary.hidden = false;
            summary.textContent = 'История продаж и деталей в заказах — постранично. Поиск и сортировка доступны в списке деталей без фильтра «Продано».';
        }
        await loadSoldItemsPage(0);
        return;
    }
    setSoldMode(false);
    clearSoldItemsPagination();

    if (!allItemsCache.length) {
        if (summary) summary.hidden = true;
        grid.innerHTML = emptyItemsAllHtml();
        return;
    }

    const q = (document.getElementById('partsSearch')?.value || '').trim().toLowerCase();
    const sort = document.getElementById('partsSort')?.value || 'date-desc';

    const inStockAll = allItemsCache.filter(i => i.status === 'IN_STOCK');
    let inStock = statusFilter === 'SOLD' ? [] : inStockAll.slice();
    if (categoryFilter) inStock = inStock.filter(i => (i.category || '').trim() === categoryFilter);
    if (q) inStock = inStock.filter(i => matchesQuery(i, q));
    inStock = sortItems(inStock, sort);

    const soldAll = statusFilter === 'IN_STOCK' ? [] : allItemsCache.filter(i => i.status === 'SOLD' || i.status === 'USED');
    let soldMatches = q ? soldAll.filter(i => matchesQuery(i, q)) : soldAll.slice();
    soldMatches.sort((a, b) => new Date(b.saleDate || b.purchaseDate || 0) - new Date(a.saleDate || a.purchaseDate || 0));
    const soldPreview = categoryFilter ? [] : soldMatches.slice(0, 20);

    // Подсказка-сводка над списком
    if (summary) {
        const sum = inStock.reduce((s, i) => s + Number(i.purchasePrice || 0), 0);
        if (statusFilter === 'SOLD') {
            summary.hidden = true;
        } else if (q || categoryFilter) {
            summary.hidden = false;
            summary.textContent = `Найдено: ${inStock.length} из ${inStockAll.length} деталей на складе · себестоимость ${formatCurrency(sum)}`;
        } else if (inStockAll.length) {
            summary.hidden = false;
            summary.textContent = `На складе: ${inStockAll.length} деталей · себестоимость ${formatCurrency(sum)}`;
        } else {
            summary.hidden = true;
        }
    }

    if (!inStock.length && !soldPreview.length) {
        grid.innerHTML = emptyFilteredHtml();
        return;
    }

    // Группировка по категориям; внутри группы — первые STOCK_PREVIEW,
    // остальные через «Показать ещё» (обычная пагинация сломала бы группировку).
    const groups = new Map();
    inStock.forEach(i => {
        const cat = (i.category || '').trim() || 'Без категории';
        if (!groups.has(cat)) groups.set(cat, []);
        groups.get(cat).push(i);
    });
    const sortedCats = Array.from(groups.keys()).sort((a, b) => {
        if (a === 'Без категории') return 1;
        if (b === 'Без категории') return -1;
        return a.localeCompare(b, 'ru');
    });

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

    // Продано/в заказах — краткий предпросмотр; полная история — по ссылке.
    if (soldPreview.length) {
        const soldTotal = soldMatches.length;
        html += `
        <div class="parts-category-header parts-category-header--sold">🔴 Продано<span class="parts-category-count">${soldTotal}</span></div>
        ${soldPreview.map(renderItemCard).join('')}
        ${soldTotal > soldPreview.length ? `<p class="hint" style="padding:8px 4px;">
            Показаны последние ${soldPreview.length} из ${soldTotal} —
            <a href="#" onclick="selectSoldCategory();return false;">открыть все</a>
        </p>` : ''}`;
    }

    grid.innerHTML = html;
}

function matchesQuery(item, q) {
    const hay = [item.title, item.category, item.source, item.notes]
        .filter(Boolean).join(' ').toLowerCase();
    return q.split(/\s+/).filter(Boolean).every(part => hay.includes(part));
}

function sortItems(list, sort) {
    const arr = list.slice();
    const dateVal = (i) => new Date(i.purchaseDate || i.createdAt || 0).getTime();
    switch (sort) {
        case 'date-asc': arr.sort((a, b) => dateVal(a) - dateVal(b)); break;
        case 'price-desc': arr.sort((a, b) => Number(b.purchasePrice || 0) - Number(a.purchasePrice || 0)); break;
        case 'price-asc': arr.sort((a, b) => Number(a.purchasePrice || 0) - Number(b.purchasePrice || 0)); break;
        case 'title': arr.sort((a, b) => (a.title || '').localeCompare(b.title || '', 'ru')); break;
        default: arr.sort((a, b) => dateVal(b) - dateVal(a));
    }
    return arr;
}

function emptyItemsAllHtml() {
    return `<div class="parts-empty">
        <div class="parts-empty-icon">📦</div>
        <div class="parts-empty-title">На складе пока нет деталей</div>
        <div class="parts-empty-text">Добавьте первую деталь: название, категория, цена и дата закупки. После этого её можно будет продать или поставить в заказ.</div>
        <button class="btn btn-primary" onclick="openCreateItemModal()">+ Новая деталь</button>
    </div>`;
}

function emptyFilteredHtml() {
    return `<div class="parts-empty">
        <div class="parts-empty-icon">🔍</div>
        <div class="parts-empty-title">Ничего не найдено</div>
        <div class="parts-empty-text">Попробуйте изменить поиск, категорию или статус.</div>
        <button class="btn btn-secondary" onclick="resetItemFilters()">Сбросить фильтры</button>
    </div>`;
}

function resetItemFilters() {
    const search = document.getElementById('partsSearch');
    const sort = document.getElementById('partsSort');
    const cat = document.getElementById('itemCategoryFilter');
    const status = document.getElementById('itemStatusFilter');
    if (search) search.value = '';
    if (sort) sort.value = 'date-desc';
    if (cat) cat.value = '';
    if (status) status.value = '';
    renderItemsGrouped();
}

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

// ===== Карточки деталей =====

function renderItemCard(item) {
    const canSell = item.status === 'IN_STOCK' && !item.lotId;
    const canSelect = item.status === 'IN_STOCK' && !item.lotId;
    const soldBlock = item.status === 'USED' ? usedInOrderBlock(item) : item.salePrice != null ? `
        <div class="part-price">Продано: <b>${formatCurrency(item.salePrice)}</b>
            <span class="${item.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${item.profit >= 0 ? '+' : ''}${formatCurrency(item.profit)})</span>
        </div>` : '';
    const lotBadge = item.lotId ? `<span class="badge lot-badge">🧩 В лоте: ${escHtml(item.lotTitle || '')}</span>` : '';
    const notes = item.notes
        ? `<div class="part-notes" title="${escHtml(item.notes)}">${escHtml(shortenText(item.notes, 90))}</div>`
        : '';

    return `
    <div class="part-card" title="Открыть карточку детали" onclick="openItemCard(${item.id})">
        ${partMediaHtml(item.previewUrl, item.title)}
        <div class="part-title">${escHtml(item.title)}</div>
        <div class="part-meta">${escHtml(item.category || 'Без категории')}${item.source ? ' · ' + escHtml(item.source) : ''}</div>
        <div class="part-price">Закупка: <b>${formatCurrency(item.purchasePrice)}</b> · ${formatDate(item.purchaseDate)}</div>
        ${notes}
        ${soldBlock}
        <div class="part-badges">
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

function shortenText(s, max) {
    const t = String(s || '').trim();
    return t.length > max ? t.slice(0, max - 1) + '…' : t;
}

/** Превью детали: первое фото, а если его нет (или картинка не загрузилась) — заглушка. */
function partPlaceholderHtml() {
    return `<div class="part-media-empty"><span class="part-media-icon">📦</span><span>Нет фото</span></div>`;
}

function partMediaHtml(url, alt) {
    if (url) {
        return `<div class="part-media">
            <img src="${escHtml(url)}" alt="${escHtml(alt || 'Фото детали')}" loading="lazy"
                 onerror="partMediaFallback(this)">
        </div>`;
    }
    return `<div class="part-media part-media--empty">${partPlaceholderHtml()}</div>`;
}

function partMediaFallback(img) {
    if (!img || !img.parentElement) return;
    img.parentElement.classList.add('part-media--empty');
    img.parentElement.innerHTML = partPlaceholderHtml();
}

/** Для лота-обложки берём фото первой детали, у которой оно есть. */
function lotPreviewUrl(lot) {
    const items = lot.items || [];
    const withPhoto = items.find(i => i.previewUrl);
    return withPhoto ? withPhoto.previewUrl : null;
}

function toggleSelect(id, checked) {
    if (checked) selectedItemIds.add(id); else selectedItemIds.delete(id);
    updateSelectionBar();
}

/** Панель выбранных для лота: видна, пока выбрана хотя бы одна деталь. */
function updateSelectionBar() {
    const bar = document.getElementById('selectionBar');
    if (!bar) return;
    const n = selectedItemIds.size;
    if (!n || currentView !== 'items') { bar.hidden = true; return; }

    const selected = allItemsCache.filter(i => selectedItemIds.has(i.id));
    const sum = selected.reduce((s, i) => s + Number(i.purchasePrice || 0), 0);
    const info = document.getElementById('selectionInfo');
    if (info) info.textContent = `Выбрано: ${n} ${plural(n, 'деталь', 'детали', 'деталей')} · себестоимость ${formatCurrency(sum)}`;

    const btn = document.getElementById('btnMakeLot');
    if (btn) {
        btn.disabled = n < 2;
        btn.title = n < 2 ? 'Для лота выберите минимум 2 детали' : '';
        btn.textContent = n < 2 ? '🧩 Собрать лот (нужно ещё 1)' : '🧩 Собрать лот';
    }
    bar.hidden = false;
}

function clearSelection() {
    selectedItemIds.clear();
    document.querySelectorAll('#itemsGrid .checkbox-select input[type="checkbox"]')
        .forEach(cb => { cb.checked = false; });
    updateSelectionBar();
}

function plural(n, one, few, many) {
    const m10 = n % 10, m100 = n % 100;
    if (m10 === 1 && m100 !== 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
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

    const lotBadge = item.lotId ? `<span class="badge lot-badge">🧩 В лоте: ${escHtml(item.lotTitle || '')}</span>` : '';
    const soldInfo = item.status === 'USED' ? usedInOrderBlock(item) : item.salePrice != null ? `
        <div class="part-price">Продано: <b>${formatCurrency(item.salePrice)}</b> · ${formatDate(item.saleDate)}
            <span class="${item.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${item.profit >= 0 ? '+' : ''}${formatCurrency(item.profit)})</span>
        </div>` : '';
    document.getElementById('itemCardStatusRow').innerHTML = `
        <span class="status-badge status-${item.status.toLowerCase()}">${partStatusLabel(item)}</span>
        ${lotBadge}
        ${soldInfo}
        <div class="part-price">Закупка: <b>${formatCurrency(item.purchasePrice)}</b> · ${formatDate(item.purchaseDate)}</div>`;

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
    loadItems();
    showNotification('Фото загружены', 'success');
}

async function deleteItemPhoto(photoId) {
    if (!(await confirmAction('Удалить фото?'))) return;
    await PartsAPI.deletePhoto(currentPhotosItemId, photoId);
    loadItemPhotos();
    loadItems();
}

// ===== Продажа (деталь или лот) =====

function openSell(type, id, title) {
    sellContext = { type, id, title, cost: 0 };
    if (type === 'item') {
        const item = allItemsCache.find(i => i.id === id);
        if (item) sellContext.cost = Number(item.purchasePrice) || 0;
    } else {
        const lot = lastLoadedLots.find(l => l.id === id);
        if (lot) sellContext.cost = Number(lot.costTotal) || 0;
    }
    document.getElementById('sellModalTitle').textContent = 'Продажа: ' + title;
    document.getElementById('sellForm').reset();
    document.getElementById('sellDate').value = nowLocalInputValue();
    updateSellInfo();
    openModal('sellModal');
}

/** Подсказка в окне продажи: себестоимость и прибыль при введённой цене. */
function updateSellInfo() {
    const box = document.getElementById('sellInfo');
    if (!box || !sellContext) return;
    const cost = Number(sellContext.cost) || 0;
    const priceRaw = val('sellPrice');
    const price = priceRaw === '' ? NaN : parseFloat(priceRaw);

    let html = `Себестоимость: <b>${formatCurrency(cost)}</b>`;
    if (!Number.isNaN(price)) {
        const profit = price - cost;
        const cls = profit >= 0 ? 'profit-pos' : 'profit-neg';
        const pct = cost > 0 ? ` <span class="sell-info-note">(${Math.round(profit / cost * 100)}%)</span>` : '';
        html += `<br>Прибыль: <b class="${cls}">${profit >= 0 ? '+' : ''}${formatCurrency(profit)}</b>${pct}`;
    } else {
        html += '<br><span class="sell-info-note">Введите цену продажи — посчитаем прибыль.</span>';
    }
    box.innerHTML = html;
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
    lastLoadedLots = Array.isArray(lots) ? lots : [];
    updateTabCount('tabCountLots', lastLoadedLots.length);

    const box = document.getElementById('lotsList');
    const summary = document.getElementById('lotsSummary');
    const active = lastLoadedLots.filter(l => l.status === 'IN_STOCK').length;
    if (summary) {
        summary.textContent = lastLoadedLots.length
            ? `Лотов: ${lastLoadedLots.length} · в наличии: ${active} · продано: ${lastLoadedLots.length - active}`
            : '';
    }

    if (!lastLoadedLots.length) { box.innerHTML = emptyLotsHtml(); return; }
    box.innerHTML = lastLoadedLots.map(renderLotCard).join('');
}

function emptyLotsHtml() {
    return `<div class="parts-empty">
        <div class="parts-empty-icon">🧩</div>
        <div class="parts-empty-title">Лотов пока нет</div>
        <div class="parts-empty-text">Лот — это несколько деталей, которые продаются вместе одной суммой. Отметьте «в лот» две и более детали во вкладке «Детали» и нажмите «Собрать лот».</div>
        <button class="btn btn-primary" onclick="switchView('items')">Перейти к деталям</button>
    </div>`;
}

function renderLotCard(lot) {
    const canSell = lot.status === 'IN_STOCK';
    const items = lot.items || [];
    const itemsHtml = items.map(i =>
        `<li><span>${escHtml(i.title)}</span><span class="lot-item-price">${formatCurrency(i.purchasePrice)}</span></li>`).join('');
    const soldBlock = lot.salePrice != null ? `
        <div class="part-price">Продано: <b>${formatCurrency(lot.salePrice)}</b>
            <span class="${lot.profit >= 0 ? 'profit-pos' : 'profit-neg'}">(${lot.profit >= 0 ? '+' : ''}${formatCurrency(lot.profit)})</span>
        </div>` : `<div class="part-price">Себестоимость: <b>${formatCurrency(lot.costTotal)}</b></div>`;

    return `
    <div class="lot-card">
        <div class="lot-head">
            <div class="lot-cover">${partMediaHtml(lotPreviewUrl(lot), lot.title)}</div>
            <div class="lot-head-main">
                <div class="part-title">🧩 ${escHtml(lot.title)}</div>
                <div class="lot-meta">Деталей: ${items.length}</div>
                <span class="status-badge status-${lot.status.toLowerCase()}">${lot.status === 'SOLD' ? 'Продано' : 'В наличии'}</span>
            </div>
        </div>
        <ul class="lot-items-list">${itemsHtml}</ul>
        ${soldBlock}
        <div class="card-actions">
            ${canSell ? `<button class="btn btn-sm btn-secondary" onclick="openEditLotModal(${lot.id})">✏️ Переименовать</button>` : ''}
            ${canSell ? `<button class="btn btn-sm btn-success" onclick="openSell('lot', ${lot.id}, ${jsArg(lot.title)})">Продано</button>` : ''}
            ${canSell ? `<button class="btn btn-sm btn-danger" onclick="disbandLot(${lot.id})">Разобрать</button>` : ''}
        </div>
    </div>`;
}

async function disbandLot(id) {
    if (!(await confirmAction('Разобрать лот? Детали вернутся в самостоятельную продажу.', { danger: false, confirmText: 'Разобрать' }))) return;
    const res = await PartsAPI.disbandLot(id);
    if (res && res.error) { showNotification('Ошибка: ' + res.error, 'error'); return; }
    loadLots();
}

function openCreateLotModal() {
    const selected = allItemsCache.filter(i => selectedItemIds.has(i.id));
    document.getElementById('createLotForm').reset();
    document.getElementById('lotItemsPreview').innerHTML = selected
        .map(i => `<li><span>${escHtml(i.title)}</span><span class="lot-item-price">${formatCurrency(i.purchasePrice)}</span></li>`)
        .join('');
    const total = selected.reduce((s, i) => s + Number(i.purchasePrice || 0), 0);
    const totalEl = document.getElementById('lotItemsTotal');
    if (totalEl) totalEl.textContent = `Себестоимость лота: ${formatCurrency(total)}`;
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
    selectedItemIds.clear();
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
