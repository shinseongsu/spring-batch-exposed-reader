package io.github.shinseongsu.batch.exposed

import org.apache.commons.logging.LogFactory
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.GreaterEqOp
import org.jetbrains.exposed.v1.core.GreaterOp
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.LessEqOp
import org.jetbrains.exposed.v1.core.LessOp
import org.jetbrains.exposed.v1.core.QueryParameter
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.springframework.batch.item.ExecutionContext

/**
 * ZeroOffset 리더 두 개가 같이 쓰는 키 상태.
 *
 * - 시작할 때 조건에 맞는 마지막 키(ASC면 최대, DESC면 최소)를 한 번 구해 `endKey`로 고정한다.
 *   배치 도중 새로 들어온 행은 읽지 않는다.
 * - 조건: ASC면 `key > :readKey AND key <= :endKey ORDER BY key ASC`, DESC면 반대.
 * - `readKey`(마지막으로 돌려준 행의 키)와 `endKey`를 ExecutionContext에 저장해 재시작 시 이어서 읽는다.
 */
internal class ZeroOffsetState(
    private val column: Column<*>,
    private val order: SortOrder,
) {
    @Suppress("UNCHECKED_CAST")
    private val columnType = column.columnType as IColumnType<Any>
    private val ascending =
        when (order) {
            SortOrder.ASC, SortOrder.ASC_NULLS_FIRST, SortOrder.ASC_NULLS_LAST -> true
            SortOrder.DESC, SortOrder.DESC_NULLS_FIRST, SortOrder.DESC_NULLS_LAST -> false
        }

    var readKey: Any? = null
    var endKey: Any? = null
        private set
    var restored: Boolean = false
        private set

    fun restore(
        executionContext: ExecutionContext,
        contextKey: (String) -> String,
    ) {
        readKey = executionContext.get(contextKey(READ_KEY))?.let(::fromStorable)
        endKey = executionContext.get(contextKey(END_KEY))?.let(::fromStorable)
        restored = readKey != null
    }

    fun save(
        executionContext: ExecutionContext,
        contextKey: (String) -> String,
    ) {
        readKey?.let { executionContext.put(contextKey(READ_KEY), toStorable(it)) }
        endKey?.let { executionContext.put(contextKey(END_KEY), toStorable(it)) }
    }

    fun reset() {
        readKey = null
        endKey = null
        restored = false
    }

    /** 끝 키를 아직 모르면 구한다. 읽을 행이 하나도 없으면 false. */
    fun prepare(
        database: Database,
        query: () -> Query,
    ): Boolean {
        if (endKey == null) {
            endKey =
                transaction(database, readOnly = true) {
                    validated(query())
                        .adjustSelect { select(column) }
                        .orderBy(column to if (ascending) SortOrder.DESC else SortOrder.ASC)
                        .limit(1)
                        .firstOrNull()
                        ?.get(column)
                }
        }
        log.debug("ZeroOffset key range: column=${column.name}, order=$order, after=$readKey, end=$endKey")
        return endKey != null
    }

    fun applyTo(
        query: Query,
        after: Any?,
    ): Query {
        val end = checkNotNull(endKey) { "prepare() must be called first" }
        val q = validated(query)
        q.andWhere { if (ascending) LessEqOp(column, param(end)) else GreaterEqOp(column, param(end)) }
        if (after != null) {
            q.andWhere { if (ascending) GreaterOp(column, param(after)) else LessOp(column, param(after)) }
        }
        return q.orderBy(column to order)
    }

    fun keyOf(row: ResultRow): Any = row[column] ?: error("ZeroOffset key column '${column.name}' must not be null")

    private fun validated(query: Query): Query {
        require(query.orderByExpressions.isEmpty()) {
            "ZeroOffset readers order by the key column '${column.name}'. Remove orderBy from the query."
        }
        require(query.limit == null) { "ZeroOffset readers set the limit themselves. Remove limit from the query." }
        return query
    }

    private fun param(value: Any) = QueryParameter(value, columnType)

    // ExecutionContext에는 EntityID 대신 안의 값(Long, String 등)을 넣는다.
    private fun toStorable(value: Any): Any = (value as? EntityID<*>)?.value ?: value

    private fun fromStorable(raw: Any): Any = columnType.valueFromDB(raw) ?: raw

    private companion object {
        const val READ_KEY = "read.key"
        const val END_KEY = "end.key"
        val log = LogFactory.getLog(ZeroOffsetState::class.java)
    }
}
