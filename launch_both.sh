#!/bin/bash
cd /Users/vitaliibozadzhy/Desktop/WorkshopNetManager

# Kill any existing instances
lsof -ti:8181 | xargs kill -9 2>/dev/null
sleep 1

# Remove old NETMAN DB for fresh demo data
rm -f netman_data.db

echo "============================================"
echo "  Launching Workshop-Net System (2 apps)"
echo "============================================"
echo ""

# 1. Start NETMAN Server (background)
echo "[1/2] Starting NETMAN Server on port 8181..."
mvn -q exec:java -Dexec.mainClass="com.workshopnet.server.NetmanStandalone" \
    -Dexec.classpathScope=compile 2>&1 &
NETMAN_PID=$!
sleep 8

# Verify NETMAN is up
if curl -s http://localhost:8181/ | grep -q "RUNNING"; then
    echo "[OK] NETMAN Server is running (PID $NETMAN_PID)"
    echo ""
else
    echo "[FAIL] NETMAN Server failed to start"
    kill $NETMAN_PID 2>/dev/null
    exit 1
fi

# 2. Start DMS GUI Client
echo "[2/2] Starting WorkshopNet Manager GUI..."
mvn javafx:run 2>&1 &
GUI_PID=$!
sleep 5
echo "[OK] WorkshopNet Manager GUI launched (PID $GUI_PID)"
echo ""

# Test the connection
echo "============================================"
echo "  System Test"
echo "============================================"
echo ""
echo "NETMAN Status:"
curl -s http://localhost:8181/ | grep -oP '(?<=<ORDERS>)\d+|(?<=<STATUS>)\w+' | tr '\n' ' '
echo ""
echo ""

echo "ListOrder test:"
ORDER_COUNT=$(curl -s -X POST \
  -H "Content-Type: application/xml" \
  -d '<?xml version="1.0"?><MESSAGE DTD="XMLMSG" VERSION="1.4.0.0"><COMMAND><REQUEST NAME="ListOrder" DTD="WorkshopOrder" VERSION="1.4.1.0" ID="T1"><PARAM NAME="COUNTRY_CODE" VALUE="DEU"/><PARAM NAME="DEALER" VALUE="47111"/></REQUEST></COMMAND></MESSAGE>' \
  http://localhost:8181/WorkshopOrder.bb | grep -c "ORDER_NO")
echo "  $ORDER_COUNT orders returned from NETMAN"
echo ""

echo "============================================"
echo "  Both apps running!"
echo "  NETMAN Server: http://localhost:8181"
echo "  DMS GUI: JavaFX window"
echo ""
echo "  Close the GUI window to stop everything."
echo "============================================"

# Wait for GUI to close
wait $GUI_PID 2>/dev/null

# Cleanup
echo "Stopping NETMAN Server..."
kill $NETMAN_PID 2>/dev/null
wait $NETMAN_PID 2>/dev/null
echo "Done."
