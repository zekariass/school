# Feed module (`com.nemaz.school.feed`, M8 and U-26)

Class Story, School Story and the feed: posts and stories of a class or the school, contributions, comments, reactions, translation. The rules are in
`package-info.java` and `CLAUDE.md` (Feed). This note records what other modules may rely on.

## The door for other modules: `ClassStoryShares` (U-26)

Another module that wants something published to a class story (today: a portfolio item, `portfolio.PortfolioStoryShares`) calls the port
`feed.ClassStoryShares`; it never writes feed tables and never reads them. The port:

- `mayPost(user, school, class)`: the feed is on, the class is not archived, the user posts to the class (`FeedAccess.canPostToClass`).
- `share(user, request)`: authorizes the poster, runs the **consent gate before anything is copied** (`ConsentWithholding.check`: every given child needs
  MEDIA_PUBLICATION GRANTED; with no child the sharer's confirmation), copies the images with `MediaService.copyImage` (feed-owned files: purpose POST,
  the class's context, owned by the sharer), makes an ACHIEVEMENT post with the children tagged and publishes it through the ordinary `PostService`
  (gate again, confirmation stored and audited, `PostPublished`, families notified). `posts.shared_from_type/id` remember the source.
- `sharesOf` / `liveShares`: the live (not deleted) posts of given sources.
- `withdraw(type, ids, reason)`: deletes the live post and discards its copies (kept while a moderation case holds the post), audited as
  `feed.post.withdraw`. The source module calls it **in the transaction in which the source stops being shareable**.

Rules a change must keep: a shared post is read like every post (the one visibility predicate, the live consent withholding over its tagged children); its
**pictures and tagged children cannot be edited** (`PostService.requireSharedSetUnchanged`, 409 `feed.shared_post_locked`, because the consent decision
belongs to the source); there is one live post per source (unique index `uq_posts_shared_from`, advisory lock); a new kind of source needs its type in the
`posts` check constraint and in `ClassStoryShares`, and its own module's withdrawal paths. The feed depends on no source module (the dependency points
from the source to the feed).
