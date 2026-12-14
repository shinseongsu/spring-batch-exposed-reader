# spring-batch-exposed-reader

[English](README.md) | [한국어](README-ko.md)

[JetBrains Exposed](https://github.com/JetBrains/Exposed)용 Spring Batch `ItemReader` 모음입니다. 순수 Kotlin으로 작성했습니다.

[jojoldu/spring-batch-querydsl](https://github.com/jojoldu/spring-batch-querydsl)과
카카오페이 if(kakao) 2022 발표 "Batch Performance를 고려한 최선의 Reader"에서 아이디어를 얻었습니다.

## 요구 사항

- Java 17+, Kotlin 2.2+
- Exposed 1.x (`exposed-core`, `exposed-jdbc`)
- Spring Batch 5.x (Spring Boot 3)

## 의존성

```kotlin
implementation("io.github.shinseongsu:spring-batch-exposed-reader:<version>")
```

Exposed와 Spring Batch는 함께 가져오지 않습니다. 프로젝트에 있는 버전을 그대로 씁니다.

## 리더

| 리더 | 쿼리 | 재시작 |
|---|---|---|
| `ExposedPagingItemReader` | 페이지마다 `LIMIT n OFFSET m` | 저장된 읽은 건수부터 |
| `ExposedCursorItemReader` | 쿼리 한 번, 스트리밍 | 저장된 읽은 건수만큼 건너뜀 |
| `ZeroOffsetPagingItemReader` | 페이지마다 `WHERE key > :last ORDER BY key LIMIT n` | 저장된 키부터 |
| `ZeroOffsetCursorItemReader` | `WHERE key > :last ORDER BY key`, 스트리밍 | 저장된 키부터 |

모든 리더는 쿼리를 마지막 람다로 받습니다. `dataSource`는 생략할 수 있고([DataSource](#datasource) 참고),
행은 `<>`에 넣은 타입으로 매핑됩니다([행 매핑](#행-매핑) 참고).

### ExposedPagingItemReader

```kotlin
@Bean
fun reader() = ExposedPagingItemReader<Order>(
    dataSource = dataSource,
    pageSize = chunkSize,
) {
    Orders.selectAll().where { Orders.createdDate eq txDate }.orderBy(Orders.id)
}
```

페이지가 흔들리지 않도록 쿼리에 `orderBy`를 넣으세요.

### ZeroOffsetPagingItemReader

OFFSET은 페이지가 뒤로 갈수록 느려집니다. ZeroOffset 리더는 OFFSET 대신 키로 페이지를 넘깁니다.

```kotlin
@Bean
fun reader() = ZeroOffsetPagingItemReader<Order>(
    dataSource = dataSource,
    pageSize = chunkSize,
    key = Orders.id,                // 유니크, not null, 인덱스 있는 컬럼
    order = SortOrder.ASC,          // 생략 가능, 기본값 ASC
) {
    (Orders innerJoin Customers)
        .select(Orders.columns)
        .where { (Orders.category eq "BOOK") and (Customers.age greaterEq 11) }
}
```

- 쿼리에 `orderBy`나 `limit`을 넣지 마세요. 리더가 붙입니다.
- 마지막 키는 스텝이 열릴 때 고정되므로, 스텝 도중 들어온 행은 읽지 않습니다.
- 마지막으로 읽은 키를 `ExecutionContext`에 저장하므로, 재시작하면 그 다음부터 이어서 읽습니다.

### ExposedCursorItemReader / ZeroOffsetCursorItemReader

```kotlin
@Bean
fun reader() = ExposedCursorItemReader<Order>(
    dataSource = dataSource,
    fetchSize = Int.MIN_VALUE,      // MySQL 스트리밍. PostgreSQL은 양수
) {
    Orders.selectAll().where { Orders.createdDate eq txDate }
}
```

- 커서 리더는 청크 트랜잭션과 별도로, 스텝 내내 읽기 전용 커넥션을 하나 잡고 있습니다.
  커넥션 풀 크기를 그만큼 잡아 두세요.
- `fetchSize`가 없으면 대부분의 드라이버가 결과 전체를 메모리에 올립니다.
- `ZeroOffsetCursorItemReader`는 `ZeroOffsetPagingItemReader`처럼 `key`와 `order`를 받고,
  재시작하면 행을 건너뛰는 대신 저장된 키 다음부터 커서를 다시 엽니다.

### DataSource

`dataSource`는 생략할 수 있습니다. 생략하면 Exposed의 기본 `Database`
(`transaction { }`이 쓰는 것, 예를 들어 `exposed-spring-boot-starter`가 연결한 것)를 스텝이 열릴 때 찾아서 씁니다.

```kotlin
ZeroOffsetCursorItemReader<Order>(key = Orders.id) {
    Orders.selectAll().where { Orders.createdDate eq txDate }
}
```

`DataSource`를 넘기면 리더는 `DataSource`마다 Exposed `Database`를 하나 만들어 재사용합니다.
애플리케이션이 `transaction { }`에서 쓰는 기본 `Database`는 바꾸지 않습니다.

### 행 매핑

`ExposedCursorItemReader<Order>(...)`는 `Order` 생성자를 이름이 같은 컬럼 값으로 채웁니다.

```kotlin
data class Order(val id: Long, val status: String, val createdDate: LocalDate)
```

- 이름은 대소문자와 `_`를 무시하고 비교합니다(`created_date` → `createdDate`).
- `EntityID` 컬럼은 파라미터가 `EntityID`가 아니면 값을 꺼내서 넣습니다.
- 맞는 컬럼이 없는 파라미터는 기본값을 쓰고, nullable이면 `null`을 넣습니다. 둘 다 아니면 스텝이 실패합니다.
- `kotlin-reflect`가 필요합니다(Spring Boot Kotlin 프로젝트에는 이미 들어 있습니다).

이름이 맞지 않을 때(같은 컬럼명을 가진 join, 계산된 값)는 `rowMapper`를 넘기세요.

```kotlin
ExposedCursorItemReader(dataSource = dataSource, rowMapper = { it.toOrder() }) { ... }
```

### 이름

`name`의 기본값은 클래스 이름입니다. 한 스텝에 같은 클래스의 리더가 둘 이상이면 지정하세요.

## 로깅

```yaml
logging.level.io.github.springbatchexposedreader: DEBUG
```

ZeroOffset 리더의 키 범위를 출력합니다.

## 예제

[`sample`](sample)은 `exposed-spring-boot-starter`를 쓰는 Spring Boot 앱입니다. 잡 하나가
결제 완료 주문을 `ZeroOffsetCursorItemReader<Order>`로 읽어 정산을 기록합니다.

```shell
./gradlew :sample:bootRun
```

## 빌드

| 모듈 | |
|---|---|
| `spring-batch-exposed-reader` | 라이브러리 (배포 대상) |
| `sample` | Spring Boot 예제 앱 (배포 안 함) |

```shell
./gradlew build           # 포맷 검사 + 테스트 (MySQL/PostgreSQL 테스트는 Docker 필요)
./gradlew spotlessApply   # 포맷 적용
```

## 라이선스

Apache License 2.0
