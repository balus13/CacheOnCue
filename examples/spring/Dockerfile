FROM eclipse-temurin:21-jre
WORKDIR /opt/demo
COPY build/install/cacheoncue-demo/lib/ lib/
# Host builds may use umask 077. Keep the runtime libraries read-only.
RUN chmod 0555 lib && chmod 0444 lib/*.jar
USER 10001:10001
ENTRYPOINT ["java", "-cp", "lib/*", "demo.InventoryKt"]
