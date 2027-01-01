FROM eclipse-temurin:21-jre-jammy
RUN useradd --uid 10001 --no-create-home ticketflow && install -d -o ticketflow /audit
WORKDIR /app
USER 10001
ENTRYPOINT ["java", "-jar"]
