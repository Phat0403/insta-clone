package dev.instaclone.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(scanBasePackages = "dev.instaclone")
@ConfigurationPropertiesScan("dev.instaclone")
public class ApiApplication {

    public static void main(String[] args) {
        if (MigrateMode.requested(args)) {
            System.exit(MigrateMode.run(args));
        }
        SpringApplication.run(ApiApplication.class, args);
    }
}
