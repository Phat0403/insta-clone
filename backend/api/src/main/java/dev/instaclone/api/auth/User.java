package dev.instaclone.api.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

/** An account. Ids are assigned by the application (TSID), so {@link Persistable} tells Spring Data when to insert. */
@Entity
@Table(name = "users")
public class User implements Persistable<Long> {

    @Id
    private Long id;

    @Column(nullable = false, length = 30)
    private String username;

    @Column(nullable = false, length = 254)
    private String email;

    /** Null for accounts created through Google sign-in: they cannot log in with a password. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "display_name", length = 50)
    private String displayName;

    @Column(name = "bio", length = 150)
    private String bio;

    @Column(name = "post_count", nullable = false)
    private int postCount;

    @Column(name = "follower_count", nullable = false)
    private int followerCount;

    @Column(name = "following_count", nullable = false)
    private int followingCount;

    /** Written only by AvatarService (SQL); read here for profile responses. */
    @Column(name = "avatar_media_id", insertable = false, updatable = false)
    private Long avatarMediaId;

    /** Storage key of the avatar image, for its public URL. */
    @org.hibernate.annotations.Formula("(SELECT m.object_key FROM media m WHERE m.id = avatar_media_id)")
    private String avatarObjectKey;

    @Transient
    private boolean isNew;

    protected User() {
    }

    public User(long id, String username, String email, String passwordHash, Instant now) {
        this.id = id;
        this.username = username;
        this.email = email;
        this.passwordHash = passwordHash;
        this.createdAt = now;
        this.updatedAt = now;
        this.isNew = true;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        isNew = false;
    }

    @Override
    public Long getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getUsername() {
        return username;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getBio() {
        return bio;
    }

    public int getPostCount() {
        return postCount;
    }

    public int getFollowerCount() {
        return followerCount;
    }

    public int getFollowingCount() {
        return followingCount;
    }

    public String getAvatarObjectKey() {
        return avatarObjectKey;
    }

    public Long getAvatarMediaId() {
        return avatarMediaId;
    }

    public void changeDisplayName(String displayName, Instant now) {
        this.displayName = displayName;
        this.updatedAt = now;
    }

    public void changeBio(String bio, Instant now) {
        this.bio = bio;
        this.updatedAt = now;
    }

    public void changePasswordHash(String passwordHash, Instant now) {
        this.passwordHash = passwordHash;
        this.updatedAt = now;
    }
}
