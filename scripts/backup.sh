#!/usr/bin/env bash
set -euo pipefail
umask 077
if [[ $# != 2 ]]; then
  echo "Usage: bash scripts/backup.sh ENV_FILE NEW_BACKUP_PATH" >&2; exit 2
fi
env_file=$1
destination=$2
[[ ! -e "$destination" ]] || { echo "Backup already exists" >&2; exit 1; }
compose=(docker compose -p swarail-deploy --env-file "$env_file" -f compose.yaml -f compose.deploy.yaml -f compose.monitoring.yaml)
tmp=$(mktemp "${destination}.tmp.XXXXXX")
trap 'rm -f -- "$tmp"' EXIT
"${compose[@]}" exec -T db pg_dump -U swarail -d swarail -Fc > "$tmp"
[[ -s "$tmp" ]]
# Verify pg_restore can read the archive table of contents.
"${compose[@]}" exec -T db pg_restore --list < "$tmp" >/dev/null
ln -- "$tmp" "$destination"
echo "Created database backup: $destination"
