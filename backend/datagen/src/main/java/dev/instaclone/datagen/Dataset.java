package dev.instaclone.datagen;

import java.util.Map;

/**
 * The generated dataset in memory, in primary-key order, with every counter already computed.
 * Users are addressed by index (ids grow with the index); posts and comments by their position in
 * time order. Follows are stored compactly: user {@code i} follows
 * {@code followTargets[followOffsets[i] .. followOffsets[i + 1])}, ascending.
 * Likers, media and follow timestamps are drawn while writing, from their own streams.
 */
public final class Dataset {

    final DatasetParams params;
    final String passwordHash;

    final long[] userId;
    final long[] userCreated;
    final String[] username;
    final String[] displayName;
    final String[] bio;
    final int[] followers;
    final int[] following;
    final int[] postCount;
    final int[] celebrities;
    /** Bucket size (50, 500, 2000) to the users pinned to exactly that many follows. */
    final Map<Integer, int[]> buckets;

    final int[] followOffsets;
    final int[] followTargets;

    final long[] postId;
    final int[] postAuthor;
    final long[] postCreated;
    final byte[] postMediaCount;
    final short[] postCaption;
    final int[] postLikes;
    final int[] postComments;
    final long mediaTotal;
    final long likeTotal;

    final long[] commentId;
    final int[] commentPost;
    final int[] commentAuthor;
    final long[] commentCreated;
    final short[] commentText;

    Dataset(DatasetParams params, String passwordHash, long[] userId, long[] userCreated, String[] username,
            String[] displayName,
            String[] bio, int[] followers, int[] following, int[] postCount, int[] celebrities,
            Map<Integer, int[]> buckets, int[] followOffsets, int[] followTargets, long[] postId, int[] postAuthor,
            long[] postCreated, byte[] postMediaCount, short[] postCaption, int[] postLikes, int[] postComments,
            long mediaTotal, long likeTotal, long[] commentId, int[] commentPost, int[] commentAuthor,
            long[] commentCreated, short[] commentText) {
        this.params = params;
        this.passwordHash = passwordHash;
        this.userId = userId;
        this.userCreated = userCreated;
        this.username = username;
        this.displayName = displayName;
        this.bio = bio;
        this.followers = followers;
        this.following = following;
        this.postCount = postCount;
        this.celebrities = celebrities;
        this.buckets = buckets;
        this.followOffsets = followOffsets;
        this.followTargets = followTargets;
        this.postId = postId;
        this.postAuthor = postAuthor;
        this.postCreated = postCreated;
        this.postMediaCount = postMediaCount;
        this.postCaption = postCaption;
        this.postLikes = postLikes;
        this.postComments = postComments;
        this.mediaTotal = mediaTotal;
        this.likeTotal = likeTotal;
        this.commentId = commentId;
        this.commentPost = commentPost;
        this.commentAuthor = commentAuthor;
        this.commentCreated = commentCreated;
        this.commentText = commentText;
    }

    public int userCount() {
        return userId.length;
    }

    public long followCount() {
        return followTargets.length;
    }

    public int postTotal() {
        return postId.length;
    }

    public int commentTotal() {
        return commentId.length;
    }

    /**
     * Username like real ones ({@code first.last<index>}), so prefix search sees a realistic spread;
     * the index keeps it unique. Synthetic users are recognised by their email domain, not their name.
     */
    static String username(String first, String last, int index) {
        return (first + "." + last).toLowerCase(java.util.Locale.ROOT) + index;
    }

    public static String email(String username) {
        return username + "@" + SyntheticText.EMAIL_DOMAIN;
    }
}
