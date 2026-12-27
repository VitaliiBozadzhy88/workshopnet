#!/bin/bash
cd /Users/vitaliibozadzhy/Desktop/WorkshopNetManager
mvn javafx:run &
APP_PID=$!
sleep 12

echo "=== NETMAN Status ==="
curl -s http://localhost:8181/

echo ""
echo "=== ListOrder (first 3 orders) ==="
RESPONSE=$(curl -s -X POST \
  -H "Content-Type: application/xml" \
  -d '<?xml version="1.0" encoding="UTF-8"?><MESSAGE DTD="XMLMSG" VERSION="1.4.0.0"><COMMAND><REQUEST NAME="ListOrder" DTD="WorkshopOrder" VERSION="1.4.1.0" ID="T1"><PARAM NAME="COUNTRY_CODE" VALUE="DEU"/><PARAM NAME="DEALER" VALUE="47111"/></REQUEST></COMMAND></MESSAGE>' \
  http://localhost:8181/WorkshopOrder.bb)
echo "$RESPONSE" | grep -c "ORDER_NO"
echo "orders returned"

echo ""
echo "=== App running. Close window to stop. ==="
wait $APP_PID
