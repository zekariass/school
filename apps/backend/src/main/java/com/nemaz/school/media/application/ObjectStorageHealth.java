package com.nemaz.school.media.application;

import com.nemaz.school.media.StorageHealth;
import com.nemaz.school.media.domain.ObjectStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/** {@link StorageHealth} by a HEAD request for a key that is never written. */
@Component
class ObjectStorageHealth implements StorageHealth {

	private static final Logger log = LoggerFactory.getLogger(ObjectStorageHealth.class);

	static final String PROBE_KEY = "health/probe-never-written";

	private final ObjectStorage storage;

	ObjectStorageHealth(ObjectStorage storage) {
		this.storage = storage;
	}

	@Override
	public boolean reachable() {
		try {
			this.storage.head(PROBE_KEY);
			return true;
		}
		catch (RuntimeException ex) {
			log.warn("Object storage health check failed: {}", ex.getClass().getName());
			return false;
		}
	}

}
