#!/usr/bin/env sh
# FixByte CRM — запуск через Docker
#   ./up.sh            HTTPS через Caddy (80/443) — боевой режим
#   ./up.sh bridge     без HTTPS: http://<хост>:${HOST_HTTP_PORT:-9087}
set -eu
cd "$(dirname "$0")"

if [ ! -s app/app.jar ]; then
    echo "Нет app/app.jar. Сначала соберите его:  ./build-jar.sh"
    echo "(или вручную: cp <ваш>.jar app/app.jar)"
    exit 1
fi

if [ ! -f .env ]; then
    cp .env.example .env
    echo "Создан deploy/.env — отредактируйте пароли (и параметры HTTPS), затем запустите снова."
    exit 1
fi

MODE="${1:-https}"
case "$MODE" in
    bridge) FILES="-f docker-compose.yml" ;;
    https)  FILES="-f docker-compose.yml -f docker-compose.https.yml" ;;
    *) echo "usage: $0 [bridge|https]" >&2; exit 1 ;;
esac

# Для HTTPS нужны адрес и режим TLS: без них compose упадёт с той же подсказкой,
# но лучше сказать об этом до запуска.
if [ "$MODE" = "https" ]; then
    for v in CRM_SITE_ADDRESS CRM_TLS; do
        if ! grep -qE "^${v}=.+" .env; then
            echo "В deploy/.env не заполнено ${v} — нужно для HTTPS." >&2
            echo "См. комментарии в .env.example (раздел HTTPS)." >&2
            exit 1
        fi
    done
fi

echo "==> docker compose $FILES up -d --build"
# FILES — список аргументов через пробел, поэтому раскрытие без кавычек.
# shellcheck disable=SC2086
docker compose $FILES up -d --build
# shellcheck disable=SC2086
docker compose $FILES ps

echo
case "$MODE" in
    https)
        ADDR="$(grep -E '^CRM_SITE_ADDRESS=' .env | cut -d= -f2 | tr -d '\r')"
        case "$ADDR" in
            http://*|https://*) echo "CRM:  ${ADDR}" ;;
            *)                  echo "CRM:  https://${ADDR}" ;;
        esac
        echo "Порт 9087 наружу закрыт — вход только через Caddy (80/443)."
        echo "Логи прокси:  ./logs.sh https caddy"
        ;;
    *)
        PORT="$(grep -E '^HOST_HTTP_PORT=' .env | cut -d= -f2)"
        echo "CRM:  http://localhost:${PORT:-9087}"
        ;;
esac
