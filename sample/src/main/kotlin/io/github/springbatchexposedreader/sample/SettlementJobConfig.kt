package io.github.springbatchexposedreader.sample

import io.github.springbatchexposedreader.ZeroOffsetCursorItemReader
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.springframework.batch.core.Job
import org.springframework.batch.core.Step
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.item.ItemWriter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager

/** 결제 완료(PAID) 주문을 읽어 수수료 3%를 정산 테이블에 쓴다. */
@Configuration
class SettlementJobConfig(
    private val jobRepository: JobRepository,
    private val transactionManager: PlatformTransactionManager,
) {
    @Bean
    fun settlementJob(): Job =
        JobBuilder("settlementJob", jobRepository)
            .start(settlementStep())
            .build()

    @Bean
    fun settlementStep(): Step =
        StepBuilder("settlementStep", jobRepository)
            .chunk<Order, Order>(CHUNK_SIZE, transactionManager)
            .reader(paidOrderReader())
            .writer(settlementWriter())
            .build()

    // dataSource를 생략하면 exposed-spring-boot-starter가 연결한 Database를 쓴다.
    @Bean
    fun paidOrderReader() =
        ZeroOffsetCursorItemReader<Order>(key = Orders.id) {
            Orders.selectAll().where { Orders.status eq "PAID" }
        }

    // 청크 트랜잭션(SpringTransactionManager) 안에서 실행되므로 transaction { }이 필요 없다.
    @Bean
    fun settlementWriter() =
        ItemWriter<Order> { chunk ->
            Settlements.batchInsert(chunk.items) { order ->
                this[Settlements.orderId] = order.id
                this[Settlements.fee] = order.amount * 3 / 100
            }
        }

    companion object {
        const val CHUNK_SIZE = 100
    }
}
