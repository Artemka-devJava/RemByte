-- =====================================================================
--  V2 — FixByte CRM 2.1
--
--  1. Денежные колонки: DOUBLE → DECIMAL(12,2) (копеечные погрешности).
--  2. Заказ: мастер, срок готовности, устройство клиента, гарантия,
--     ссылка на исходный заказ для гарантийного случая.
--  3. Строка заказа: деталь со склада; деталь: в каком заказе стоит.
--  4. Услуга: гарантийный срок по умолчанию.
--  5. История изменений заказа (order_events).
--
--  Написано так, чтобы выполняться и на базе, созданной V1, и на старой базе,
--  которую Flyway пометил baseline-ом (её могли создать Hibernate или ручные
--  SQL разных лет): IF EXISTS / IF NOT EXISTS везде, где таблица или колонка
--  могли отсутствовать.
-- =====================================================================

-- ── 1. Деньги ──────────────────────────────────────────────────────

ALTER TABLE IF EXISTS orders
    MODIFY COLUMN IF EXISTS total_price   DECIMAL(12,2) NOT NULL,
    MODIFY COLUMN IF EXISTS paid_amount   DECIMAL(12,2) NOT NULL,
    MODIFY COLUMN IF EXISTS material_cost DECIMAL(12,2) NOT NULL DEFAULT 0;

ALTER TABLE IF EXISTS order_lines
    MODIFY COLUMN IF EXISTS unit_price DECIMAL(12,2) NOT NULL;

ALTER TABLE IF EXISTS payments
    MODIFY COLUMN IF EXISTS amount DECIMAL(12,2) NOT NULL;

ALTER TABLE IF EXISTS services
    MODIFY COLUMN IF EXISTS base_price DECIMAL(12,2) NOT NULL;

ALTER TABLE IF EXISTS part_items
    MODIFY COLUMN IF EXISTS purchase_price DECIMAL(12,2) NOT NULL,
    MODIFY COLUMN IF EXISTS sale_price     DECIMAL(12,2) NULL;

ALTER TABLE IF EXISTS part_lots
    MODIFY COLUMN IF EXISTS sale_price DECIMAL(12,2) NULL;

ALTER TABLE IF EXISTS parts_budget
    MODIFY COLUMN IF EXISTS starting_amount DECIMAL(12,2) NOT NULL;

-- ── 2. Заказ ───────────────────────────────────────────────────────

ALTER TABLE IF EXISTS orders
    ADD COLUMN IF NOT EXISTS assignee_id        BIGINT NULL,
    ADD COLUMN IF NOT EXISTS due_date           DATE   NULL,
    ADD COLUMN IF NOT EXISTS device_id          BIGINT NULL,
    ADD COLUMN IF NOT EXISTS warranty_days      INT    NULL,
    ADD COLUMN IF NOT EXISTS warranty_parent_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_orders_assignee ON orders (assignee_id);
CREATE INDEX IF NOT EXISTS idx_orders_due_date ON orders (due_date);
CREATE INDEX IF NOT EXISTS idx_orders_device   ON orders (device_id);

ALTER TABLE orders
    ADD CONSTRAINT fk_orders_assignee FOREIGN KEY IF NOT EXISTS (assignee_id) REFERENCES app_users (id),
    ADD CONSTRAINT fk_orders_device   FOREIGN KEY IF NOT EXISTS (device_id)   REFERENCES client_devices (id);

-- ── 3. Детали со склада в заказах ─────────────────────────────────

ALTER TABLE IF EXISTS order_lines
    ADD COLUMN IF NOT EXISTS part_item_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_order_lines_part_item ON order_lines (part_item_id);

ALTER TABLE IF EXISTS part_items
    ADD COLUMN IF NOT EXISTS used_order_id BIGINT NULL;

-- ── 4. Гарантия по умолчанию у услуги ─────────────────────────────

ALTER TABLE IF EXISTS services
    ADD COLUMN IF NOT EXISTS warranty_days INT NULL;

-- ── 5. История изменений заказа ───────────────────────────────────

CREATE TABLE IF NOT EXISTS order_events (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    order_id   BIGINT       NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    username   VARCHAR(100) NOT NULL,
    type       VARCHAR(20)  NOT NULL,
    message    TEXT         NOT NULL,
    PRIMARY KEY (id),
    KEY idx_order_events_order (order_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
