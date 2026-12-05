package com.payflow.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.PayFlowApplication;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MissingRequiredPropertiesException;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Missing database credentials must stop start-up with a clear message, in both dev
 * and prod, and prod must carry none of the dev behaviour.
 *
 * <p>Each start uses its own {@link StandardEnvironment} with the operating-system
 * environment and JVM system properties removed, so a developer's real
 * {@code PAYFLOW_*} values are invisible. No database is contacted: start-up fails
 * before any bean is created, with one message naming every missing variable
 * ({@link com.payflow.config.RequiredDatabaseSettings}).
 */
class ProfileConfigurationTest {

    private static final String DEV_IMPORT = "optional:file:../.env[.properties]";

    @TempDir
    Path tempDir;

    @Test
    void prodFailsClearlyWithoutCredentials() {
        assertStartupFailsWithMissingPlaceholder(isolatedEnvironment("prod", null));
    }

    @Test
    void devFailsClearlyWithoutCredentialsEvenWithAnEmptyEnvFile() throws IOException {
        // Use the real application.yml and application-dev.yml, with the dev import
        // pointed at an empty temporary file instead of the developer's PayFlow/.env.
        Path emptyEnv = Files.createFile(tempDir.resolve("empty.env"));
        Path configDir = Files.createDirectory(tempDir.resolve("config"));
        Files.writeString(configDir.resolve("application.yml"), classpathText("application.yml"));
        String dev = classpathText("application-dev.yml");
        assertThat(dev).contains("import: " + DEV_IMPORT);
        String redirected = dev.replace(DEV_IMPORT,
                "optional:file:" + emptyEnv.toAbsolutePath().toString().replace('\\', '/') + "[.properties]");
        Files.writeString(configDir.resolve("application-dev.yml"), redirected);

        String location = configDir.toAbsolutePath().toString().replace('\\', '/') + "/";
        assertStartupFailsWithMissingPlaceholder(isolatedEnvironment("dev", location));
    }

    @Test
    void prodHasNoDevBehaviour() throws IOException {
        String prod = withoutComments(classpathText("application-prod.yml"));
        String shared = withoutComments(classpathText("application.yml"));
        assertThat(prod).doesNotContain("spring.config.import", "import:", ".env", "h2", "H2", "show-sql");
        assertThat(prod).contains("${PAYFLOW_DB_URL}", "${PAYFLOW_DB_USERNAME}", "${PAYFLOW_DB_PASSWORD}",
                "${PAYFLOW_DB_MIGRATION_USERNAME}", "${PAYFLOW_DB_MIGRATION_PASSWORD}");
        assertThat(shared).contains("clean-disabled: true").doesNotContain("datasource", "import:");
        // No credential placeholder may carry a default value.
        for (String file : new String[] {prod, withoutComments(classpathText("application-dev.yml")), shared}) {
            assertThat(file).doesNotContainPattern("\\$\\{PAYFLOW_[A-Z_]+:");
        }
    }

    private static StandardEnvironment isolatedEnvironment(String profile, String configLocation) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        Map<String, Object> settings = new java.util.HashMap<>();
        settings.put("spring.profiles.active", profile);
        settings.put("spring.main.banner-mode", "off");
        if (configLocation != null) {
            settings.put("spring.config.location", configLocation);
        }
        environment.getPropertySources().addFirst(new MapPropertySource("isolated", settings));
        return environment;
    }

    private static void assertStartupFailsWithMissingPlaceholder(StandardEnvironment environment) {
        SpringApplication application = new SpringApplication(PayFlowApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setEnvironment(environment);
        assertThatThrownBy(application::run)
                .isInstanceOf(MissingRequiredPropertiesException.class)
                .hasMessageContaining("PAYFLOW_DB_URL")
                .hasMessageContaining("PAYFLOW_DB_USERNAME")
                .hasMessageContaining("PAYFLOW_DB_PASSWORD")
                .hasMessageContaining("PAYFLOW_DB_MIGRATION_USERNAME")
                .hasMessageContaining("PAYFLOW_DB_MIGRATION_PASSWORD");
    }

    private static String withoutComments(String yaml) {
        return yaml.lines().filter(line -> !line.strip().startsWith("#"))
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    private static String classpathText(String name) throws IOException {
        try (InputStream in = new ClassPathResource(name).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
