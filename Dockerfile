FROM eclipse-temurin:17-jdk AS build
WORKDIR /app
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew dependencies --no-daemon -q > /dev/null
COPY config config
COPY newrelic newrelic
COPY src src
# copyNewRelic leaves the agent and its config side by side in build/newrelic.
RUN ./gradlew bootJar copyNewRelic --no-daemon -q

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/build/libs/snippets-*.jar app.jar
COPY --from=build /app/build/newrelic newrelic
EXPOSE 8080
# The agent stays off until the environment turns it on with a license key
# (NEW_RELIC_AGENT_ENABLED=true and NEW_RELIC_LICENSE_KEY).
ENV NEW_RELIC_APP_NAME=snippets \
    NEW_RELIC_AGENT_ENABLED=false
ENTRYPOINT ["java", "-javaagent:/app/newrelic/newrelic.jar", "-jar", "app.jar"]
