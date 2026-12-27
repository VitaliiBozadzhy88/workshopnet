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


MP=/app/classes:/app/lib
java -p "$MP" -m com.workshopnet/com.workshopnet.App >/work/manager.log 2>&1 &
MANAGER=$!

for i in $(seq 1 120); do (exec 3<>/dev/tcp/127.0.0.1/8181) 2>/dev/null && break; sleep 1; done
if [ -n "${STATION:-}" ]; then
  java -p "$MP" -m "com.workshopnet/$STATION" >/work/station.log 2>&1 &
fi

# Warm-up before the visitor sees the screen: walk every Manager page twice, so the JIT and the CSS caches are warm
# (measured: the first walk costs about three times the CPU of a warm one). The visitor connects only after this.
for i in $(seq 1 60); do xdotool search --name "WorkshopNet Manager" >/dev/null 2>&1 && break; sleep 1; done
sleep 3
manager() { xdotool search --name "WorkshopNet Manager" windowactivate --sync >/dev/null 2>&1 || true; }
if [ "${WARMUP:-1}" = 1 ]; then
  for r in 1 2; do
    for p in "134 188" "134 229" "134 270" "134 311" "134 386" "134 427" "134 147"; do manager; xdotool mousemove $p click 1 || true; sleep 0.8; done
  done
fi
manager
xdotool mousemove 800 450 || true

# The JIT keeps compiling for a while after the walk: wait until the Manager is quiet (< 20 % of a core over a second),
# at most 25 s, so the visitor's first clicks do not compete with compilation.
cpu_ticks() { awk '{print $14+$15}' "/proc/$MANAGER/stat" 2>/dev/null || echo 0; }
if [ "${WARMUP:-1}" = 1 ]; then
  for i in $(seq 1 25); do
    a=$(cpu_ticks); sleep 1; b=$(cpu_ticks)
    [ $((b - a)) -lt 20 ] && break
  done
fi

websockify --web /usr/share/novnc 6080 localhost:5900 >/work/websockify.log 2>&1 &
touch /work/ready

wait "$MANAGER"
