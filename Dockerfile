# syntax=docker/dockerfile:1.7
#
# One Dockerfile for every service. The build stage compiles the whole Maven reactor once
# (BuildKit shares it between services); each service then has its own small runtime target:
#
#   docker build --target auth-service -t creditsea/auth-service .
#
# Only Docker is needed on the host: Maven and the JDK run inside the build stage.

########## Build ##########
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# POMs first, so the dependency download layer is reused when only source changes.
COPY pom.xml ./
COPY platform-commons/pom.xml platform-commons/
COPY auth-service/pom.xml auth-service/
COPY customer-service/pom.xml customer-service/
COPY kyc-service/pom.xml kyc-service/
COPY bff-service/pom.xml bff-service/
COPY mocks/mock-sms-provider/pom.xml mocks/mock-sms-provider/
COPY mocks/mock-cersai-registry/pom.xml mocks/mock-cersai-registry/

COPY platform-commons/src platform-commons/src
COPY auth-service/src auth-service/src
COPY customer-service/src customer-service/src
COPY kyc-service/src kyc-service/src
COPY bff-service/src bff-service/src
COPY mocks/mock-sms-provider/src mocks/mock-sms-provider/src
COPY mocks/mock-cersai-registry/src mocks/mock-cersai-registry/src

# Tests are run separately (mvn verify); the image build only packages.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -q -DskipTests package

########## Shared runtime base ##########
# The Temurin JRE image already ships curl, which the Compose health checks use.
FROM eclipse-temurin:21-jre AS runtime
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
USER app
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]

########## Service images ##########
FROM runtime AS auth-service
COPY --from=build /workspace/auth-service/target/app.jar /app/app.jar
EXPOSE 8081

FROM runtime AS customer-service
COPY --from=build /workspace/customer-service/target/app.jar /app/app.jar
EXPOSE 8082

FROM runtime AS kyc-service
COPY --from=build /workspace/kyc-service/target/app.jar /app/app.jar
EXPOSE 8083

FROM runtime AS bff-service
COPY --from=build /workspace/bff-service/target/app.jar /app/app.jar
EXPOSE 8080

FROM runtime AS mock-sms-provider
COPY --from=build /workspace/mocks/mock-sms-provider/target/app.jar /app/app.jar
EXPOSE 8091

FROM runtime AS mock-cersai-registry
COPY --from=build /workspace/mocks/mock-cersai-registry/target/app.jar /app/app.jar
EXPOSE 8092
