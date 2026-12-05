package com.payflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * Startup test: boots the full Spring application context, the same way
 * {@link PayFlowApplication#main} does, and fails if any configuration or bean is broken.
 * Runs on the test profile (in-memory H2).
 */
@SpringBootTest
@ActiveProfiles("test")
class PayFlowApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context).isNotNull();
        assertThat(context.getBean(PayFlowApplication.class)).isNotNull();
        assertThat(context.getEnvironment().getProperty("spring.application.name"))
                .isEqualTo("payflow-backend");
    }
}
