package com.nemaz.school.media;

/**
 * Whether the object store behind media answers (M13d platform health, docs/Safeguarding_Rules.md S7.5): a metadata request
 * for a key that never exists. True when the store answered (a missing object is an answer), false on any failure. Never says
 * why (no host, bucket or message leaves this module).
 */
public interface StorageHealth {

	boolean reachable();

}
