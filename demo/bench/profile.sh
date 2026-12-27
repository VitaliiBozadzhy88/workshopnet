#!/bin/bash
# Profiles the Manager on the UI thread while walking through its pages (JFR, CPU samples every 10 ms).
set -euo pipefail
docker rm -f prof >/dev/null 2>&1 || true
# AOT=on: the image's caches as in production; AOT=off: plain JVM
if [ "${AOT:-on}" = on ]; then OPTS="-XX:AOTCache=/app/station.aot -Xlog:aot=info,aot+codecache=info:stdout"; else OPTS="-XX:AOTMode=off"; fi
docker run -d --name prof --cpus "${CPUS:-4}" -e WORKSHOPNET_DEMO=1 \
  -e JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m $OPTS" \
  workshopnet-demo:bench >/dev/null
S0=$(date +%s%3N)
for i in $(seq 1 180); do docker exec prof bash -c 'grep -q "Embedded NETMAN started" /work/manager.log' 2>/dev/null && break; sleep 0.5; done
echo "AOT ${AOT:-on}: NETMAN up after $(( ($(date +%s%3N) - S0) )) ms"
docker exec prof bash -c 'grep -iE "aot|cds" /work/manager.log | head -3' || true
sleep 25
NAV="134,147 134,188 134,229 134,270 134,311 134,386 134,427"
# CPU time of the Manager's UI thread (GtkNativeMainLo in /proc) and of the whole Manager JVM, in ms
cpu() { docker exec prof bash -c 'P=$(pgrep -f "[c]om.workshopnet/com.workshopnet.App"); T=0; for t in /proc/$P/task/*; do grep -q GtkNativeMainLo $t/comm && T=$(awk "{print \$14+\$15}" $t/stat); done; A=$(awk "{print \$14+\$15}" /proc/$P/stat); echo $((T*10)) $((A*10))'; }
docker exec prof bash -c 'P=$(pgrep -f "[c]om.workshopnet/com.workshopnet.App"); cat /proc/$P/task/*/comm | sort | uniq -c | sort -rn | head -12; tr "\0" " " < /proc/$P/cmdline | cut -c1-300; echo' || true
docker exec prof bash -c 'grep -iE "aot" /work/manager.log | head -8' || true
for r in 1 2 3; do
  read U0 A0 < <(cpu)
  for p in $NAV; do docker exec prof xdotool mousemove ${p%,*} ${p#*,} click 1; sleep 1.5; done
  read U1 A1 < <(cpu)
  echo "AOT ${AOT:-on} walk $r: UI thread $((U1-U0)) ms, whole Manager $((A1-A0)) ms"
done
docker rm -f prof >/dev/null
