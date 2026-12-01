#!/usr/bin/env sh
# Остановка. Том с БД сохраняется.
#   ./down.sh            обычный режим
#   ./down.sh macvlan
#   ./down.sh https      остановить вместе с Caddy
#   ./down.sh bridge -v  удалить и данные БД (осторожно)
set -eu
cd "$(dirname "$0")"

MODE="${1:-bridge}"
shift 2>/dev/null || true
case "$MODE" in
    bridge)  FILES="-f docker-compose.yml" ;;
    macvlan) FILES="-f docker-compose.macvlan.yml" ;;
    https)   FILES="-f docker-compose.yml -f docker-compose.https.yml" ;;
    *) echo "usage: $0 [bridge|macvlan|https] [-v]" >&2; exit 1 ;;
esac

# FILES — список аргументов через пробел, поэтому раскрытие без кавычек.
# shellcheck disable=SC2086
docker compose $FILES down "$@"
