package io.github.springbatchexposedreader

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.messageContains
import org.h2.jdbcx.JdbcDataSource
import org.jetbrains.exposed.v1.jdbc.Database
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AutoRowMapperTest {
    private val dataSource = JdbcDataSource().apply { setURL("jdbc:h2:mem:auto;DB_CLOSE_DELAY=-1") }
    private val db = Database.connect(dataSource)

    @BeforeEach
    fun setUp() = db.resetFixtures()

    data class PaidOrder(
        val id: Long,
        val status: String,
        val amount: Long,
        val memo: String? = "none",
        val note: String?,
    )

    data class Broken(
        val id: Long,
        val missing: String,
    )

    @Test
    fun `maps rows by constructor parameter names`() {
        val items = ExposedCursorItemReader<PaidOrder>(dataSource = dataSource) { paidOrders() }.readAll()

        assertThat(items.map { it.id }).isEqualTo(paidIds())
        assertThat(items.first()).isEqualTo(PaidOrder(id = 1, status = "PAID", amount = 100, memo = "none", note = null))
    }

    @Test
    fun `works with every reader`() {
        val readers =
            listOf(
                ExposedPagingItemReader<Order>(dataSource = dataSource, pageSize = 4) { paidOrders() },
                ExposedCursorItemReader<Order>(dataSource = dataSource) { paidOrders() },
                ZeroOffsetPagingItemReader<Order>(dataSource = dataSource, pageSize = 4, key = Orders.id) { paidOrders() },
                ZeroOffsetCursorItemReader<Order>(dataSource = dataSource, key = Orders.id) { paidOrders() },
            )

        readers.forEach { assertThat(it.readAll().map(Order::id)).isEqualTo(paidIds()) }
    }

    @Test
    fun `fails with a clear message when a parameter has no column`() {
        val reader = ExposedCursorItemReader<Broken>(dataSource = dataSource) { paidOrders() }

        assertFailure { reader.readAll() }
            .isInstanceOf<IllegalArgumentException>()
            .messageContains("Broken.missing")
    }
}
