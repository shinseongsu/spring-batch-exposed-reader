# 배포 방법

## 처음 한 번

1. https://central.sonatype.com → Namespaces에 `io.github.springbatchexposedreader`를 등록하고 Verified로 만든다.
   `io.github.<이름>`은 github.com/<이름> 소유 확인으로 인증하므로 GitHub에 `springbatchexposedreader` 조직이 있어야 한다.
2. Account → Generate User Token → username/password를 받는다.
3. GPG 키 만들기
   ```shell
   gpg --full-generate-key                      # RSA 4096
   gpg --list-secret-keys --keyid-format=long   # 키 ID 확인
   gpg --keyserver keys.openpgp.org --send-keys <키ID>
   gpg --armor --export-secret-keys <키ID>      # SIGNING_KEY 값
   ```
4. GitHub 저장소 Settings → Secrets and variables → Actions에 등록
   - `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`: 2번 토큰
   - `SIGNING_KEY`: 3번 armor 출력 전체
   - `SIGNING_KEY_PASSWORD`: GPG 키 암호

## 릴리스

1. `CHANGELOG.md`의 `Unreleased`를 버전으로 바꿔 main에 머지.
2. 태그 push
   ```shell
   git tag v0.1.0
   git push origin v0.1.0
   ```
3. `CI` 워크플로가 빌드 → 서명 → Maven Central 배포(자동 release) → GitHub Release 생성까지 한다.
4. 수십 분 뒤 https://repo1.maven.org/maven2/io/github/springbatchexposedreader/spring-batch-exposed-reader/ 에서 확인.

버전은 태그에서 가져오므로 `gradle.properties`의 `-SNAPSHOT` 버전은 로컬용이다.

## 로컬 확인

```shell
./gradlew publishToMavenLocal   # ~/.m2 에 서명 없이 설치
```
