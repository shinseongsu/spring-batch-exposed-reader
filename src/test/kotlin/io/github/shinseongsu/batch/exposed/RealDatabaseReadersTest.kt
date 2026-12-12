package io.github.shinseongsu.batch.exposed

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.mysql.cj.jdbc.MysqlDataSource
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.Test
import org.postgresql.ds.PGSimpleDataSource
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.ItemStreamReader
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import javax.sql.DataSource

/** 실제 MySQL·PostgreSQL에서 네 리더를 확인한다. Docker가 없으면 건너뛴다. */
@Testcontainers(disabledWithoutDocker = true)
class RealDatabaseReadersTest {
    companion object {
        private const val ROWS = 1_000

        @Container
        @JvmStatic
        val mysql = MySQLContainer("mysql:8.4")

        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }

    // MySQL은 Int.MIN_VALUE여야 한 행씩 스트리밍한다. PostgreSQL은 양수면 커서로 나눠 받는다.
    @Test
    fun mysql() =
        assertAllReaders(
            MysqlDataSource().apply {
                setURL(mysql.jdbcUrl)
                user = mysql.username
                password = mysql.password
            },
            cursorFetchSize = Int.MIN_VALUE,
        )

    @Test
    fun postgresql() =
        assertAllReaders(
            PGSimpleDataSource().apply {
                setURL(postgres.jdbcUrl)
                user = postgres.username
                password = postgres.password
            },
            cursorFetchSize = 100,
        )

    private fun assertAllReaders(
        dataSource: DataSource,
        cursorFetchSize: Int,
    ) {
        val db = Database.connect(dataSource)
        db.resetFixtures(orderCount = ROWS)
        val expected = paidIds(ROWS)

        val readers: Map<String, ItemStreamReader<Order>> =
            mapOf(
                "paging" to
                    ExposedPagingItemReader(dataSource = dataSource, pageSize = 100, rowMapper = { it.toOrder() }) {
                        paidOrders().orderBy(Orders.id)
                    },
                "cursor" to
                    ExposedCursorItemReader(dataSource = dataSource, fetchSize = cursorFetchSize, rowMapper = { it.toOrder() }) {
                        paidOrders().orderBy(Orders.id)
                    },
                "zeroOffsetPaging" to
                    ZeroOffsetPagingItemReader(dataSource = dataSource, pageSize = 100, key = Orders.id, rowMapper = { it.toOrder() }) {
                        paidOrders()
                    },
                "zeroOffsetCursor" to
                    ZeroOffsetCursorItemReader(
                        dataSource = dataSource,
                        key = Orders.id,
                        fetchSize = cursorFetchSize,
                        rowMapper = { it.toOrder() },
                    ) {
                        paidOrders()
                    },
            )

        readers.forEach { (name, reader) ->
            reader.open(ExecutionContext())
            val ids = mutableListOf<Long>()
            while (true) {
                val order = reader.read() ?: break
                ids += order.id
                // 스트리밍 중에도 다른 커넥션의 쓰기가 막히지 않아야 한다 (청크 쓰기 흉내)
                if (ids.size % 100 == 0) {
                    transaction(db) {
                        Orders.insert {
                            it[status] = "NEW"
                            it[amount] = 0
                        }
                    }
                }
            }
            reader.close()
            assertThat(ids, name).isEqualTo(expected)
        }
    }
}
