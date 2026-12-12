package io.github.springbatchexposedreader

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.jdbc.Query
import javax.sql.DataSource
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.full.primaryConstructor

/**
 * [T]의 주 생성자 파라미터를 같은 이름의 컬럼에 맞춰 채우는 rowMapper.
 *
 * - 이름은 대소문자와 `_`를 무시하고 비교한다 (`created_date` 컬럼 → `createdDate` 파라미터).
 * - `EntityID` 값은 파라미터 타입이 `EntityID`가 아니면 `.value`로 풀어 넣는다.
 * - 맞는 컬럼이 없는 파라미터는 기본값이 있으면 기본값, nullable이면 null을 쓴다.
 * - kotlin-reflect가 필요하다 (Spring Boot Kotlin 프로젝트에는 보통 들어 있다).
 */
@PublishedApi
internal class AutoRowMapper<T : Any>(
    private val type: KClass<T>,
) : (ResultRow) -> T {
    private val constructor: KFunction<T> =
        try {
            type.primaryConstructor ?: type.constructors.singleOrNull()
        } catch (e: Error) {
            if (e::class.simpleName != "KotlinReflectionNotSupportedError") throw e
            throw IllegalStateException(
                "Mapping rows to ${type.simpleName} needs kotlin-reflect on the classpath. Add it or pass rowMapper.",
                e,
            )
        } ?: throw IllegalArgumentException("${type.simpleName} has no primary constructor. Pass rowMapper.")

    private var bindings: Map<KParameter, Column<*>?>? = null

    override fun invoke(row: ResultRow): T {
        val bindings = bindings ?: bind(row).also { bindings = it }
        val args = HashMap<KParameter, Any?>(bindings.size)
        for ((parameter, column) in bindings) {
            args[parameter] = column?.let { unwrap(row[it], parameter) }
        }
        return constructor.callBy(args)
    }

    private fun bind(row: ResultRow): Map<KParameter, Column<*>?> {
        val columns =
            row.fieldIndex.keys
                .filterIsInstance<Column<*>>()
                .groupBy { normalize(it.name) }
        val bindings = LinkedHashMap<KParameter, Column<*>?>()
        for (parameter in constructor.parameters) {
            val candidates = columns[normalize(parameter.name.orEmpty())].orEmpty()
            when {
                candidates.size == 1 -> bindings[parameter] = candidates.single()

                candidates.size > 1 -> throw IllegalArgumentException(
                    "${type.simpleName}.${parameter.name} matches several columns ${candidates.map {
                        "${it.table.tableName}.${it.name}"
                    }}. Pass rowMapper.",
                )

                parameter.isOptional -> Unit

                parameter.type.isMarkedNullable -> bindings[parameter] = null

                else -> throw IllegalArgumentException(
                    "${type.simpleName}.${parameter.name} has no matching column in the query. Pass rowMapper.",
                )
            }
        }
        return bindings
    }

    private fun unwrap(
        value: Any?,
        parameter: KParameter,
    ): Any? = if (value is EntityID<*> && parameter.type.classifier != EntityID::class) value.value else value

    private fun normalize(name: String): String = name.replace("_", "").lowercase()
}

/** [ExposedPagingItemReader]를 rowMapper 없이 만든다. 행은 [T]의 생성자 파라미터 이름으로 매핑된다 ([AutoRowMapper]). */
public inline fun <reified T : Any> ExposedPagingItemReader(
    dataSource: DataSource? = null,
    pageSize: Int,
    name: String = "ExposedPagingItemReader",
    noinline query: () -> Query,
): ExposedPagingItemReader<T> = ExposedPagingItemReader(dataSource, pageSize, name, AutoRowMapper(T::class), query)

/** [ExposedCursorItemReader]를 rowMapper 없이 만든다. 행은 [T]의 생성자 파라미터 이름으로 매핑된다 ([AutoRowMapper]). */
public inline fun <reified T : Any> ExposedCursorItemReader(
    dataSource: DataSource? = null,
    fetchSize: Int? = null,
    name: String = "ExposedCursorItemReader",
    noinline query: () -> Query,
): ExposedCursorItemReader<T> = ExposedCursorItemReader(dataSource, fetchSize, name, AutoRowMapper(T::class), query)

/** [ZeroOffsetPagingItemReader]를 rowMapper 없이 만든다. 행은 [T]의 생성자 파라미터 이름으로 매핑된다 ([AutoRowMapper]). */
public inline fun <reified T : Any> ZeroOffsetPagingItemReader(
    dataSource: DataSource? = null,
    pageSize: Int,
    key: Column<*>,
    order: SortOrder = SortOrder.ASC,
    name: String = "ZeroOffsetPagingItemReader",
    noinline query: () -> Query,
): ZeroOffsetPagingItemReader<T> = ZeroOffsetPagingItemReader(dataSource, pageSize, key, order, name, AutoRowMapper(T::class), query)

/** [ZeroOffsetCursorItemReader]를 rowMapper 없이 만든다. 행은 [T]의 생성자 파라미터 이름으로 매핑된다 ([AutoRowMapper]). */
public inline fun <reified T : Any> ZeroOffsetCursorItemReader(
    dataSource: DataSource? = null,
    key: Column<*>,
    order: SortOrder = SortOrder.ASC,
    fetchSize: Int? = null,
    name: String = "ZeroOffsetCursorItemReader",
    noinline query: () -> Query,
): ZeroOffsetCursorItemReader<T> = ZeroOffsetCursorItemReader(dataSource, key, order, fetchSize, name, AutoRowMapper(T::class), query)
