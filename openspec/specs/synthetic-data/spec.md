# synthetic-data Specification

## Purpose

Provide a deterministic, fast, and safe way to fill a non-production database with a realistically shaped social dataset (users, follow graph, posts, media, likes, comments) so that feed and media performance can be measured and compared across runs.

## Requirements

### Requirement: Deterministic generation
The generator SHALL produce an identical dataset (same IDs, usernames, timestamps, follow edges, posts, media references, likes and comments) whenever it is run with the same seed and parameters against an empty schema of the same version. Generation SHALL NOT depend on the wall clock or on unseeded randomness.

#### Scenario: Same seed gives the same data
- **WHEN** the generator is run twice with seed 42 and the same parameters, each time into a freshly migrated empty database
- **THEN** a row-by-row comparison of every generated table returns no differences

#### Scenario: Different seed gives different data
- **WHEN** the generator is run with seed 42 and then with seed 43 using the same parameters
- **THEN** the follow edges of the two datasets differ while the row counts stay within the configured targets

### Requirement: Configurable dataset size
The generator SHALL accept parameters for the number of users, the target number of posts and the average follows per user, and SHALL default to ~100,000 users, ~1,000,000 posts and an average of ~200 follows per user.

#### Scenario: Default size
- **WHEN** the generator runs with no size parameters
- **THEN** the database contains 100,000 users and between 950,000 and 1,050,000 posts, and the average follows per user is between 180 and 220

#### Scenario: Small size for local use
- **WHEN** the generator runs with 1,000 users and 10,000 posts
- **THEN** the database contains exactly 1,000 users and between 9,500 and 10,500 posts

### Requirement: Power-law follow graph
The generated follow graph SHALL have a heavy-tailed follower distribution: most users have few followers and a small configurable number of celebrity accounts (default 5) each have between 10,000 and 50,000 followers at the default size. The graph SHALL contain no self-follows and no duplicate edges.

#### Scenario: Celebrities exist
- **WHEN** the default dataset is generated
- **THEN** exactly 5 users have between 10,000 and 50,000 followers and the median follower count is below 100

#### Scenario: Graph is valid
- **WHEN** any dataset is generated
- **THEN** no user follows themselves and no follower/followee pair appears more than once

### Requirement: Follow-count sample users
The generator SHALL guarantee at least 100 users in each follow-count bucket of ~50, ~500 and ~2000 follows (within 10%) and SHALL write a manifest listing the seed, parameters, row counts, the users of each bucket and the celebrity accounts.

#### Scenario: Manifest lists bucket users
- **WHEN** the default dataset is generated
- **THEN** the manifest lists at least 100 users per bucket and each listed user's following count in the database is within 10% of the bucket value

### Requirement: Synthetic users can log in
Every synthetic user SHALL be able to log in through the normal login endpoint using its email and a single documented synthetic password supplied to the generator.

#### Scenario: Login as a synthetic user
- **WHEN** a client logs in as any user listed in the manifest with the synthetic password
- **THEN** the login succeeds and returns an access token

### Requirement: Posts reuse an image pool
Each synthetic post SHALL have between 1 and 10 media items in an uploaded, displayable state, and every media item SHALL reference one object from a small pool of real images uploaded once to the target object storage.

#### Scenario: Post images load
- **WHEN** a client fetches any synthetic post and requests its image URLs
- **THEN** every image URL returns a valid image

#### Scenario: Pool uploaded once
- **WHEN** the generator runs twice against the same object storage
- **THEN** the number of pool objects in storage equals the pool size

### Requirement: Realistic activity
The generator SHALL create likes and flat comments on synthetic posts and SHALL spread post, like and comment timestamps over a configurable window (default 90 days) ending at a configurable anchor date, with likes and comments never earlier than their post.

#### Scenario: Activity after the post
- **WHEN** the default dataset is generated
- **THEN** no like or comment has a timestamp earlier than the post it belongs to, and no timestamp is after the anchor date

### Requirement: Consistent counters
After generation, every stored counter (followers, following, post count, like count, comment count) SHALL equal the count of the corresponding rows, and a verify mode SHALL report any mismatch and exit with a non-zero status.

#### Scenario: Counters match rows
- **WHEN** the generator finishes and verify mode runs
- **THEN** verify reports zero mismatches and exits with status 0

#### Scenario: Mismatch detected
- **WHEN** one user's stored follower count is manually changed and verify mode runs
- **THEN** verify reports that user as a mismatch and exits with a non-zero status

### Requirement: Fast bulk loading
The generator SHALL load the default dataset into an empty database in at most 30 minutes on a 4 vCPU / 16 GB machine with SSD storage, and SHALL print per-table row counts and durations.

#### Scenario: Default load time
- **WHEN** the default dataset is loaded on the reference machine
- **THEN** the run completes in at most 30 minutes and prints rows and duration for each table

### Requirement: Production safeguard
The generator SHALL refuse to write when the target is marked as production, when the operator-supplied confirmation does not match the target database host and name, or when the target already contains any non-synthetic user. A refusal SHALL change nothing in the database or object storage.

#### Scenario: Production target refused
- **WHEN** the generator is started with the environment marked as production
- **THEN** it exits with a non-zero status before connecting for writes and nothing is changed

#### Scenario: Real user present
- **WHEN** the target database contains a user that was not created by the generator
- **THEN** the generator exits with a non-zero status naming the reason and nothing is changed

#### Scenario: Confirmation mismatch
- **WHEN** the confirmation value does not match the target host and database name
- **THEN** the generator exits with a non-zero status and nothing is changed

### Requirement: Reset of synthetic data
The generator SHALL offer a reset mode that removes all previously generated synthetic data from a target that holds only synthetic data, so a new dataset can be generated without recreating the database.

#### Scenario: Reset then regenerate
- **WHEN** reset mode runs against a database holding only synthetic data and the generator then runs with the same seed
- **THEN** the resulting dataset is identical to a run into a fresh database
