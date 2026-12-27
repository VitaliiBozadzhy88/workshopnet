#!/bin/bash
# Image build step: runs the Manager once, walks through its pages and lets JDK 25 write an AOT cache
# (loaded classes and method profiles), so every visitor's container starts with a warm JVM.
set -euo pipefail
export HOME=/tmp/train DISPLAY=:5
mkdir -p "$HOME"
Xvnc :5 -geometry 1600x900 -depth 24 -rfbport 5905 -localhost=1 -SecurityTypes None >/tmp/train/xvnc.log 2>&1 &
for i in $(seq 1 50); do xdpyinfo -display :5 >/dev/null 2>&1 && break; sleep 0.1; done
openbox >/dev/null 2>&1 &
MP=/app/classes:/app/lib
JDK_JAVA_OPTIONS="${JDK_JAVA_OPTIONS/-XX:AOTCache=*/}" java -XX:AOTCacheOutput=/app/workshopnet.aot -p "$MP" -m com.workshopnet/com.workshopnet.App >/tmp/train/manager.log 2>&1 &
APP=$!
for i in $(seq 1 120); do grep -q "Embedded NETMAN started" /tmp/train/manager.log 2>/dev/null && break; sleep 1; done
sleep 15
java -XX:AOTCacheOutput=/app/station.aot -p "$MP" -m com.workshopnet/com.workshopnet.aligner.BoschAlignerApp >/tmp/train/station.log 2>&1 &
ST=$!
sleep 15
# Manager pages: dashboard, vehicle, new order, reports, equipment, settings, activity log (twice, so the profiles see repeats)
for r in 1 2 3; do
  for p in "134 147" "134 188" "134 229" "134 270" "134 311" "134 386" "134 427"; do xdotool search --name "WorkshopNet Manager" windowactivate --sync 2>/dev/null || true; xdotool mousemove $p click 1; sleep 1.2; done
done
kill -TERM $ST $APP
wait $ST || true
wait $APP || true
ls -la /app/*.aot
