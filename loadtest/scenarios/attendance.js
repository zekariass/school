// Attendance: many teachers read and save rolls online, and send their queued rolls through the offline sync endpoint
// (POST /api/v1/sync, SYNC_OPS operations per request, one clientOperationId each; one batch in five is replayed whole).
import { guardTarget, openScenario, RATE, thresholds } from '../lib/env.js';
import { attendanceRoll, syncBatch } from '../lib/flows.js';

guardTarget();

export const options = {
  scenarios: {
    roll: openScenario('roll', RATE.roll),
    sync: openScenario('sync', RATE.sync),
  },
  thresholds: thresholds(['roll_read', 'roll_write', 'sync_batch']),
};

export function roll() {
  attendanceRoll();
}

export function sync() {
  syncBatch();
}
