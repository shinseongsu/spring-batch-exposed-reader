package io.github.shinseongsu.batch.exposed

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.cause
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isSameInstanceAs
import org.h2.jdbcx.JdbcDataSource
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.ItemStreamException

class ReadersTest {
    private val dataSource = JdbcDataSource().apply { setURL("jdbc:h2:mem:readers;DB_CLOSE_DELAY=-1") }
    private val db = Database.connect(dataSource)

    @BeforeEach
    fun setUp() = db.resetFixtures()

    private fun List<Order>.ids() = map { it.id }

    private fun insertPaidOrder() =
        transaction(db) {
            Orders.insert {
                it[status] = "PAID"
                it[amount] = 0
            }
        }

    @Nested
    inner class Paging {
        private fun reader() =
            ExposedPagingItemReader(dataSource = dataSource, pageSize = 3, rowMapper = { it.toOrder() }) {
                paidOrders().orderBy(Orders.id)
            }

        @Test
        fun `reads every page in order`() {
            assertThat(reader().readAll().ids()).isEqualTo(paidIds())
        }

        @Test
        fun `restarts from the saved read count`() {
            val ec = ExecutionContext()
            val first = reader().readThenStop(7, ec)
            val rest = reader().readAll(ec)

            assertThat((first + rest).ids()).isEqualTo(paidIds())
        }
    }

    @Nested
    inner class Cursor {
        private fun reader() =
            ExposedCursorItemReader(dataSource = dataSource, rowMapper = { it.toOrder() }) {
                paidOrders().orderBy(Orders.id)
            }

        @Test
        fun `reads all rows`() {
            assertThat(reader().readAll().ids()).isEqualTo(paidIds())
        }

        @Test
        fun `restarts by skipping the saved read count`() {
            val ec = ExecutionContext()
            val first = reader().readThenStop(7, ec)
            val rest = reader().readAll(ec)

            assertThat((first + rest).ids()).isEqualTo(paidIds())
        }

        @Test
        fun `keeps reading while other transactions write`() {
            val reader = reader()
            reader.open(ExecutionContext())
            val ids = mutableListOf<Long>()
            while (true) {
                val order = reader.read() ?: break
                ids += order.id
                // 청크 쓰기처럼 다른 트랜잭션에서 쓰기
                transaction(db) {
                    Orders.insert {
                        it[status] = "NEW"
                        it[amount] = 0
                    }
                }
            }
            reader.close()

            assertThat(ids).isEqualTo(paidIds())
        }
    }

    @Nested
    inner class ZeroOffsetPaging {
        private fun reader(order: SortOrder = SortOrder.ASC) =
            ZeroOffsetPagingItemReader(
                dataSource = dataSource,
                pageSize = 3,
                key = Orders.id,
                order = order,
                rowMapper = { it.toOrder() },
            ) {
                paidOrders()
            }

        @Test
        fun `reads all rows by key`() {
            assertThat(reader().readAll().ids()).isEqualTo(paidIds())
        }

        @Test
        fun `reads in descending order`() {
            assertThat(reader(SortOrder.DESC).readAll().ids()).isEqualTo(paidIds().reversed())
        }

        @Test
        fun `restarts after the saved key`() {
            val ec = ExecutionContext()
            val first = reader().readThenStop(7, ec)
            val rest = reader().readAll(ec)

            assertThat(ec.get("ZeroOffsetPagingItemReader.read.key")).isEqualTo(paidIds()[6])
            assertThat((first + rest).ids()).isEqualTo(paidIds())
        }

        @Test
        fun `ignores rows inserted after the reader opened`() {
            val reader = reader()
            reader.open(ExecutionContext())
            val first = listOfNotNull(reader.read(), reader.read())
            insertPaidOrder()
            val rest = generateSequence { reader.read() }.toList()
            reader.close()

            assertThat((first + rest).ids()).isEqualTo(paidIds())
        }

        @Test
        fun `works with a string key`() {
            val reader =
                ZeroOffsetPagingItemReader(dataSource = dataSource, pageSize = 4, key = Codes.code, rowMapper = { it[Codes.code] }) {
                    Codes.selectAll()
                }

            assertThat(reader.readAll()).isEqualTo((1..15).map { "C%03d".format(it) })
        }

        @Test
        fun `returns nothing when no row matches`() {
            val reader =
                ZeroOffsetPagingItemReader(dataSource = dataSource, pageSize = 3, key = Orders.id, rowMapper = { it.toOrder() }) {
                    Orders.selectAll().where { Orders.status eq "NONE" }
                }

            assertThat(reader.readAll()).isEmpty()
        }

        @Test
        fun `rejects a query with orderBy`() {
            val reader =
                ZeroOffsetPagingItemReader(dataSource = dataSource, pageSize = 3, key = Orders.id, rowMapper = { it.toOrder() }) {
                    paidOrders().orderBy(Orders.amount)
                }

            assertFailure { reader.open(ExecutionContext()) }
                .isInstanceOf<ItemStreamException>()
                .cause()
                .isNotNull()
                .isInstanceOf<IllegalArgumentException>()
        }
    }

    @Nested
    inner class ZeroOffsetCursor {
        private fun reader(order: SortOrder = SortOrder.ASC) =
            ZeroOffsetCursorItemReader(dataSource = dataSource, key = Orders.id, order = order, rowMapper = { it.toOrder() }) {
                paidOrders()
            }

        @Test
        fun `reads all rows by key`() {
            assertThat(reader().readAll().ids()).isEqualTo(paidIds())
        }

        @Test
        fun `reads in descending order`() {
            assertThat(reader(SortOrder.DESC).readAll().ids()).isEqualTo(paidIds().reversed())
        }

        @Test
        fun `restarts after the saved key`() {
            val ec = ExecutionContext()
            val first = reader().readThenStop(7, ec)
            val rest = reader().readAll(ec)

            assertThat(ec.get("ZeroOffsetCursorItemReader.read.key")).isEqualTo(paidIds()[6])
            assertThat((first + rest).ids()).isEqualTo(paidIds())
        }

        @Test
        fun `ignores rows inserted after the reader opened`() {
            val reader = reader(SortOrder.DESC)
            reader.open(ExecutionContext())
            insertPaidOrder()
            val ids = generateSequence { reader.read() }.toList().ids()
            reader.close()

            assertThat(ids).isEqualTo(paidIds().reversed())
        }

        @Test
        fun `returns nothing when no row matches`() {
            val reader =
                ZeroOffsetCursorItemReader(dataSource = dataSource, key = Orders.id, rowMapper = { it.toOrder() }) {
                    Orders.selectAll().where { Orders.status eq "NONE" }
                }

            assertThat(reader.readAll()).isEmpty()
        }
    }

    @Test
    fun `default names follow the class name`() {
        val ec = ExecutionContext()
        ExposedPagingItemReader(dataSource = dataSource, pageSize = 3, rowMapper = { it.toOrder() }) {
            paidOrders().orderBy(Orders.id)
        }.readThenStop(1, ec)

        assertThat(ec.getInt("ExposedPagingItemReader.read.count")).isEqualTo(1)
    }

    @Test
    fun `uses the default Database when no DataSource is given`() {
        TransactionManager.defaultDatabase = db
        try {
            val reader =
                ZeroOffsetCursorItemReader(key = Orders.id, rowMapper = { it.toOrder() }) {
                    paidOrders()
                }

            assertThat(reader.readAll().ids()).isEqualTo(paidIds())
        } finally {
            TransactionManager.defaultDatabase = null
        }
    }

    @Test
    fun `creating a reader does not change the app's default Database`() {
        val before = TransactionManager.primaryDatabase
        val otherDataSource = JdbcDataSource().apply { setURL("jdbc:h2:mem:other;DB_CLOSE_DELAY=-1") }

        ExposedCursorItemReader(dataSource = otherDataSource, rowMapper = { it.toOrder() }) { paidOrders() }

        assertThat(TransactionManager.primaryDatabase).isSameInstanceAs(before)
    }
}
