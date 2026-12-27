# WorkshopNet online demo: the Manager (with NETMAN) and the station apps on a virtual display,
# shown in the browser through noVNC. Every container starts with a fresh demo database.

FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package dependency:copy-dependencies -DoutputDirectory=target/lib -DincludeScope=runtime \
 && rm -f target/lib/*-javadoc.jar target/lib/*-sources.jar

FROM eclipse-temurin:25-jre-noble
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
      tigervnc-standalone-server tigervnc-tools openbox novnc websockify x11-utils xauth \
      libgtk-3-0t64 libgl1 libglib2.0-0t64 libxtst6 libxxf86vm1 libasound2t64 \
      fonts-dejavu-core fonts-liberation imagemagick xdotool ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && useradd -m -u 10001 demo
COPY --from=build /src/target/classes /app/classes
COPY --from=build /src/target/lib /app/lib
COPY demo/start.sh demo/train.sh /app/
RUN chmod +x /app/start.sh /app/train.sh && mkdir -p /work && chown demo:demo /work
ENV JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m"
# warm JVM for every visitor: AOT cache trained on the real pages (JDK 25)
RUN WORKSHOPNET_DEMO=1 /app/train.sh && chmod a+r /app/*.aot
USER demo
WORKDIR /work
# stations (also those the Manager opens as separate JVMs) use the station cache; start.sh gives the Manager its own
ENV DISPLAY=:1 SCREEN=1600x900x24 STATION= VNC_PASSWORD= WORKSHOPNET_DEMO=1 \
    JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m -XX:AOTCache=/app/station.aot"
EXPOSE 6080
ENTRYPOINT ["/app/start.sh"]
