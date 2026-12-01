#!/usr/bin/env sh
# Логи.  ./logs.sh [bridge|https] [app|db|caddy]
#   ./logs.sh            приложение (режим https по умолчанию)
#   ./logs.sh db         логи БД
#   ./logs.sh caddy      логи прокси
set -eu
cd "$(dirname "$0")"

MODE="https"
SVC="app"
for a in "$@"; do
    case "$a" in
        bridge|https) MODE="$a" ;;
        *)            SVC="$a" ;;
    esac
done

case "$MODE" in
    bridge) FILES="-f docker-compose.yml" ;;
    https)  FILES="-f docker-compose.yml -f docker-compose.https.yml" ;;
    *) echo "usage: $0 [bridge|https] [app|db|caddy]" >&2; exit 1 ;;
esac

# FILES — список аргументов через пробел, поэтому раскрытие без кавычек.
# shellcheck disable=SC2086
docker compose $FILES logs -f --tail=200 "$SVC"
