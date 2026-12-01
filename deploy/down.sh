#!/usr/bin/env sh
# Остановка. Том с БД сохраняется.
#   ./down.sh            остановить вместе с Caddy (режим по умолчанию)
#   ./down.sh bridge     обычный режим, без Caddy
#   ./down.sh -v         удалить и данные БД (осторожно; можно с режимом)
set -eu
cd "$(dirname "$0")"

MODE="https"
if [ $# -gt 0 ]; then
    case "$1" in
        -*) ;;                         # ./down.sh -v → режим по умолчанию
        *)  MODE="$1"; shift ;;
    esac
fi

case "$MODE" in
    bridge) FILES="-f docker-compose.yml" ;;
    https)  FILES="-f docker-compose.yml -f docker-compose.https.yml" ;;
    *) echo "usage: $0 [bridge|https] [-v]" >&2; exit 1 ;;
esac

# FILES — список аргументов через пробел, поэтому раскрытие без кавычек.
# shellcheck disable=SC2086
docker compose $FILES down "$@"
