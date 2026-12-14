package dev.instaclone.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs. Its only HTTP surface is the internal management endpoints. */
@SpringBootApplication(scanBasePackages = "dev.instaclone")
@EnableScheduling
public class WorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(WorkerApplication.class, args);
    }
}
