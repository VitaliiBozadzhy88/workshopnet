#!/bin/bash
# Starts the virtual display, the window manager, VNC and noVNC, then the Manager and an optional station.
set -euo pipefail
trap "exit 0" TERM INT
export HOME=/work

# Backstop: the container ends itself when the visitor's time is over, even if nobody stops it.
if [ -n "${SESSION_SECONDS:-}" ]; then
  ( sleep "$SESSION_SECONDS"; echo "Demo time is over"; kill -TERM 1 ) &
fi

Xvfb "$DISPLAY" -screen 0 "$SCREEN" -nolisten tcp &
for i in $(seq 1 50); do xdpyinfo -display "$DISPLAY" >/dev/null 2>&1 && break; sleep 0.1; done
openbox &

if [ -n "${VNC_PASSWORD:-}" ]; then
  x11vnc -storepasswd "$VNC_PASSWORD" /work/.vncpass >/dev/null
  x11vnc -display "$DISPLAY" -rfbauth /work/.vncpass -forever -shared -localhost -quiet -bg
else
  x11vnc -display "$DISPLAY" -nopw -forever -shared -localhost -quiet -bg
fi
websockify --web /usr/share/novnc 6080 localhost:5900 >/work/websockify.log 2>&1 &

MP=/app/classes:/app/lib
java -p "$MP" -m com.workshopnet/com.workshopnet.App >/work/manager.log 2>&1 &
MANAGER=$!

if [ -n "${STATION:-}" ]; then
  for i in $(seq 1 60); do (exec 3<>/dev/tcp/127.0.0.1/8181) 2>/dev/null && break; sleep 1; done
  java -p "$MP" -m "com.workshopnet/$STATION" >/work/station.log 2>&1 &
fi

wait "$MANAGER"
