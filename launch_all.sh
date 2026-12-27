#!/bin/bash
cd /Users/vitaliibozadzhy/Desktop/WorkshopNetManager

# Kill old
lsof -ti:8181 | xargs kill -9 2>/dev/null
sleep 1
rm -f netman_data.db workshopnet_manager.db

echo "============================================"
echo "  Workshop-Net System — 3 Applications"
echo "============================================"

# 1. NETMAN Server
echo "[1/3] Starting NETMAN Server..."
mvn -q exec:java -Dexec.mainClass="com.workshopnet.server.NetmanStandalone" 2>&1 | grep -v WARNING &
NETMAN_PID=$!
sleep 8

if curl -s http://localhost:8181/ | grep -q RUNNING; then
    echo "  NETMAN OK (port 8181, PID $NETMAN_PID)"
else
    echo "  NETMAN FAILED"; exit 1
fi

# 2. DMS Client
echo "[2/3] Starting WorkshopNet Manager (DMS)..."
mvn -q javafx:run 2>&1 | grep -v WARNING &
DMS_PID=$!
sleep 5
echo "  DMS OK (PID $DMS_PID)"

# 3. Wheel Aligner Station
echo "[3/3] Starting Wheel Aligner Station..."
mvn -q javafx:run -Djavafx.mainClass=com.workshopnet.aligner.WheelAlignerApp 2>&1 | grep -v WARNING &
ALIGNER_PID=$!
sleep 5
echo "  Aligner OK (PID $ALIGNER_PID)"

echo ""
echo "============================================"
echo "  All 3 apps running:"
echo "  1) NETMAN Server: http://localhost:8181"
echo "  2) DMS Client: JavaFX window"
echo "  3) Wheel Aligner: JavaFX window"
echo ""
echo "  TEST FLOW:"
echo "  DMS: Connect -> Refresh -> select order"
echo "       -> Send to Equipment (ALIGN01)"
echo "  Aligner: Demo Order -> Measure Before"
echo "       -> Start Adjustment (use arrow keys)"
echo "       -> Measure After -> Complete"
echo "  DMS: Refresh to see completed order"
echo "============================================"
echo "Press Enter to stop all..."
read
kill $ALIGNER_PID $DMS_PID $NETMAN_PID 2>/dev/null
wait 2>/dev/null
echo "All stopped."
