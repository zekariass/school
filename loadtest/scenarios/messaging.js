// Messaging: guardians list and read their conversation with the class teacher and send messages with a clientMessageId.
import { guardTarget, openScenario, RATE, thresholds } from '../lib/env.js';
import { messagingRead, messagingSend, prepare } from '../lib/flows.js';

guardTarget();

export const options = {
  setupTimeout: '10m',
  scenarios: {
    msg_read: openScenario('read', RATE.msgRead),
    msg_send: openScenario('send', RATE.msgSend),
  },
  thresholds: thresholds(['msg_list', 'msg_read', 'msg_send']),
};

export function setup() {
  return prepare({ messaging: true });
}

export function read(data) {
  messagingRead(data);
}

export function send(data) {
  messagingSend(data);
}
