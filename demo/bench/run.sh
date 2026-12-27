#!/bin/bash
# Render benchmark for the demo image: starts the container with one variant, walks through the Manager pages
# and reports JavaFX pulse times (how long each frame took to render). Usage: run.sh <name> <docker env args...>
set -euo pipefail
NAME=$1; shift
docker rm -f bench >/dev/null 2>&1 || true
docker run -d --name bench --cpus 4 "$@" workshopnet-demo:bench >/dev/null
for i in $(seq 1 90); do docker exec bench bash -c 'grep -q "Embedded NETMAN started" /work/manager.log' 2>/dev/null && break; sleep 2; done
sleep 25
docker exec -u root bench bash -c 'apt-get -qq update >/dev/null && apt-get -qq install -y xdotool mesa-utils >/dev/null' || true
docker exec bench bash -c 'glxinfo -B 2>/dev/null | grep -E "renderer string|Accelerated" | head -2; grep -iE "prism|pipeline|es2|sw" /work/manager.log | grep -vi warning | head -5' || true
# Manager navigation (remote screen coordinates): dashboard, vehicle, new order, reports, equipment, settings, log
NAV="134,147 134,188 134,229 134,270 134,311 134,386 134,427"
walk() { for p in $NAV; do docker exec bench xdotool mousemove ${p%,*} ${p#*,} click 1; sleep 1.5; done; }
mark() { docker exec bench bash -c 'wc -l < /work/manager.log'; }
stats() { # $1 from line
  docker exec bench bash -c "tail -n +$1 /work/manager.log" | grep -oE '^PULSE: [0-9]+ \[[0-9]+ms:[0-9]+ms\]' | sed -E 's/.*:([0-9]+)ms\]/\1/' | sort -n |
    awk '{a[NR]=$1; s+=$1} END { if (NR==0) {print "no pulses"; exit} printf "pulses %d  avg %.1f ms  p50 %d  p90 %d  p99 %d  max %d  busy %.1f s\n", NR, s/NR, a[int(NR*.5)+1], a[int(NR*.9)+1], a[int(NR*.99)+1], a[NR], s/1000 }'
}
M=$(mark); walk; COLD=$(stats $M)
M=$(mark); walk; walk; WARM=$(stats $M)
CPU=$(docker stats --no-stream --format '{{.CPUPerc}} {{.MemUsage}}' bench)
echo "| $NAME | first walk: $COLD | next walks: $WARM | idle: $CPU |" | tee -a bench-results.md
docker exec bench bash -c 'import -window root /work/screen.png' && docker cp bench:/work/screen.png "screen-$NAME.png" || true
docker rm -f bench >/dev/null
