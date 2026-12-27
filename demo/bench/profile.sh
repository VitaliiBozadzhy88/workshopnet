#!/bin/bash
# Profiles the Manager on the UI thread while walking through its pages (JFR, CPU samples every 10 ms).
set -euo pipefail
docker rm -f prof >/dev/null 2>&1 || true
# AOT=on: the image's caches as in production; AOT=off: plain JVM
OPTS=""
docker run -d --name prof --cpus "${CPUS:-4}" -e WORKSHOPNET_DEMO=1 -e WARMUP="${WARMUP:-1}" -e STATION=com.workshopnet.aligner.BoschAlignerApp \
  -e JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m $OPTS" \
  workshopnet-demo:bench >/dev/null
S0=$(date +%s%3N)
for i in $(seq 1 360); do docker exec prof test -f /work/ready 2>/dev/null && break; sleep 0.5; done
echo "WARMUP ${WARMUP:-1}: ready for the visitor after $(( ($(date +%s%3N) - S0) )) ms"
sleep 3
NAV="134,147 134,188 134,229 134,270 134,311 134,386 134,427"
# CPU time of the Manager's UI thread (GtkNativeMainLo in /proc) and of the whole Manager JVM, in ms
cpu() { docker exec prof bash -c 'P=$(pgrep -f "[c]om.workshopnet/com.workshopnet.App"); T=0; for t in /proc/$P/task/*; do grep -q "JavaFX Applicat" $t/comm && T=$((T + $(awk "{print \$14+\$15}" $t/stat))); done; A=$(awk "{print \$14+\$15}" /proc/$P/stat); echo $((T*10)) $((A*10))'; }

for r in 1 2 3; do
  read U0 A0 < <(cpu)
  for p in $NAV; do docker exec prof bash -c "xdotool search --name \"WorkshopNet Manager\" windowactivate --sync >/dev/null 2>&1 || true"; docker exec prof xdotool mousemove ${p%,*} ${p#*,} click 1; sleep 1.5; done
  read U1 A1 < <(cpu)
  echo "WARMUP ${WARMUP:-1} visitor walk $r: UI thread $((U1-U0)) ms, whole Manager $((A1-A0)) ms"
done
docker rm -f prof >/dev/null
