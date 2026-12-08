package com.forgeflow.factory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles(value = "oracle", inheritProfiles = false)
@EnabledIfEnvironmentVariable(named = "FORGEFLOW_ORACLE_TEST", matches = "1")
class OracleMeasuredCutReplacementTest extends MeasuredCutReplacementTest {
    @BeforeEach void requireDisposableSchema() {
        String owner = jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM dual", String.class);
        String schema = jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual", String.class);
        assertThat(owner).startsWith("FF_TEST_").isEqualTo(schema);
    }
}
