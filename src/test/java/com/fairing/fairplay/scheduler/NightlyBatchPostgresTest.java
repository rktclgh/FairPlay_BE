package com.fairing.fairplay.scheduler;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * GROUP BY 규칙과 json 컬럼 바인딩은 H2와 PostgreSQL이 다르게 동작하므로 CI의 PostgreSQL에서도 돌린다.
 * PostgresSchemaSmokeTest가 빈 public 스키마를 기대하므로 별도 스키마를 쓴다.
 */
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.url=${SCHEMA_SMOKE_DB_URL:jdbc:postgresql://127.0.0.1:5432/fairplay}",
        "spring.datasource.username=${SCHEMA_SMOKE_DB_USERNAME:fairplay}",
        "spring.datasource.password=${SCHEMA_SMOKE_DB_PASSWORD:fairplay}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.datasource.hikari.connection-init-sql=CREATE SCHEMA IF NOT EXISTS nightly_batch_test",
        "spring.datasource.hikari.data-source-properties.currentSchema=nightly_batch_test",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.open-in-view=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.main.lazy-initialization=true"
})
@EnabledIfEnvironmentVariable(named = "FAIRPLAY_SCHEMA_SMOKE_ENABLED", matches = "true")
class NightlyBatchPostgresTest extends NightlyBatchTestSupport {
}
