package io.github.springbatchexposedreader.sample

import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.test.JobLauncherTestUtils
import org.springframework.batch.test.context.SpringBatchTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

@SpringBatchTest
@SpringBootTest(properties = ["spring.batch.job.enabled=false"])
class SettlementJobTest {
    @Autowired
    lateinit var jobLauncherTestUtils: JobLauncherTestUtils

    @BeforeEach
    fun clean() {
        transaction { Settlements.deleteAll() }
    }

    @Test
    fun `settles every paid order`() {
        val execution = jobLauncherTestUtils.launchJob()

        assertThat(execution.status).isEqualTo(BatchStatus.COMPLETED)
        transaction {
            assertThat(Settlements.selectAll().count()).isEqualTo(800)
            val first = Settlements.selectAll().orderBy(Settlements.orderId).first()
            assertThat(first[Settlements.orderId]).isEqualTo(1L)
            assertThat(first[Settlements.fee]).isEqualTo(30L)
        }
    }
}
