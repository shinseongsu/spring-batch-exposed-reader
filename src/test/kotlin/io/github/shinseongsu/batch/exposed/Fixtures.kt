package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.ItemStreamReader

object Orders : LongIdTable("orders") {
    val status = varchar("status", 10)
    val amount = long("amount")
}

object Codes : Table("codes") {
    val code = varchar("code", 10)
    override val primaryKey = PrimaryKey(code)
}

data class Order(
    val id: Long,
    val status: String,
)

fun ResultRow.toOrder(): Order = Order(this[Orders.id].value, this[Orders.status])

/** id 1..[orderCount], 5의 배수는 CANCEL, 나머지는 PAID. */
fun Database.resetFixtures(
    orderCount: Int = 25,
    codeCount: Int = 15,
) {
    transaction(this) {
        SchemaUtils.drop(Codes, Orders)
        SchemaUtils.create(Orders, Codes)
        Orders.batchInsert(1..orderCount) { n ->
            this[Orders.status] = if (n % 5 == 0) "CANCEL" else "PAID"
            this[Orders.amount] = n * 100L
        }
        Codes.batchInsert((1..codeCount).map { "C%03d".format(it) }) { this[Codes.code] = it }
    }
}

fun paidOrders(): Query = Orders.selectAll().where { Orders.status eq "PAID" }

fun paidIds(orderCount: Int = 25): List<Long> = (1L..orderCount).filter { it % 5 != 0L }

/** open → 끝까지 read → close */
fun <T> ItemStreamReader<T>.readAll(executionContext: ExecutionContext = ExecutionContext()): List<T> {
    open(executionContext)
    try {
        return generateSequence { read() }.toList()
    } finally {
        close()
    }
}

/** open → [count]개 read → update(청크 커밋 시점) → close. 실패 후 재시작을 흉내 낸다. */
fun <T> ItemStreamReader<T>.readThenStop(
    count: Int,
    executionContext: ExecutionContext,
): List<T> {
    open(executionContext)
    try {
        val items = (1..count).mapNotNull { read() }
        update(executionContext)
        return items
    } finally {
        close()
    }
}
