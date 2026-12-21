FROM eclipse-temurin:21-jre
WORKDIR /opt/demo
COPY build/install/cacheoncue-demo/lib/ lib/
USER 10001:10001
ENTRYPOINT ["java", "-cp", "lib/*", "demo.InventoryKt"]
