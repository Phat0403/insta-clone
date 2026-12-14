package dev.instaclone.datagen;

import dev.instaclone.common.storage.StorageConfig;
import dev.instaclone.common.storage.StorageProperties;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code java -jar datagen-exec.jar <generate|verify|reset> [options]}; run with --help for the options.
 * Wired with imports instead of component scanning, and without stereotype annotations, so the
 * api (which scans {@code dev.instaclone}) ignores these classes when its tests use this module.
 */
// Redis arrives transitively with common's timeline store. This CLI never talks to Valkey.
@EnableAutoConfiguration(excludeName = {
        "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
        "org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration"
})
@Import({StorageConfig.class, DatagenApplication.Cli.class})
public class DatagenApplication {

    public static void main(String[] args) {
        // datagen.yaml, not application.yaml: api tests put this jar on their classpath.
        SpringApplication application = new SpringApplication(DatagenApplication.class);
        application.setDefaultProperties(java.util.Map.of("spring.config.name", "datagen"));
        System.exit(SpringApplication.exit(application.run(args)));
    }

    static class Cli implements ApplicationRunner, ExitCodeGenerator {

        static final String HELP = """
                Synthetic dataset generator. Never run against production: it refuses unless
                --confirm-target names the exact host/database and the database holds no real users.

                Commands:
                  generate   migrate an empty database, upload the image pool, load a dataset
                  verify     check every counter against its rows and the graph/timestamp invariants
                  reset      delete all synthetic rows (pool images stay)

                generate options:
                  --seed=<long>              required; same seed and options give the same data
                  --password=<text>          required; every synthetic user logs in with it
                  --confirm-target=<host/db> required; must equal the JDBC URL's host and database
                  --users=<n>                default 100000
                  --posts=<n>                default 1000000 (target, within about 1%)
                  --avg-follows=<n>          default 200
                  --celebrities=<n>          default 5
                  --window-days=<n>          default 90
                  --anchor=<instant>         default 2026-12-01T00:00:00Z (latest timestamp)
                  --manifest=<path>          default datagen-manifest.json
                  --fast-indexes             drop secondary indexes during the load, rebuild after
                verify options:
                  --anchor=<instant>         default 2026-12-01T00:00:00Z
                reset options:
                  --confirm-target=<host/db> required

                Target and storage (Spring properties, also as environment variables):
                  --spring.datasource.url=jdbc:postgresql://host:port/database
                  --spring.datasource.username=... --spring.datasource.password=...
                  --app.storage.endpoint=... --app.storage.bucket=... (see application.yaml)
                """;

        private final DataSource dataSource;
        private final S3Client s3;
        private final StorageProperties storage;
        private final String jdbcUrl;
        private final String environment;
        private final List<String> forbiddenHosts;
        private int exitCode;

        Cli(DataSource dataSource, S3Client s3, StorageProperties storage,
                @Value("${spring.datasource.url}") String jdbcUrl,
                @Value("${datagen.environment:}") String environment,
                @Value("${datagen.forbidden-hosts:}") List<String> forbiddenHosts) {
            this.dataSource = dataSource;
            this.s3 = s3;
            this.storage = storage;
            this.jdbcUrl = jdbcUrl;
            this.environment = environment;
            this.forbiddenHosts = forbiddenHosts;
        }

        @Override
        public void run(ApplicationArguments args) throws Exception {
            PrintStream out = System.out;
            List<String> commands = args.getNonOptionArgs();
            if (args.containsOption("help") || commands.size() != 1) {
                out.print(HELP);
                exitCode = args.containsOption("help") ? 0 : 2;
                return;
            }
            try {
                Datagen datagen = new Datagen(dataSource, Safeguards.Target.of(jdbcUrl),
                        new Safeguards(environment, forbiddenHosts), s3, storage.bucket(), out);
                Instant anchor = Instant.parse(option(args, "anchor", DatasetParams.DEFAULT_ANCHOR.toString()));
                switch (commands.getFirst()) {
                    case "generate" -> {
                        DatasetParams params = new DatasetParams(Long.parseLong(required(args, "seed")),
                                Integer.parseInt(option(args, "users", "" + DatasetParams.DEFAULT_USERS)),
                                Integer.parseInt(option(args, "posts", "" + DatasetParams.DEFAULT_POSTS)),
                                Integer.parseInt(option(args, "avg-follows", "" + DatasetParams.DEFAULT_AVG_FOLLOWS)),
                                Integer.parseInt(option(args, "celebrities", "" + DatasetParams.DEFAULT_CELEBRITIES)),
                                Integer.parseInt(option(args, "window-days", "" + DatasetParams.DEFAULT_WINDOW_DAYS)),
                                anchor, required(args, "password"));
                        Manifest manifest = datagen.generate(params, required(args, "confirm-target"),
                                args.containsOption("fast-indexes"));
                        Path path = Path.of(option(args, "manifest", "datagen-manifest.json"));
                        Files.writeString(path, JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build()
                                .writeValueAsString(manifest));
                        out.println("manifest    " + path.toAbsolutePath());
                    }
                    case "verify" -> exitCode = datagen.verify(anchor) == 0 ? 0 : 1;
                    case "reset" -> datagen.reset(required(args, "confirm-target"));
                    default -> {
                        out.print(HELP);
                        exitCode = 2;
                    }
                }
            } catch (DatagenException | IllegalArgumentException e) {
                System.err.println("error: " + e.getMessage());
                exitCode = 2;
            }
        }

        @Override
        public int getExitCode() {
            return exitCode;
        }

        private static String option(ApplicationArguments args, String name, String fallback) {
            List<String> values = args.getOptionValues(name);
            return values == null || values.isEmpty() ? fallback : values.getFirst();
        }

        private static String required(ApplicationArguments args, String name) {
            String value = option(args, name, null);
            if (value == null || value.isBlank()) {
                throw new DatagenException("--" + name + " is required (see --help)");
            }
            return value;
        }
    }
}
