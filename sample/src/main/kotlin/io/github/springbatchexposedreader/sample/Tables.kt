package io.github.springbatchexposedreader.sample

import org.jetbrains.exposed.v1.core.dao.id.LongIdTable

object Orders : LongIdTable("orders") {
    val status = varchar("status", 10)
    val amount = long("amount")
}

object Settlements : LongIdTable("settlements") {
    val orderId = long("order_id")
    val fee = long("fee")
}

/** 리더가 컬럼 이름(id, status, amount)으로 자동 매핑한다. */
data class Order(
    val id: Long,
    val status: String,
    val amount: Long,
)
