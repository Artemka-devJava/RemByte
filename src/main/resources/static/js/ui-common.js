/**
 * FixByte CRM — общие UI-утилиты, подключаются везде через
 * fragments/common-scripts.html (uiBase).
 */

// ===== CSRF-токен ко всем изменяющим запросам на свой сервер =====
// Сервер требует токен для POST/PUT/DELETE из браузера (см. SecurityConfig.browserCsrfMatcher).
// Чтобы не править каждый вызов, перехватываем fetch и XMLHttpRequest: токен из
// <meta name="_csrf"> добавляется сам, если запрос идёт на этот же сайт.
(function installCsrfHeader() {
    const SAFE = /^(GET|HEAD|OPTIONS|TRACE)$/i;
    const token = () => document.querySelector('meta[name="_csrf"]')?.getAttribute('content') || '';
    const headerName = () => document.querySelector('meta[name="_csrf_header_name"]')?.getAttribute('content') || 'X-CSRF-TOKEN';
    const sameOrigin = (url) => {
        try { return new URL(url, window.location.href).origin === window.location.origin; } catch { return false; }
    };

    if (window.fetch && !window.fetch.__csrfPatched) {
        const originalFetch = window.fetch.bind(window);
        const patched = function (input, init) {
            init = init || {};
            const isRequest = typeof Request !== 'undefined' && input instanceof Request;
            const method = init.method || (isRequest ? input.method : 'GET');
            const url = isRequest ? input.url : String(input);
            const t = token();
            if (t && !SAFE.test(method) && sameOrigin(url)) {
                const headers = new Headers(init.headers || (isRequest ? input.headers : undefined));
                if (!headers.has(headerName())) headers.set(headerName(), t);
                init = Object.assign({}, init, { headers });
            }
            return originalFetch(input, init);
        };
        patched.__csrfPatched = true;
        window.fetch = patched;
    }

    if (window.XMLHttpRequest && !XMLHttpRequest.prototype.__csrfPatched) {
        const open = XMLHttpRequest.prototype.open;
        const send = XMLHttpRequest.prototype.send;
        const setHeader = XMLHttpRequest.prototype.setRequestHeader;
        XMLHttpRequest.prototype.open = function (method, url) {
            this.__needsCsrf = !SAFE.test(method) && sameOrigin(url);
            this.__csrfSet = false;
            return open.apply(this, arguments);
        };
        XMLHttpRequest.prototype.setRequestHeader = function (name) {
            if (String(name).toLowerCase() === headerName().toLowerCase()) this.__csrfSet = true;
            return setHeader.apply(this, arguments);
        };
        XMLHttpRequest.prototype.send = function () {
            const t = token();
            if (this.__needsCsrf && !this.__csrfSet && t) setHeader.call(this, headerName(), t);
            return send.apply(this, arguments);
        };
        XMLHttpRequest.prototype.__csrfPatched = true;
    }
})();

// ===== Модалки: открыть/закрыть по id =====
// Единая реализация вместо копий на отдельных страницах.
function openModal(id) {
    const el = document.getElementById(id);
    if (el) el.style.display = 'block';
}
function closeModal(id) {
    const el = document.getElementById(id);
    if (el) el.style.display = 'none';
}

// ===== Пагинация таблиц =====
/**
 * Панель страниц под таблицей: «« ‹ 1 … 4 5 [6] 7 8 … 20 › »», счётчик
 * «41–60 из 137» и выбор размера страницы (20/50/100).
 *
 * state: { page (с 0), size, totalPages, totalElements }, shown — строк на текущей странице.
 * handlers: { onPage(page), onSize(size) }.
 */
const PAGE_SIZES = [20, 50, 100];

function renderPager(container, state, shown, handlers) {
    if (!container) return;
    container.innerHTML = '';
    if (!state.totalElements) return;

    const page = state.page;
    const last = Math.max(0, state.totalPages - 1);
    const from = page * state.size + 1;
    const to = Math.min(state.totalElements, from + Math.max(shown, 1) - 1);

    const btn = (label, target, opts = {}) => {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'btn btn-sm ' + (opts.current ? 'btn-primary' : 'btn-secondary') + ' pager-btn';
        b.textContent = label;
        if (opts.title) b.title = opts.title;
        if (opts.current) b.setAttribute('aria-current', 'page');
        if (opts.disabled || opts.current) b.disabled = true;
        else b.addEventListener('click', () => handlers.onPage(target));
        return b;
    };

    const nav = document.createElement('div');
    nav.className = 'pager-pages';
    nav.appendChild(btn('«', 0, { disabled: page === 0, title: 'В начало' }));
    nav.appendChild(btn('‹', page - 1, { disabled: page === 0, title: 'Назад' }));

    // Окно номеров вокруг текущей страницы + первая/последняя.
    const pages = new Set([0, last]);
    for (let p = page - 2; p <= page + 2; p++) if (p >= 0 && p <= last) pages.add(p);
    let prev = -1;
    [...pages].sort((a, b) => a - b).forEach(p => {
        if (p - prev > 1) {
            const gap = document.createElement('span');
            gap.className = 'pager-gap';
            gap.textContent = '…';
            nav.appendChild(gap);
        }
        nav.appendChild(btn(String(p + 1), p, { current: p === page }));
        prev = p;
    });

    nav.appendChild(btn('›', page + 1, { disabled: page >= last, title: 'Вперёд' }));
    nav.appendChild(btn('»', last, { disabled: page >= last, title: 'В конец' }));

    const info = document.createElement('span');
    info.className = 'pagination-info';
    info.textContent = `${from}–${to} из ${state.totalElements}`;

    const sizeLabel = document.createElement('label');
    sizeLabel.className = 'pager-size';
    sizeLabel.textContent = 'По ';
    const select = document.createElement('select');
    PAGE_SIZES.forEach(s => {
        const o = document.createElement('option');
        o.value = s;
        o.textContent = s;
        if (s === state.size) o.selected = true;
        select.appendChild(o);
    });
    select.addEventListener('change', () => handlers.onSize(Number(select.value)));
    sizeLabel.appendChild(select);

    container.appendChild(nav);
    container.appendChild(info);
    container.appendChild(sizeLabel);
}

/** Размер страницы таблицы, запомненный в браузере (у каждой таблицы свой ключ). */
function loadPageSize(key, fallback = 20) {
    try {
        const v = Number(localStorage.getItem('fixbyte-page-size:' + key));
        return PAGE_SIZES.includes(v) ? v : fallback;
    } catch {
        return fallback;
    }
}

function savePageSize(key, size) {
    try { localStorage.setItem('fixbyte-page-size:' + key, String(size)); } catch { /* приватный режим */ }
}

/** Экранирование для вставки пользовательского текста в innerHTML. */
function escapeHtml(value) {
    return String(value ?? '')
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

// ===== Подтверждение действия (замена window.confirm) =====
/**
 * Модалка подтверждения в стиле приложения вместо браузерного confirm().
 * Возвращает Promise<boolean> — true, если подтвердили.
 *
 * Пример: if (!(await confirmAction('Удалить клиента?'))) return;
 */
function confirmAction(message, options) {
    const opts = options || {};
    const title = opts.title || 'Подтверждение';
    const confirmText = opts.confirmText || 'Да, удалить';
    const cancelText = opts.cancelText || 'Отмена';
    const danger = opts.danger !== false;

    return new Promise((resolve) => {
        const modal = document.getElementById('confirmModal');
        if (!modal) { resolve(window.confirm(message)); return; }

        document.getElementById('confirmModalTitle').textContent = title;
        document.getElementById('confirmModalMessage').textContent = message;
        const okBtn = document.getElementById('confirmModalOk');
        const cancelBtn = document.getElementById('confirmModalCancel');
        okBtn.textContent = confirmText;
        okBtn.className = 'btn btn-sm ' + (danger ? 'btn-danger' : 'btn-primary');
        cancelBtn.textContent = cancelText;

        let done = false;
        function finish(result) {
            if (done) return;
            done = true;
            modal.style.display = 'none';
            okBtn.removeEventListener('click', onOk);
            cancelBtn.removeEventListener('click', onCancel);
            modal.removeEventListener('click', onBackdrop);
            document.removeEventListener('keydown', onKey);
            resolve(result);
        }
        function onOk() { finish(true); }
        function onCancel() { finish(false); }
        function onBackdrop(e) { if (e.target === modal) finish(false); }
        function onKey(e) {
            if (e.key === 'Escape') finish(false);
            if (e.key === 'Enter') finish(true);
        }

        okBtn.addEventListener('click', onOk);
        cancelBtn.addEventListener('click', onCancel);
        modal.addEventListener('click', onBackdrop);
        document.addEventListener('keydown', onKey);
        modal.style.display = 'block';
        okBtn.focus();
    });
}

/**
 * Строковый аргумент для inline-обработчика: onclick="fn(${jsArg(title)})".
 * JSON-строка (кавычки, апострофы, обратные слэши экранированы для JS) плюс
 * HTML-экранирование для атрибута — название вида «Mother's "board"» ничего не ломает.
 */
function jsArg(value) {
    return escapeHtml(JSON.stringify(String(value ?? '')));
}
