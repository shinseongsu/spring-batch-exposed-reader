# spring-batch-exposed-reader

[English](README.md) | [한국어](README-ko.md)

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

All readers take the query as the trailing lambda. `dataSource` is optional (see [DataSource](#datasource)),
and rows are mapped to the type in `<>` (see [Row mapping](#row-mapping)).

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

Put an `orderBy` in the query so that pages are stable.

### ZeroOffsetPagingItemReader

OFFSET gets slower as pages go deeper. ZeroOffset readers page by key instead.

```kotlin
@Bean
fun reader() = ZeroOffsetPagingItemReader<Order>(
    dataSource = dataSource,
    pageSize = chunkSize,
    key = Orders.id,                // unique, not null, indexed
    order = SortOrder.ASC,          // optional, ASC by default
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
fun reader() = ExposedCursorItemReader<Order>(
    dataSource = dataSource,
    fetchSize = Int.MIN_VALUE,      // MySQL streaming. PostgreSQL: a positive value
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
ZeroOffsetCursorItemReader<Order>(key = Orders.id) {
    Orders.selectAll().where { Orders.createdDate eq txDate }
}
```

With a `DataSource`, readers create one Exposed `Database` per `DataSource` and reuse it.
They do not change the default `Database` your application already uses for `transaction { }`.

### Row mapping

`ExposedCursorItemReader<Order>(...)` fills `Order`'s constructor from the columns with the same names.

```kotlin
data class Order(val id: Long, val status: String, val createdDate: LocalDate)
```

- Names are compared ignoring case and `_` (`created_date` → `createdDate`).
- An `EntityID` column is unwrapped unless the parameter is an `EntityID`.
- A parameter with no matching column uses its default value, or `null` if nullable. Otherwise the step fails.
- Needs `kotlin-reflect` (Spring Boot Kotlin projects already have it).

When names do not match (joins with the same column name, computed values), pass `rowMapper`:

```kotlin
ExposedCursorItemReader(dataSource = dataSource, rowMapper = { it.toOrder() }) { ... }
```

### Name

`name` defaults to the class name. Set it when a step has more than one reader of the same class.

## Logging

```yaml
logging.level.io.github.springbatchexposedreader: DEBUG
```

prints the key range of ZeroOffset readers.

## Sample

[`sample`](sample) is a Spring Boot app with `exposed-spring-boot-starter` and one job
that reads paid orders with `ZeroOffsetCursorItemReader<Order>` and writes settlements.

```shell
./gradlew :sample:bootRun
```

## Build

| Module | |
|---|---|
| `spring-batch-exposed-reader` | the library (published) |
| `sample` | Spring Boot sample app (not published) |

```shell
./gradlew build           # format check + tests (MySQL/PostgreSQL tests need Docker)
./gradlew spotlessApply   # format
```

## License

Apache License 2.0
