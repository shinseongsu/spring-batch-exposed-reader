package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.springframework.batch.item.support.AbstractItemCountingItemStreamItemReader
import javax.sql.DataSource

/**
 * `LIMIT pageSize OFFSET page * pageSize`로 한 페이지씩 읽는 리더.
 *
 * 페이지마다 짧은 읽기 전용 트랜잭션을 쓰므로 커넥션을 오래 잡지 않는다.
 * 뒤 페이지로 갈수록 OFFSET 비용이 커지므로 대용량에는 [ZeroOffsetPagingItemReader]를 쓴다.
 *
 * [query]에는 결과 순서가 고정되도록 `orderBy`를 넣어야 한다.
 *
 * ```kotlin
 * ExposedPagingItemReader(
 *     dataSource = dataSource,
 *     pageSize = chunkSize,
 *     rowMapper = { it.toOrder() },
 * ) {
 *     Orders.selectAll().where { Orders.status eq "PAID" }.orderBy(Orders.id)
 * }
 * ```
 *
 * @param dataSource 읽을 DB. 생략하면 Exposed 기본 Database(`transaction { }`이 쓰는 것)를 Step을 열 때 찾아 쓴다.
 * @param query 페이지마다 새로 호출된다. 매번 새 [Query]를 만들어 돌려줘야 한다.
 */
public class ExposedPagingItemReader<T : Any>(
    private val dataSource: DataSource? = null,
    private val pageSize: Int,
    name: String = "ExposedPagingItemReader",
    private val rowMapper: (ResultRow) -> T,
    private val query: () -> Query,
) : AbstractItemCountingItemStreamItemReader<T>() {
    private lateinit var database: Database
    private var page = 0
    private var buffer: List<T> = emptyList()
    private var index = 0
    private var lastPage = false

    init {
        require(pageSize > 0) { "pageSize must be greater than 0" }
        setName(name)
    }

    override fun doOpen() {
        database = ReaderDatabases.resolve(dataSource)
        page = 0
        buffer = emptyList()
        index = 0
        lastPage = false
    }

    override fun doRead(): T? {
        if (index >= buffer.size) {
            if (lastPage) return null
            fetch()
            if (buffer.isEmpty()) return null
        }
        return buffer[index++]
    }

    override fun jumpToItem(itemIndex: Int) {
        page = itemIndex / pageSize
        val skip = itemIndex % pageSize
        if (skip > 0) {
            fetch()
            index = skip
        }
    }

    override fun doClose() {
        buffer = emptyList()
        index = 0
    }

    private fun fetch() {
        val offset = page.toLong() * pageSize
        buffer =
            transaction(database, readOnly = true) {
                query().limit(pageSize).offset(offset).map(rowMapper)
            }
        page++
        index = 0
        lastPage = buffer.size < pageSize
    }
}
