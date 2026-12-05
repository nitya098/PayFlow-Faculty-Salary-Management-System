package com.payflow.config;

import java.util.Set;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Declares the five database environment variables as required whenever the dev or
 * prod profile is active. Registered in {@code META-INF/spring.factories}.
 *
 * <p>Spring checks required properties before any bean is created, so a missing value
 * stops start-up with one message that names every missing variable, instead of a later
 * driver error. No database is contacted, and values are never logged. The test profile
 * (in-memory H2) does not use these variables and is not affected.
 */
public class RequiredDatabaseSettings
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String[] REQUIRED = {
        "PAYFLOW_DB_URL",
        "PAYFLOW_DB_USERNAME",
        "PAYFLOW_DB_PASSWORD",
        "PAYFLOW_DB_MIGRATION_USERNAME",
        "PAYFLOW_DB_MIGRATION_PASSWORD",
    };

    private static final Set<String> MYSQL_PROFILES = Set.of("dev", "prod");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        for (String profile : environment.getActiveProfiles()) {
            if (MYSQL_PROFILES.contains(profile)) {
                environment.setRequiredProperties(REQUIRED);
                return;
            }
        }
    }
}
