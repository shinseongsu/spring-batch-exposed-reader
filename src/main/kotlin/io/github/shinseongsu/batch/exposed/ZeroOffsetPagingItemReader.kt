package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.support.AbstractItemCountingItemStreamItemReader
import javax.sql.DataSource

/**
 * OFFSET 없이 `WHERE key > :마지막키 ORDER BY key LIMIT pageSize`로 한 페이지씩 읽는 리더.
 *
 * 몇 번째 페이지든 인덱스를 타고 바로 시작하므로 뒤로 가도 느려지지 않는다.
 * 시작할 때 조건에 맞는 마지막 키를 고정해 두므로 배치 도중 새로 들어온 행은 읽지 않는다.
 * 재시작하면 마지막으로 읽은 키 다음부터 이어서 읽는다.
 *
 * - [key]는 값이 유일하고 null이 아니어야 하며 인덱스가 있어야 한다. 보통 PK.
 * - 정렬과 limit은 리더가 넣으므로 [query]에 `orderBy`, `limit`을 넣지 않는다.
 * - 키 값은 ExecutionContext에 저장되므로 Long, String 같은 단순 타입이어야 한다. (EntityID는 안의 값으로 저장)
 *
 * ```kotlin
 * ZeroOffsetPagingItemReader(
 *     dataSource = dataSource,
 *     pageSize = chunkSize,
 *     key = Orders.id,
 *     rowMapper = { it.toOrder() },
 * ) {
 *     Orders.selectAll().where { Orders.status eq "PAID" }
 * }
 * ```
 *
 * @param dataSource 읽을 DB. 생략하면 Exposed 기본 Database(`transaction { }`이 쓰는 것)를 Step을 열 때 찾아 쓴다.
 * @param order 키를 읽는 방향. 기본 ASC.
 * @param query 페이지마다 새로 호출된다. 매번 새 [Query]를 만들어 돌려줘야 한다.
 */
public class ZeroOffsetPagingItemReader<T : Any>(
    private val dataSource: DataSource? = null,
    private val pageSize: Int,
    key: Column<*>,
    order: SortOrder = SortOrder.ASC,
    name: String = "ZeroOffsetPagingItemReader",
    private val rowMapper: (ResultRow) -> T,
    private val query: () -> Query,
) : AbstractItemCountingItemStreamItemReader<T>() {
    private lateinit var database: Database
    private val state = ZeroOffsetState(key, order)
    private var buffer: List<Pair<Any, T>> = emptyList()
    private var index = 0
    private var lastPage = false
    private var fetchedKey: Any? = null

    init {
        require(pageSize > 0) { "pageSize must be greater than 0" }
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
        database = ReaderDatabases.resolve(dataSource)
        buffer = emptyList()
        index = 0
        fetchedKey = state.readKey
        lastPage = !state.prepare(database, query)
    }

    override fun doRead(): T? {
        if (index >= buffer.size) {
            if (lastPage) return null
            fetch()
            if (buffer.isEmpty()) return null
        }
        val (key, item) = buffer[index++]
        state.readKey = key
        return item
    }

    // 키를 복원했으면 그 다음부터 읽으므로 건너뛸 것이 없다.
    override fun jumpToItem(itemIndex: Int) {
        if (!state.restored) super.jumpToItem(itemIndex)
    }

    override fun doClose() {
        buffer = emptyList()
        index = 0
        state.reset()
    }

    private fun fetch() {
        val after = fetchedKey
        buffer =
            transaction(database, readOnly = true) {
                state
                    .applyTo(query(), after)
                    .limit(pageSize)
                    .map { row -> state.keyOf(row) to rowMapper(row) }
            }
        index = 0
        lastPage = buffer.size < pageSize
        buffer.lastOrNull()?.let { fetchedKey = it.first }
    }
}
