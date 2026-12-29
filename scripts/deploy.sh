#!/usr/bin/env bash
# Run from the reviewed checkout on the prepared deployment host.
set -euo pipefail
umask 077
if [[ $# != 2 ]]; then
  echo "Usage: bash scripts/deploy.sh ENV_FILE BACKUP_DIRECTORY" >&2; exit 2
fi
env_file=$(realpath "$1")
backups=$(realpath -m "$2")
# Deployment secrets are plain, non-shell KEY=value; don't source or print them.
host=$(python3 - "$env_file" <<'PY'
import base64, pathlib, re, sys, stat
p=pathlib.Path(sys.argv[1])
if stat.S_IMODE(p.stat().st_mode)&0o077:
    sys.exit("Deployment environment file must have mode 0600 (or more restrictive).")
values={}
for line in p.read_text().splitlines():
    line=line.strip()
    if not line or line.startswith("#"): continue
    key, sep, val=line.partition("=")
    if not sep or key in values or not re.fullmatch(r"[A-Z_][A-Z0-9_]*",key):
        sys.exit("Invalid or duplicate deployment environment key.")
    if key not in {"SWARAIL_DB_PASSWORD","SWARAIL_GRAFANA_PASSWORD","SWARAIL_JWT_SECRET","SWARAIL_SITE_ADDRESS"}:
        sys.exit("Unexpected deployment environment key.")
    values[key]=val
for key in ("SWARAIL_DB_PASSWORD","SWARAIL_GRAFANA_PASSWORD"):
    if not re.fullmatch(r"[A-Za-z0-9]{24,128}",values.get(key,"")):
        sys.exit(f"{key}: use at least 24 random alphanumeric characters.")
try:
    if len(base64.b64decode(values.get("SWARAIL_JWT_SECRET",""),validate=True))<32:
        raise ValueError("short key")
except Exception:
    sys.exit("SWARAIL_JWT_SECRET must be base64-encoded 32+ random bytes.")
host=values.get("SWARAIL_SITE_ADDRESS","")
if not re.fullmatch(r"(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,63}",host):
    sys.exit("SWARAIL_SITE_ADDRESS must be a real public DNS hostname, not an IP address or HTTP URL.")
print(host)
PY
)
unset SWARAIL_DB_PASSWORD SWARAIL_GRAFANA_PASSWORD SWARAIL_JWT_SECRET SWARAIL_SITE_ADDRESS
mkdir -p "$backups"
compose=(docker compose -p swarail-deploy --env-file "$env_file" -f compose.yaml -f compose.deploy.yaml -f compose.monitoring.yaml)
"${compose[@]}" config --quiet
if [[ -n $("${compose[@]}" ps -q --status running db) ]]; then
  bash scripts/backup.sh "$env_file" "$backups/swarail-$(date -u +%Y%m%dT%H%M%SZ).dump"
fi
# Build serially on modest instances; preserve named database, Kafka and monitoring volumes.
COMPOSE_PARALLEL_LIMIT=1 "${compose[@]}" build
"${compose[@]}" up -d --wait --wait-timeout 240
"${compose[@]}" exec -T api curl -fsS http://127.0.0.1:9090/actuator/health/readiness >/dev/null
curl -fsS --retry 12 --retry-delay 5 --retry-all-errors --max-time 10 "https://$host/api/stations" >/dev/null
echo "Deployed revision $(git rev-parse HEAD). Verify the public TLS URL and Grafana via SSM."
