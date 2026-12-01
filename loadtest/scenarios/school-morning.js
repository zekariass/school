// "School morning": everything that happens between 07:30 and 08:30 at once, at the same rates as the single-path scenarios plus a
// sign-in burst (three times the steady sign-in rate: teachers, guardians and students all arrive together). The question this
// run answers is whether the paths hurt each other (connection pool, Redis, notification fan-out after the announcement), which
// the isolated scenarios cannot show.
import { guardTarget, openScenario, RATE, thresholds } from '../lib/env.js';
import * as flow from '../lib/flows.js';

guardTarget();

export const options = {
  setupTimeout: '15m',
  scenarios: {
    sign_in: openScenario('signInBurst', RATE.signIn * 3),
    student_sign_in: openScenario('studentSignInBurst', RATE.studentSignIn * 3),
    roll: openScenario('rollFlow', RATE.roll),
    sync: openScenario('syncFlow', RATE.sync),
    feed_read: openScenario('feedReadFlow', RATE.feedRead),
    feed_post: openScenario('feedPostFlow', RATE.feedPost),
    inbox: openScenario('inboxFlow', RATE.inbox),
    msg_read: openScenario('msgReadFlow', RATE.msgRead),
    msg_send: openScenario('msgSendFlow', RATE.msgSend),
  },
  thresholds: thresholds(['signin', 'me', 'feed_list', 'feed_read', 'feed_react', 'feed_post', 'msg_list', 'msg_read', 'msg_send', 'roll_read', 'roll_write', 'sync_batch', 'inbox']),
};

export function setup() {
  return flow.prepare({ feed: true, messaging: true, inbox: true, codes: true });
}

export function signInBurst() {
  flow.signIn();
}
export function studentSignInBurst(data) {
  flow.studentSignIn(data);
}
export function rollFlow() {
  flow.attendanceRoll();
}
export function syncFlow() {
  flow.syncBatch();
}
export function feedReadFlow(data) {
  flow.feedRead(data);
}
export function feedPostFlow(data) {
  flow.feedPost(data);
}
export function inboxFlow(data) {
  flow.inbox(data);
}
export function msgReadFlow(data) {
  flow.messagingRead(data);
}
export function msgSendFlow(data) {
  flow.messagingSend(data);
}
