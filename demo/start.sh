#!/bin/bash
# Starts the virtual display, the window manager, VNC and noVNC, then the Manager and an optional station.
set -euo pipefail
trap "exit 0" TERM INT
export HOME=/work

# Backstop: the container ends itself when the visitor's time is over, even if nobody stops it.
if [ -n "${SESSION_SECONDS:-}" ]; then
  ( sleep "$SESSION_SECONDS"; echo "Demo time is over"; kill -TERM 1 ) &
fi

# TigerVNC Xvnc is the X server and the VNC server in one: it sends exactly what changed, whole frames, without polling the screen.
GEOMETRY="${SCREEN%x*}"
if [ -n "${VNC_PASSWORD:-}" ]; then
  echo "$VNC_PASSWORD" | vncpasswd -f > /work/.vncpass
  chmod 600 /work/.vncpass
  AUTH=(-SecurityTypes VncAuth -PasswordFile /work/.vncpass)
else
  AUTH=(-SecurityTypes None)
fi
Xvnc "$DISPLAY" -geometry "$GEOMETRY" -depth 24 -rfbport 5900 -localhost=1 -AlwaysShared -FrameRate 30 "${AUTH[@]}" >/work/xvnc.log 2>&1 &
for i in $(seq 1 50); do xdpyinfo -display "$DISPLAY" >/dev/null 2>&1 && break; sleep 0.1; done
openbox &

websockify --web /usr/share/novnc 6080 localhost:5900 >/work/websockify.log 2>&1 &

MP=/app/classes:/app/lib
java -XX:AOTCache=/app/workshopnet.aot -p "$MP" -m com.workshopnet/com.workshopnet.App >/work/manager.log 2>&1 &
MANAGER=$!

if [ -n "${STATION:-}" ]; then
  for i in $(seq 1 60); do (exec 3<>/dev/tcp/127.0.0.1/8181) 2>/dev/null && break; sleep 1; done
  java -p "$MP" -m "com.workshopnet/$STATION" >/work/station.log 2>&1 &
fi

wait "$MANAGER"
