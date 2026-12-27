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
COPY demo/start.sh /app/start.sh
# vehicle photos with their credits (CarPanel reads ./photos from the working directory)
COPY demo/photos /work/photos
RUN chmod +x /app/start.sh && chown -R demo:demo /work
USER demo
WORKDIR /work
ENV DISPLAY=:1 SCREEN=1600x900x24 STATION= VNC_PASSWORD= WORKSHOPNET_DEMO=1 \
    JDK_JAVA_OPTIONS="-Dprism.order=sw -Dprism.lcdtext=false -Xmx768m"
# ready = the apps are up and warmed (start.sh writes /work/ready); ECS reads the same check
HEALTHCHECK --interval=5s --timeout=2s --start-period=180s --retries=3 CMD test -f /work/ready
EXPOSE 6080
ENTRYPOINT ["/app/start.sh"]
