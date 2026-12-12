package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.Query
import org.springframework.batch.item.support.AbstractItemCountingItemStreamItemReader
import javax.sql.DataSource

/**
 * 쿼리를 한 번 실행하고 결과를 한 행씩 읽는 리더.
 *
 * Step이 열려 있는 동안 청크 트랜잭션과 별개인 읽기 전용 커넥션을 하나 붙잡는다.
 * 커넥션 풀 크기를 (동시에 도는 Cursor 리더 수 + 청크 트랜잭션 수) 이상으로 잡는다.
 *
 * DB가 실제로 한 행씩 보내게 하려면 [fetchSize]가 필요하다.
 * - MySQL: `Int.MIN_VALUE`, 또는 JDBC URL에 `useCursorFetch=true` + 양수
 * - PostgreSQL: 양수 (리더는 autocommit이 꺼진 트랜잭션에서 읽는다)
 *
 * 재시작하면 이미 읽은 행 수만큼 처음부터 건너뛴다. 재시작이 잦은 대용량에는 [ZeroOffsetCursorItemReader]를 쓴다.
 *
 * ```kotlin
 * ExposedCursorItemReader(
 *     dataSource = dataSource,
 *     fetchSize = Int.MIN_VALUE,
 *     rowMapper = { it.toOrder() },
 * ) {
 *     Orders.selectAll().where { Orders.status eq "PAID" }.orderBy(Orders.id)
 * }
 * ```
 *
 * @param dataSource 읽을 DB. 생략하면 Exposed 기본 Database(`transaction { }`이 쓰는 것)를 Step을 열 때 찾아 쓴다.
 * @param query Step을 열 때 한 번 호출된다.
 */
public class ExposedCursorItemReader<T : Any>(
    private val dataSource: DataSource? = null,
    fetchSize: Int? = null,
    name: String = "ExposedCursorItemReader",
    private val rowMapper: (ResultRow) -> T,
    private val query: () -> Query,
) : AbstractItemCountingItemStreamItemReader<T>() {
    private val cursor = CursorSession(fetchSize)

    init {
        setName(name)
    }

    override fun doOpen() {
        cursor.open(ReaderDatabases.resolve(dataSource), query())
    }

    override fun doRead(): T? = cursor.next()?.let(rowMapper)

    override fun jumpToItem(itemIndex: Int) {
        repeat(itemIndex) { cursor.next() ?: return }
    }

    override fun doClose() {
        cursor.close()
    }
}
