#!/bin/sh
set -e

if [ "${HT_WARP:-1}" = "0" ]; then
  export HT_YT_PROXY="${HT_PROXY:-}" HT_WARP_ROTATE=0
  echo "WARP is off${HT_PROXY:+ (YouTube through $HT_PROXY)}"
  mkdir -p "$HT_STATE"
  exec python3 /app/server/tubehaus_server.py
fi

W="warp-cli --accept-tos"

warp-svc >/var/log/warp-svc.log 2>&1 &
for i in $(seq 1 30); do $W status >/dev/null 2>&1 && break; sleep 1; done

$W registration show >/dev/null 2>&1 || $W registration new
$W mode proxy
$W proxy port 40000
$W connect
for i in $(seq 1 40); do
  curl -s -m 5 -x http://127.0.0.1:40000 https://www.cloudflare.com/cdn-cgi/trace | grep -q "^warp=on" && echo "WARP is on" && break
  sleep 1
done

mkdir -p "$HT_STATE"
exec python3 /app/server/tubehaus_server.py
