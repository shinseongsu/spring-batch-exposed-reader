package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.Query
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.support.AbstractItemCountingItemStreamItemReader
import javax.sql.DataSource

/**
 * [key] 순서로 정렬한 결과를 커서로 한 행씩 읽고, 재시작할 때는 마지막으로 읽은 키 다음부터 커서를 다시 여는 리더.
 *
 * [ExposedCursorItemReader]는 재시작 시 이미 읽은 행 수만큼 처음부터 다시 건너뛰지만,
 * 이 리더는 `WHERE key > :마지막키`로 바로 이어서 연다.
 * 시작할 때 조건에 맞는 마지막 키를 고정해 두므로 배치 도중 새로 들어온 행은 읽지 않는다.
 *
 * - [key]는 값이 유일하고 null이 아니어야 하며 인덱스가 있어야 한다. 보통 PK.
 * - 정렬은 리더가 넣으므로 [query]에 `orderBy`, `limit`을 넣지 않는다.
 * - 커넥션·[fetchSize] 주의사항은 [ExposedCursorItemReader]와 같다.
 *
 * ```kotlin
 * ZeroOffsetCursorItemReader(
 *     dataSource = dataSource,
 *     key = Orders.id,
 *     fetchSize = Int.MIN_VALUE,
 *     rowMapper = { it.toOrder() },
 * ) {
 *     Orders.selectAll().where { Orders.status eq "PAID" }
 * }
 * ```
 *
 * @param dataSource 읽을 DB. 생략하면 Exposed 기본 Database(`transaction { }`이 쓰는 것)를 Step을 열 때 찾아 쓴다.
 * @param order 키를 읽는 방향. 기본 ASC.
 * @param query Step을 열 때 한 번 호출된다.
 */
public class ZeroOffsetCursorItemReader<T : Any>(
    private val dataSource: DataSource? = null,
    key: Column<*>,
    order: SortOrder = SortOrder.ASC,
    fetchSize: Int? = null,
    name: String = "ZeroOffsetCursorItemReader",
    private val rowMapper: (ResultRow) -> T,
    private val query: () -> Query,
) : AbstractItemCountingItemStreamItemReader<T>() {
    private val state = ZeroOffsetState(key, order)
    private val cursor = CursorSession(fetchSize)
    private var empty = false

    init {
        setName(name)
    }

    override fun open(executionContext: ExecutionContext) {
        state.reset()
        if (isSaveState) state.restore(executionContext, ::getExecutionContextKey)
        super.open(executionContext)
    }

    override fun update(executionContext: ExecutionContext) {
        super.update(executionContext)
        if (isSaveState) state.save(executionContext, ::getExecutionContextKey)
    }

    override fun doOpen() {
        val database = ReaderDatabases.resolve(dataSource)
        empty = !state.prepare(database, query)
        if (!empty) cursor.open(database, state.applyTo(query(), state.readKey))
    }

    override fun doRead(): T? {
        if (empty) return null
        val row = cursor.next() ?: return null
        state.readKey = state.keyOf(row)
        return rowMapper(row)
    }

    override fun jumpToItem(itemIndex: Int) {
        if (!empty && !state.restored) repeat(itemIndex) { cursor.next() ?: return }
    }

    override fun doClose() {
        cursor.close()
        state.reset()
    }
}
