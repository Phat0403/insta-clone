package dev.instaclone.datagen;

import java.net.URI;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;

/**
 * Checks that must pass before the generator writes anything, in this order: the environment is
 * not production and the host is not a known production host (before connecting), the operator
 * named this exact host and database, and the database holds no real (non-synthetic) users.
 * {@code generate} additionally refuses a database that already has users.
 */
public final class Safeguards {

    /** Where the target is: {@code host/database} from the JDBC URL. */
    public record Target(String host, String database) {

        public static Target of(String jdbcUrl) {
            if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
                throw new DatagenException("Only jdbc:postgresql://host[:port]/database URLs are supported");
            }
            URI uri = URI.create(jdbcUrl.substring("jdbc:".length()));
            String database = uri.getPath() == null ? "" : uri.getPath().replaceFirst("^/", "");
            return new Target(uri.getHost().toLowerCase(Locale.ROOT), database);
        }

        @Override
        public String toString() {
            return host + "/" + database;
        }
    }

    private final String environment;
    private final List<String> forbiddenHosts;

    public Safeguards(String environment, List<String> forbiddenHosts) {
        this.environment = environment;
        this.forbiddenHosts = forbiddenHosts.stream().map(h -> h.toLowerCase(Locale.ROOT)).toList();
    }

    /** Checks 1 and 2: no connection is opened before these pass. */
    public void beforeConnecting(Target target, String confirmTarget) {
        if ("production".equalsIgnoreCase(environment)) {
            throw new DatagenException("Refusing to run: APP_ENV is production");
        }
        if (forbiddenHosts.contains(target.host())) {
            throw new DatagenException("Refusing to run: " + target.host() + " is a production host");
        }
        if (!target.toString().equals(confirmTarget)) {
            throw new DatagenException("Refusing to run: --confirm-target must be exactly '" + target
                    + "' (got '" + confirmTarget + "')");
        }
    }

    /** Check 3 (and 4 for generate): needs the schema, so it runs after migrations. */
    public void onConnection(Connection connection, boolean mustBeEmpty) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            try (ResultSet real = statement.executeQuery("SELECT username FROM users WHERE email NOT LIKE '%@"
                    + SyntheticText.EMAIL_DOMAIN + "' LIMIT 1")) {
                if (real.next()) {
                    throw new DatagenException("Refusing to run: the database has a real user ('" + real.getString(1)
                            + "'); the generator only touches databases that hold synthetic data");
                }
            }
            if (mustBeEmpty) {
                try (ResultSet any = statement.executeQuery("SELECT count(*) FROM users")) {
                    any.next();
                    if (any.getLong(1) > 0) {
                        throw new DatagenException("Refusing to generate: the database already has " + any.getLong(1)
                                + " synthetic users; run 'reset' first");
                    }
                }
            }
        }
    }
}
