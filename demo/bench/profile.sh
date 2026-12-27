#!/bin/bash
# Profiles the Manager on the UI thread while walking through its pages (JFR, CPU samples every 10 ms).
set -euo pipefail
docker rm -f prof >/dev/null 2>&1 || true
docker run -d --name prof --cpus "${CPUS:-4}" -e WORKSHOPNET_DEMO=1 \
  -e JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m -XX:StartFlightRecording=filename=/work/rec.jfr,settings=profile,dumponexit=true" \
  workshopnet-demo:bench >/dev/null
for i in $(seq 1 90); do docker exec prof bash -c 'grep -q "Embedded NETMAN started" /work/manager.log' 2>/dev/null && break; sleep 2; done
sleep 25
docker exec -u root prof bash -c 'apt-get -qq update >/dev/null && apt-get -qq install -y xdotool >/dev/null'
NAV="134,147 134,188 134,229 134,270 134,311 134,386 134,427"
T0=$(date +%s%3N)
for r in 1 2; do for p in $NAV; do docker exec prof xdotool mousemove ${p%,*} ${p#*,} click 1; sleep 1.5; done; done
T1=$(date +%s%3N); echo "$T0 $T1" > walk.window; echo "walk took $(( (T1 - T0) / 1000 )) s"
docker exec prof pkill -TERM -f '[c]om.workshopnet/com.workshopnet.App' || true; sleep 8
docker cp prof:/work/rec.jfr rec.jfr
docker rm -f prof >/dev/null
