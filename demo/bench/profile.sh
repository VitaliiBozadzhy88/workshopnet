#!/bin/bash
# Profiles the Manager on the UI thread while walking through its pages (JFR, CPU samples every 10 ms).
set -euo pipefail
docker rm -f prof >/dev/null 2>&1 || true
# AOT=on: the image's caches as in production; AOT=off: plain JVM
if [ "${AOT:-on}" = on ]; then OPTS="-XX:AOTCache=/app/station.aot"; else OPTS="-XX:AOTMode=off"; fi
docker run -d --name prof --cpus "${CPUS:-4}" -e WORKSHOPNET_DEMO=1 \
  -e JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m $OPTS -XX:StartFlightRecording=filename=/work/rec.jfr,settings=profile,dumponexit=true" \
  workshopnet-demo:bench >/dev/null
S0=$(date +%s%3N)
for i in $(seq 1 180); do docker exec prof bash -c 'grep -q "Embedded NETMAN started" /work/manager.log' 2>/dev/null && break; sleep 0.5; done
echo "AOT ${AOT:-on}: NETMAN up after $(( ($(date +%s%3N) - S0) )) ms"
docker exec prof bash -c 'grep -iE "aot|cds" /work/manager.log | head -3' || true
sleep 25
NAV="134,147 134,188 134,229 134,270 134,311 134,386 134,427"
for r in 1 2; do
  T0=$(date +%s%3N)
  for p in $NAV; do docker exec prof xdotool mousemove ${p%,*} ${p#*,} click 1; sleep 1.5; done
  echo "$T0 $(date +%s%3N)" > walk$r.window
done
docker exec prof pkill -TERM -f '[c]om.workshopnet/com.workshopnet.App' || true; sleep 10
docker cp prof:/work/rec.jfr rec.jfr
docker rm -f prof >/dev/null
