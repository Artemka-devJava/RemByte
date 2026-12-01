# FixByte CRM v2.2.0

FixByte CRM — веб-система для сервиса ремонта ПК/ноутбуков: клиенты, заказы, услуги, канбан, чат, вложения, плагины, бэкапы и desktop-клиент.

## Что осталось по документации

В проекте оставлено **только 3 файла документации**:

1. `README.md` (этот файл) — быстрый старт и обзор
2. `OPERATIONS.md` — эксплуатация, Docker, бэкапы, восстановление, диагностика
3. `CLIENTS_AND_PLUGINS.md` — desktop/mobile клиенты и система плагинов

---

## Быстрый старт (локально)

### Требования

- Java 17+
- Maven 3.9+
- MariaDB 11+ (или локально через Docker)

### Запуск

```powershell
Set-Location "C:\JavaProject\RemByte"
mvn spring-boot:run
```

После старта приложение обычно доступно по адресу:

- `http://localhost:9087`

---

## Быстрый старт (Docker)

```powershell
Set-Location "C:\JavaProject\RemByte"
docker compose up -d --build
```

Сервисы по умолчанию:

- App: `http://localhost:9087`
- MariaDB: `localhost:9092`

Подробно про контейнеры, volume и обновление: `OPERATIONS.md`.

---

## HTTPS (Caddy)

HTTPS включается поверх обычного `deploy/docker-compose.yml` отдельным файлом,
чтобы не усложнять локальный запуск. Нужен Docker Compose **2.24+** (в
`docker-compose.https.yml` используется тег `!reset`).

```powershell
Set-Location deploy
# .env: домен с открытыми 80/443 (сертификат Let's Encrypt выпускается сам)
#   CRM_SITE_ADDRESS=crm.example.ru
#   CRM_TLS=admin@example.ru
# .env: только локальная сеть (Caddy выпускает свой сертификат)
#   CRM_SITE_ADDRESS=https://192.168.1.242
#   CRM_TLS=internal
docker compose -f docker-compose.yml -f docker-compose.https.yml up -d --build
```

- Порт приложения `9087` наружу больше **не публикуется** — вход только через
  Caddy (80/443).
- WebSocket чата (`/ws/chat/...`) проксируется автоматически.
- Для `CRM_TLS=internal` один раз установите корневой сертификат Caddy на
  ПК и телефоны, иначе браузер будет ругаться на самоподписанный:
  `docker compose -f docker-compose.yml -f docker-compose.https.yml exec caddy cat /data/caddy/pki/authorities/local/root.crt`.
- `X-Forwarded-*` приложение учитывает (`server.forward-headers-strategy=native`):
  ссылки строятся на https, а лимит попыток на `/status` видит реальный IP
  клиента, а не адрес контейнера Caddy.
- Логи прокси: `docker compose -f docker-compose.yml -f docker-compose.https.yml logs -f caddy`.

Конфигурация прокси — `deploy/caddy/Caddyfile`, переменные — `deploy/.env.example`
(раздел «HTTPS»). Диагностика и обновление — `OPERATIONS.md`.

---

## Основные разделы CRM

- Панель управления (дашборд)
- Клиенты
- Заказы
- Услуги и категории услуг
- Калькулятор ремонта
- Чат (встроенный модуль)
- Канбан-доски (персональные, с колонками и карточками)
- Настройки (пользователи, темы, бэкап/восстановление, плагины)

---

## Авторизация и учётки

Логины и пароли настраиваются через переменные окружения (`.env`) и/или Spring properties.

Файлы с настоящими паролями (`.env`, `.env.docker`, `deploy/.env`) в git **не
хранятся** — скопируйте образец и впишите свои значения:

```powershell
Copy-Item .env.example .env
Copy-Item .env.docker.example .env.docker
```

Минимум проверьте:

- `FIXBYTE_ADMIN_USERNAME`
- `FIXBYTE_ADMIN_PASSWORD`
- `FIXBYTE_OPERATOR_USERNAME`
- `FIXBYTE_OPERATOR_PASSWORD`

Пароли из окружения используются только для создания первых пользователей на
пустой базе. В БД они хранятся как BCrypt-хэш; дальше пароли меняются в
разделе «Пользователи» (не короче 6 символов).

Пример конфигурации и рекомендации по prod-настройкам: `OPERATIONS.md`.

---

## Вложения и хранение данных

- База данных: MariaDB
- Вложения заказов (фото/видео/файлы) хранятся в БД
- Бэкап/restore учитывает пользовательские данные и вложения

Сценарии бэкапа и восстановления: `OPERATIONS.md`.

---

## Плагины и клиенты

- Веб-плагины (sandbox-режим)
- Desktop-клиент (Electron)
- Mobile WebView-клиент (Android проект)

См. `CLIENTS_AND_PLUGINS.md`.

---

## Версия

Текущая версия проекта: **2.2.0**. Версия зашита в `pom.xml`
(`<version>`), при `mvn package` попадает в `META-INF/build-info.properties`
и показывается в веб-интерфейсе (низ бокового меню и страница входа) — так
всегда видно, какая сборка реально запущена на сервере.
