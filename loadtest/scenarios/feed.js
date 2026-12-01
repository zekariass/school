// Feed: guardians read the family and class feeds, open posts, react; teachers post with an Idempotency-Key.
//   k6 run -e FIXTURE=... -e LOADTEST_ALLOW_HOST=localhost -e FORWARD_SECRET=... -e LOADTEST_PROFILE=pilot loadtest/scenarios/feed.js
import { guardTarget, openScenario, RATE, thresholds } from '../lib/env.js';
import { feedPost, feedRead, prepare } from '../lib/flows.js';

guardTarget();

export const options = {
  setupTimeout: '10m',
  scenarios: {
    feed_read: openScenario('read', RATE.feedRead),
    feed_post: openScenario('post', RATE.feedPost),
  },
  thresholds: thresholds(['feed_list', 'feed_read', 'feed_react', 'feed_post']),
};

export function setup() {
  return prepare({ feed: true });
}

export function read(data) {
  feedRead(data);
}

export function post(data) {
  feedPost(data);
}
