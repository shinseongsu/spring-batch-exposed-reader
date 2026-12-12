package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.statements.jdbc.JdbcResult
import org.jetbrains.exposed.v1.jdbc.transactions.transactionManager
import java.sql.ResultSet

/**
 * Cursor 리더가 Step 동안 붙잡고 있는 전용 연결.
 *
 * - 청크 트랜잭션과 섞이지 않도록 별도의 읽기 전용 Exposed 트랜잭션(= 별도 커넥션)을 연다.
 * - `Query.iterator()`는 MySQL처럼 다중 ResultSet을 지원하지 않는 DB에서 결과를 전부 메모리에 올리므로,
 *   ResultSet을 직접 한 행씩 읽는다.
 */
internal class CursorSession(
    private val fetchSize: Int?,
) {
    private var transaction: JdbcTransaction? = null
    private var resultSet: ResultSet? = null
    private var fieldIndex: Map<Expression<*>, Int> = emptyMap()

    fun open(
        database: Database,
        query: Query,
    ) {
        check(transaction == null) { "Cursor is already open" }
        fetchSize?.let { query.fetchSize(it) }
        val executable = withoutDuplicateFields(query)

        val manager = database.transactionManager
        val tx = manager.newTransaction(manager.defaultIsolationLevel, readOnly = true, outerTransaction = null)
        transaction = tx
        try {
            resultSet = tx.execQuery(executable) { it } ?: error("A ResultSet was expected, but none was retrieved")
            fieldIndex =
                executable.set.realFields
                    .toSet()
                    .mapIndexed { index, field -> field to index }
                    .toMap()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun next(): ResultRow? {
        val rs = checkNotNull(resultSet) { "Cursor is not open" }
        return if (rs.next()) ResultRow.create(JdbcResult(rs), fieldIndex) else null
    }

    fun close() {
        runCatching { resultSet?.close() }
        transaction?.let { tx ->
            runCatching { tx.closeExecutedStatements() }
            runCatching { tx.rollback() }
            runCatching { tx.close() }
        }
        resultSet = null
        transaction = null
        fieldIndex = emptyMap()
    }

    // Exposed Query.iterator()와 같은 처리: 같은 컬럼을 두 번 select하면 인덱스가 어긋나므로 중복을 뺀다.
    private fun withoutDuplicateFields(query: Query): Query {
        val distinct = query.set.fields.distinct()
        return if (distinct.size < query.set.fields.size) query.copy().adjustSelect { select(distinct) } else query
    }
}
