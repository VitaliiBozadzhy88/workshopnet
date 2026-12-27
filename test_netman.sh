#!/bin/bash
cd /Users/vitaliibozadzhy/Desktop/WorkshopNetManager

mvn javafx:run &
APP_PID=$!
sleep 15

echo "=== NETMAN Status ==="
curl -s http://localhost:8181/
echo ""

echo "=== ListOrder Request ==="
curl -s -X POST \
  -H "Content-Type: application/xml" \
  -d '<?xml version="1.0" encoding="UTF-8"?><MESSAGE DTD="XMLMSG" VERSION="1.4.0.0"><COMMAND><REQUEST NAME="ListOrder" DTD="WorkshopOrder" VERSION="1.4.1.0" ID="T1"><PARAM NAME="COUNTRY_CODE" VALUE="DEU"/><PARAM NAME="DEALER" VALUE="47111"/></REQUEST></COMMAND></MESSAGE>' \
  http://localhost:8181/WorkshopOrder.bb | head -80
echo ""

echo "=== GetVehicle by VIN ==="
curl -s -X POST \
  -H "Content-Type: application/xml" \
  -d '<?xml version="1.0" encoding="UTF-8"?><MESSAGE DTD="XMLMSG" VERSION="1.4.0.0"><COMMAND><REQUEST NAME="GetVehicle" DTD="WorkshopOrder" VERSION="1.4.1.0" ID="T2"><PARAM NAME="VIN" VALUE="WVWZZ1J1ZWV041186"/></REQUEST></COMMAND></MESSAGE>' \
  http://localhost:8181/WorkshopOrder.bb | head -50
echo ""

kill $APP_PID 2>/dev/null
wait $APP_PID 2>/dev/null
echo "=== DONE ==="
