package com.forgeflow.factory;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class LocalFactoryTransactionVerificationTest extends FactoryTransactionVerification {
    @Override void verifyTestDatabase() { }
}
