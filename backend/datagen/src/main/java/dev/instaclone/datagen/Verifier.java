package dev.instaclone.datagen;

import java.io.PrintStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

/**
 * Checks a dataset: every stored counter equals the count of its rows, and the graph and
 * timestamps are valid. Prints up to 20 offenders per failed check; returns the number of failed checks.
 */
public final class Verifier {

    private record Check(String name, String sql, boolean usesAnchor) {
    }

    private static final List<Check> CHECKS = List.of(
            new Check("users.follower_count", """
                    SELECT u.username, u.follower_count, count(f.follower_id) AS actual
                    FROM users u LEFT JOIN follows f ON f.followee_id = u.id
                    GROUP BY u.id HAVING u.follower_count <> count(f.follower_id)""", false),
            new Check("users.following_count", """
                    SELECT u.username, u.following_count, count(f.followee_id) AS actual
                    FROM users u LEFT JOIN follows f ON f.follower_id = u.id
                    GROUP BY u.id HAVING u.following_count <> count(f.followee_id)""", false),
            new Check("users.post_count", """
                    SELECT u.username, u.post_count, count(p.id) AS actual
                    FROM users u LEFT JOIN posts p ON p.author_id = u.id
                    GROUP BY u.id HAVING u.post_count <> count(p.id)""", false),
            new Check("posts.like_count", """
                    SELECT p.id, p.like_count, count(l.user_id) AS actual
                    FROM posts p LEFT JOIN post_likes l ON l.post_id = p.id
                    GROUP BY p.id HAVING p.like_count <> count(l.user_id)""", false),
            new Check("posts.comment_count", """
                    SELECT p.id, p.comment_count, count(c.id) AS actual
                    FROM posts p LEFT JOIN comments c ON c.post_id = p.id
                    GROUP BY p.id HAVING p.comment_count <> count(c.id)""", false),
            new Check("no self-follows", "SELECT follower_id FROM follows WHERE follower_id = followee_id", false),
            new Check("posts have 1-10 media", """
                    SELECT p.id, count(pm.media_id) FROM posts p LEFT JOIN post_media pm ON pm.post_id = p.id
                    GROUP BY p.id HAVING count(pm.media_id) NOT BETWEEN 1 AND 10""", false),
            new Check("likes after their post", """
                    SELECT l.post_id, l.user_id FROM post_likes l JOIN posts p ON p.id = l.post_id
                    WHERE l.created_at < p.created_at""", false),
            new Check("comments after their post", """
                    SELECT c.id FROM comments c JOIN posts p ON p.id = c.post_id WHERE c.created_at < p.created_at""",
                    false),
            new Check("nothing after the anchor", """
                    SELECT 'post', id FROM posts WHERE created_at > ?
                    UNION ALL SELECT 'like', post_id FROM post_likes WHERE created_at > ?
                    UNION ALL SELECT 'comment', id FROM comments WHERE created_at > ?""", true));

    private final DataSource dataSource;
    private final PrintStream out;

    public Verifier(DataSource dataSource, PrintStream out) {
        this.dataSource = dataSource;
        this.out = out;
    }

    public int verify(Instant anchor) throws SQLException {
        int failed = 0;
        try (Connection connection = dataSource.getConnection()) {
            for (Check check : CHECKS) {
                List<String> offenders = new ArrayList<>();
                long count = 0;
                try (PreparedStatement statement = connection.prepareStatement(check.sql())) {
                    if (check.usesAnchor()) {
                        Timestamp at = Timestamp.from(anchor);
                        for (int i = 1; i <= 3; i++) {
                            statement.setTimestamp(i, at);
                        }
                    }
                    try (ResultSet rows = statement.executeQuery()) {
                        int columns = rows.getMetaData().getColumnCount();
                        while (rows.next()) {
                            if (count++ < 20) {
                                List<String> values = new ArrayList<>();
                                for (int c = 1; c <= columns; c++) {
                                    values.add(rows.getMetaData().getColumnLabel(c) + "=" + rows.getString(c));
                                }
                                offenders.add(String.join(", ", values));
                            }
                        }
                    }
                }
                if (count == 0) {
                    out.printf("ok    %s%n", check.name());
                } else {
                    failed++;
                    out.printf("FAIL  %s: %,d mismatches%n", check.name(), count);
                    offenders.forEach(o -> out.println("      " + o));
                }
            }
        }
        return failed;
    }
}
