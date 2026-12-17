-- U-26: a portfolio item shared to the class story (feed). A shared post is an ordinary class post (the author is the
-- teacher who shared it, its photos are feed-owned copies of the item's photos) that remembers where it came from. The source
-- is not a foreign key: portfolio_items belongs to another module, which tells the feed to withdraw the post when the item is
-- archived, deleted, hidden by a moderation case or narrower than the class.
alter table posts add column shared_from_type text, add column shared_from_id uuid;
alter table posts add constraint ck_posts_shared_from
  check ((shared_from_type is null) = (shared_from_id is null) and (shared_from_type is null or shared_from_type = 'PORTFOLIO_ITEM'));
-- a shared post is a class post made by a teacher, never a contribution
alter table posts add constraint ck_posts_shared_class check (shared_from_id is null or (scope_type = 'CLASS' and not is_contribution));
-- one live post per shared item (a withdrawn post is soft-deleted and frees the item to be shared again)
create unique index uq_posts_shared_from on posts (shared_from_type, shared_from_id)
  where shared_from_id is not null and deleted_at is null;
