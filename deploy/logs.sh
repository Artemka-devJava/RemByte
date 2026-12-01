#!/usr/bin/env sh
# Логи приложения.  ./logs.sh [bridge|macvlan|https] [app|db|caddy]
set -eu
cd "$(dirname "$0")"

MODE="${1:-bridge}"
SVC="${2:-app}"
case "$MODE" in
    bridge)  FILES="-f docker-compose.yml" ;;
    macvlan) FILES="-f docker-compose.macvlan.yml" ;;
    https)   FILES="-f docker-compose.yml -f docker-compose.https.yml" ;;
    *) echo "usage: $0 [bridge|macvlan|https] [app|db|caddy]" >&2; exit 1 ;;
esac

# FILES — список аргументов через пробел, поэтому раскрытие без кавычек.
# shellcheck disable=SC2086
docker compose $FILES logs -f --tail=200 "$SVC"
