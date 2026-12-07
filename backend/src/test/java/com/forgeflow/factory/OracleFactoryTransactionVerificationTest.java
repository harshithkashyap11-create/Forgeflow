package com.forgeflow.factory;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("oracle")
@EnabledIfEnvironmentVariable(named="FORGEFLOW_ORACLE_TEST",matches="1")
class OracleFactoryTransactionVerificationTest extends FactoryTransactionVerification {
    @Override void verifyTestDatabase() {
        String schema=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM DUAL",String.class);
        String user=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM DUAL",String.class);
        if (schema==null || !schema.startsWith("FF_TEST_") || !schema.equals(user))
            throw new IllegalStateException("Oracle verification requires a disposable FF_TEST_ schema.");
    }
}
