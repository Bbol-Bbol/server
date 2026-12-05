# 실서버용 실행 전용 이미지. jar는 PC에서 `./gradlew bootJar`로 만들어 넣는다.
# 메모리 2GB VM에서는 Gradle을 돌리지 않는다(빌드하다 메모리가 모자랄 수 있다). 그래서 빌드 단계 없이 JRE 위에 jar만 얹는다.
#   저장소 루트에서(PC):   ./gradlew bootJar && docker build -t bbolbbol-server .
#   VM(/opt/bbolbbol):     deploy/push-jar.sh가 올린 묶음에서 compose.prod.yml이 JAR_FILE=app.jar로 빌드한다
# 자세한 순서는 docs/deploy.md.
FROM eclipse-temurin:21-jre

# 기본값은 bootJar 결과(build.gradle.kts의 rootProject.name=server, version=0.0.1-SNAPSHOT). -plain.jar는 실행할 수 없다
ARG JAR_FILE=build/libs/server-0.0.1-SNAPSHOT.jar

# 하루의 기준은 한국 시간이다(ServerApplication.main도 같은 값을 쓴다). 컨테이너 로그 시각도 한국 시간으로 맞춘다
ENV TZ=Asia/Seoul

# 비루트 사용자로 실행한다. 사진 저장 위치(/data/uploads)만 이 사용자가 쓸 수 있다.
# 이름 있는 볼륨을 처음 붙이면 Docker가 이 디렉터리의 소유자를 볼륨에 그대로 옮긴다
RUN groupadd --system app \
	&& useradd --system --gid app --home-dir /app --no-create-home --shell /usr/sbin/nologin app \
	&& mkdir -p /app /data/uploads \
	&& chown app:app /data/uploads

WORKDIR /app
# jar는 root 소유로 두어 실행 사용자가 바꾸지 못하게 한다
COPY ${JAR_FILE} /app/app.jar

USER app
EXPOSE 8080

# 컨테이너 메모리 상한(compose의 mem_limit)의 60%를 힙 상한으로 쓴다. 나머지는 메타스페이스, 스레드, 버퍼 몫이다
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/app/app.jar"]
