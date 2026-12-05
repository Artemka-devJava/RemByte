-- V3 — FixByte CRM: комментарий для клиента на странице «Статус ремонта».
--
-- Внутренние заметки (orders.notes) клиенту не показываются; этот текст виден
-- на публичной странице /status после проверки номера заказа и телефона.
-- Колонка необязательная: NULL = комментария нет.

ALTER TABLE IF EXISTS orders
    ADD COLUMN IF NOT EXISTS public_comment TEXT NULL;
