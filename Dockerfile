# El jar se construye antes con ./mvnw package (las dependencias quedan en la caché local de Maven).
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --no-create-home soat
COPY target/soat-service-1.0.0.jar app.jar
USER soat
# Mismo jar para el servicio y para el simulador del RVP (JAVA_OPTS=-Dloader.main=co.vialtra.rvpsim.RvpSimuladorApplication)
ENTRYPOINT ["sh", "-c", "exec java -XX:MaxRAMPercentage=75 $JAVA_OPTS -jar /app/app.jar"]
