package dev.instaclone.datagen.core;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

/**
 * One Argon2id hash shared by every synthetic user (hashing 100,000 times would take hours).
 * The salt comes from the seed so the dataset stays byte-for-byte reproducible; the output uses
 * the PHC format that Spring Security's {@code Argon2PasswordEncoder} verifies, with the api's
 * cost parameters (19 MiB, 2 iterations, 1 lane; 16-byte salt, 32-byte hash).
 */
public final class PasswordHashes {

    public static final int MEMORY_KIB = 19_456;
    public static final int ITERATIONS = 2;
    public static final int PARALLELISM = 1;
    private static final int HASH_LENGTH = 32;

    private PasswordHashes() {
    }

    public static String argon2id(String password, byte[] salt) {
        Argon2Parameters parameters = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(MEMORY_KIB)
                .withIterations(ITERATIONS)
                .withParallelism(PARALLELISM)
                .build();
        Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(parameters);
        byte[] hash = new byte[HASH_LENGTH];
        generator.generateBytes(password.getBytes(StandardCharsets.UTF_8), hash);
        Base64.Encoder base64 = Base64.getEncoder().withoutPadding();
        return "$argon2id$v=19$m=%d,t=%d,p=%d$%s$%s".formatted(MEMORY_KIB, ITERATIONS, PARALLELISM,
                base64.encodeToString(salt), base64.encodeToString(hash));
    }
}
