package com.nemaz.school.classroom.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.nemaz.school.classroom.domain.VideoRoomProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * The video provider adapters configured on this instance, by code. A simulated adapter is refused outside the {@code local} and
 * {@code test} profiles (a third guard beside its bean conditions and {@code DeploymentConfigValidator}).
 */
@Component
public class VideoRoomProviders {

	private static final Logger log = LoggerFactory.getLogger(VideoRoomProviders.class);

	private final Map<String, VideoRoomProvider> byCode = new LinkedHashMap<>();

	VideoRoomProviders(ObjectProvider<VideoRoomProvider> adapters, Environment env) {
		boolean development = env.acceptsProfiles(Profiles.of("local", "test"));
		for (VideoRoomProvider adapter : adapters.orderedStream().toList()) {
			if (adapter.simulated() && !development) {
				log.error("The simulated video provider is refused outside the local and test profiles");
				continue;
			}
			this.byCode.put(adapter.code(), adapter);
		}
	}

	public Optional<VideoRoomProvider> adapter(String code) {
		return Optional.ofNullable((code != null) ? this.byCode.get(code) : null);
	}

	public boolean configured(String code) {
		return code != null && this.byCode.containsKey(code);
	}

}
