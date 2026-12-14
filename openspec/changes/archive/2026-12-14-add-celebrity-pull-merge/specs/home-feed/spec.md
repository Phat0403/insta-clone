# Spec Delta

## ADDED Requirements

### Requirement: High-follower author posts delivered at read time
Posts by authors whose follower count is at or above the celebrity threshold SHALL appear in their followers' home feeds on the first feed read after publication, without per-follower delivery work proportional to the follower count.

#### Scenario: Follower sees a celebrity post on next read
- **WHEN** user C has at least the threshold number of followers, user B follows user C, and user C publishes a post
- **THEN** user B's next home feed read includes that post in newest-first position

#### Scenario: Publishing cost independent of follower count
- **WHEN** an author with 50,000 followers publishes a post
- **THEN** the system records zero per-follower feed deliveries for that post in its fan-out metrics

### Requirement: Configurable celebrity threshold
The follower-count threshold that selects read-time delivery SHALL default to 10,000 and SHALL be configurable per deployment without code changes.

#### Scenario: Default threshold
- **WHEN** the system runs with no threshold configured and an author has 9,999 followers
- **THEN** that author's new posts are delivered to followers through per-follower delivery

#### Scenario: Lowered threshold
- **WHEN** the threshold is configured to 100 and an author with 150 followers publishes after the next reclassification
- **THEN** that author's post is delivered at read time and its fan-out metrics record zero per-follower deliveries

### Requirement: Threshold crossing preserves feeds
When an author's classification changes because their follower count crossed the threshold, every follower's home feed SHALL keep containing each of the author's published posts exactly once, and the new delivery mode SHALL apply within 10 minutes of the crossing.

#### Scenario: Author crosses upward
- **WHEN** an author's follower count rises from below to above the threshold and the author then publishes a new post
- **THEN** followers' feeds contain the author's earlier posts and the new post, each exactly once, in newest-first order

#### Scenario: Author crosses downward
- **WHEN** a high-follower author's follower count falls below 90% of the threshold
- **THEN** within 10 minutes plus the 30-second freshness bound, followers' feeds still contain the author's 20 most recent posts exactly once, and later posts are delivered by per-follower delivery

#### Scenario: No flapping near the threshold
- **WHEN** an author's follower count oscillates between 9,950 and 10,050 with the default threshold
- **THEN** the author's delivery mode changes at most once

### Requirement: Merged feed ordering
A home feed page that combines per-follower delivered posts with read-time delivered posts SHALL be ordered newest first by post creation time, with ties broken by post id, as one sequence regardless of delivery mode.

#### Scenario: Interleaved sources
- **WHEN** user B follows a high-follower author C and a regular author A who published alternately over time
- **THEN** user B's feed lists posts by A and C interleaved strictly newest first

### Requirement: Cursor correctness across merged sources
Paging through a merged home feed with the returned cursors SHALL return every eligible post exactly once with no gaps, including when new posts are published between page requests.

#### Scenario: Full traversal without gaps or duplicates
- **WHEN** a user following both regular and high-follower authors pages through the entire feed with page size 20
- **THEN** the concatenated pages equal the full newest-first list of eligible posts, each exactly once

#### Scenario: New posts during paging
- **WHEN** a followed high-follower author creates and publishes a new post after the user has fetched page 1 and before page 2
- **THEN** page 2 continues strictly after the last item of page 1 and the new post is not inserted into later pages

### Requirement: Following a high-follower author shows recent posts immediately
After a user follows an author at or above the threshold, the user's next home feed read SHALL include that author's recent posts.

#### Scenario: Follow a celebrity
- **WHEN** user B follows high-follower author C, who has 5 published posts newer than everything in B's feed
- **THEN** B's next home feed read shows C's 5 posts at the top
