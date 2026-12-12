# spring-batch-exposed-reader

Spring Batch `ItemReader`s for [JetBrains Exposed](https://github.com/JetBrains/Exposed), written in pure Kotlin.

Inspired by [jojoldu/spring-batch-querydsl](https://github.com/jojoldu/spring-batch-querydsl)
and KakaoPay's if(kakao) 2022 talk "Batch Performance를 고려한 최선의 Reader".

## Requires

- Java 17+, Kotlin 2.2+
- Exposed 1.x (`exposed-core`, `exposed-jdbc`)
- Spring Batch 5.x (Spring Boot 3)

## Dependency

```kotlin
implementation("io.github.shinseongsu:spring-batch-exposed-reader:<version>")
```

Exposed and Spring Batch are not pulled in. Your project's versions are used.

## Readers

| Reader | Query | Restart |
|---|---|---|
| `ExposedPagingItemReader` | `LIMIT n OFFSET m` per page | from the saved read count |
| `ExposedCursorItemReader` | one query, streamed | skips the saved read count |
| `ZeroOffsetPagingItemReader` | `WHERE key > :last ORDER BY key LIMIT n` per page | from the saved key |
| `ZeroOffsetCursorItemReader` | `WHERE key > :last ORDER BY key`, streamed | from the saved key |

All readers take the query as the trailing lambda. `dataSource` is optional (see [DataSource](#datasource)).

### ExposedPagingItemReader

```kotlin
@Bean
fun reader() = ExposedPagingItemReader(
    dataSource = dataSource,
    pageSize = chunkSize,
    rowMapper = { it.toOrder() },
) {
    Orders.selectAll().where { Orders.createdDate eq txDate }.orderBy(Orders.id)
}
```

Put an `orderBy` in the query so that pages are stable.

### ZeroOffsetPagingItemReader

OFFSET gets slower as pages go deeper. ZeroOffset readers page by key instead.

```kotlin
@Bean
fun reader() = ZeroOffsetPagingItemReader(
    dataSource = dataSource,
    pageSize = chunkSize,
    key = Orders.id,                // unique, not null, indexed
    order = SortOrder.ASC,          // optional, ASC by default
    rowMapper = { it.toOrder() },
) {
    (Orders innerJoin Customers)
        .select(Orders.columns)
        .where { (Orders.category eq "BOOK") and (Customers.age greaterEq 11) }
}
```

- Do not put `orderBy` or `limit` in the query. The reader adds them.
- The last key is fixed when the step opens, so rows inserted during the step are not read.
- The last read key is saved to the `ExecutionContext`, so a restart continues after it.

### ExposedCursorItemReader / ZeroOffsetCursorItemReader

```kotlin
@Bean
fun reader() = ExposedCursorItemReader(
    dataSource = dataSource,
    fetchSize = Int.MIN_VALUE,      // MySQL streaming. PostgreSQL: a positive value
    rowMapper = { it.toOrder() },
) {
    Orders.selectAll().where { Orders.createdDate eq txDate }
}
```

- A cursor reader holds its own read-only connection for the whole step, separate from the chunk transaction.
  Size the connection pool for it.
- Without `fetchSize`, most drivers load the whole result into memory.
- `ZeroOffsetCursorItemReader` takes `key` and `order` like `ZeroOffsetPagingItemReader`,
  and a restart reopens the cursor after the saved key instead of skipping rows.

### DataSource

`dataSource` is optional. Without it, a reader uses Exposed's default `Database`
(the one `transaction { }` uses, e.g. the one `exposed-spring-boot-starter` connects), looked up when the step opens.

```kotlin
ZeroOffsetCursorItemReader(key = Orders.id, rowMapper = { it.toOrder() }) {
    Orders.selectAll().where { Orders.createdDate eq txDate }
}
```

With a `DataSource`, readers create one Exposed `Database` per `DataSource` and reuse it.
They do not change the default `Database` your application already uses for `transaction { }`.

### Name

`name` defaults to the class name. Set it when a step has more than one reader of the same class.

## Logging

```yaml
logging.level.io.github.shinseongsu.batch.exposed: DEBUG
```

prints the key range of ZeroOffset readers.

## Build

```shell
./gradlew build           # format check + tests (MySQL/PostgreSQL tests need Docker)
./gradlew spotlessApply   # format
```

## License

Apache License 2.0
