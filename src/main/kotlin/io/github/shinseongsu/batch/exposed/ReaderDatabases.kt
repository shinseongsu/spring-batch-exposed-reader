package io.github.shinseongsu.batch.exposed

import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * 리더가 쓸 Exposed [Database]를 정한다.
 *
 * - DataSource를 받았으면 그걸로 만든 Database, 안 받았으면 Exposed 기본 Database(`transaction { }`이 쓰는 것).
 * - DataSource 하나당 Database 하나만 만들어 재사용한다.
 * - Exposed는 기본 Database를 따로 지정하지 않으면 "마지막으로 등록된 Database"를 쓴다.
 *   리더가 등록한 Database가 사용자 앱의 `transaction {}` 기본값이 되지 않도록, 원래 기본값을 다시 고정한다.
 */
internal object ReaderDatabases {
    private val databases = ConcurrentHashMap<DataSource, Database>()

    fun resolve(dataSource: DataSource?): Database =
        if (dataSource != null) {
            databases[dataSource] ?: connect(dataSource)
        } else {
            TransactionManager.primaryDatabase
                ?: error("No DataSource was given and no Exposed Database is connected. Pass dataSource or call Database.connect().")
        }

    @Synchronized
    private fun connect(dataSource: DataSource): Database {
        databases[dataSource]?.let { return it }
        val previous = TransactionManager.primaryDatabase
        val database = Database.connect(dataSource)
        if (previous != null && TransactionManager.defaultDatabase == null) {
            TransactionManager.defaultDatabase = previous
        }
        databases[dataSource] = database
        return database
    }
}
