package dev.instaclone.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * The deployment's migration step: with profile {@code migrate} the API image starts only a data
 * source and Flyway (no web server, no cache, no storage), applies pending migrations and exits 0;
 * a failing migration exits non-zero. Postgres runs each migration in a transaction, so a failed
 * one leaves the schema unchanged.
 */
final class MigrateMode {

    static final String PROFILE = "migrate";

    private MigrateMode() {
    }

    /** Whether {@code migrate} is among the active profiles (SPRING_PROFILES_ACTIVE, system property or argument). */
    static boolean requested(String[] args) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SimpleCommandLinePropertySource(args));
        return environment.matchesProfiles(PROFILE);
    }

    /** Runs the migrations; returns the process exit code. */
    static int run(String[] args) {
        SpringApplication application = new SpringApplication(Migrations.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        try {
            ConfigurableApplicationContext context = application.run(args);
            return SpringApplication.exit(context);
        } catch (RuntimeException e) {
            // SpringApplication has already logged the failure.
            return 1;
        }
    }

    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
    static class Migrations {
    }
}
