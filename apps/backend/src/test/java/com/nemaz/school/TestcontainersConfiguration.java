package com.nemaz.school;

import com.nemaz.school.support.TestVapidKeys;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Integration tests run against throwaway PostgreSQL 18, Redis 7.4 and SeaweedFS (S3) containers,
 * the same versions as local dev (infra/docker-compose.yml).
 *
 * <p>
 * The database is used with the two roles of a deployment (U-52): Flyway runs as the container's superuser (the
 * <em>migration</em> role, which owns the schema) and then prepares the <em>runtime</em> login {@value #RUNTIME_USER}
 * (a member of {@code school_runtime}: rows only, no DDL, no TRUNCATE); the application's datasource, and so every
 * {@code JdbcTemplate} a test autowires, connects as that runtime login. What only the owner may do (clean-ups that switch
 * triggers off, DDL, the retention hatch) goes through {@code support.DatabaseAdmin}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	/**
	 * The API's login in the tests (a member of school_runtime, prepared after the migrations from school.database.runtime.* in
	 * application-test.yaml, which must hold the same values). Test-only credentials.
	 */
	public static final String RUNTIME_USER = "school_test_runtime";

	static final String RUNTIME_PASSWORD = "test-runtime-password";

	@Bean
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer("postgres:18");
	}

	/**
	 * The application's datasource: the runtime login. (Connection-details beans rather than properties: the datasource is first
	 * asked for while the web server starts, before dynamic properties are registered.)
	 */
	@Bean
	JdbcConnectionDetails jdbcConnectionDetails(PostgreSQLContainer postgres) {
		return new JdbcConnectionDetails() {

			@Override
			public String getUsername() {
				return RUNTIME_USER;
			}

			@Override
			public String getPassword() {
				return RUNTIME_PASSWORD;
			}

			@Override
			public String getJdbcUrl() {
				return postgres.getJdbcUrl();
			}

		};
	}

	/** Flyway (and support.DatabaseAdmin): the container's superuser, the migration role that owns the schema. */
	@Bean
	FlywayConnectionDetails flywayConnectionDetails(PostgreSQLContainer postgres) {
		return new FlywayConnectionDetails() {

			@Override
			public String getUsername() {
				return postgres.getUsername();
			}

			@Override
			public String getPassword() {
				return postgres.getPassword();
			}

			@Override
			public String getJdbcUrl() {
				return postgres.getJdbcUrl();
			}

		};
	}

	/** Same Redis major version as infra/docker-compose.yml. */
	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);
	}

	/**
	 * SeaweedFS with its S3 gateway, the local stand-in for Cloudflare R2 (same image and
	 * credentials as infra/docker-compose.yml). The bucket is created by the application
	 * (school.storage.create-bucket in application-test.yaml).
	 */
	@Bean
	GenericContainer<?> seaweedContainer() {
		return new GenericContainer<>(DockerImageName.parse("chrislusf/seaweedfs:4.52"))
			.withCommand("server", "-s3", "-s3.config=/etc/seaweedfs/s3.json", "-dir=/data")
			.withCopyFileToContainer(MountableFile.forClasspathResource("seaweedfs-s3.json"), "/etc/seaweedfs/s3.json")
			.withExposedPorts(8333)
			.waitingFor(Wait.forHttp("/").forPort(8333).forStatusCodeMatching((code) -> code > 0 && code < 500));
	}

	@Bean
	DynamicPropertyRegistrar storageProperties(@Qualifier("seaweedContainer") GenericContainer<?> seaweed) {
		return (properties) -> properties.add("school.storage.endpoint",
				() -> "http://" + seaweed.getHost() + ":" + seaweed.getMappedPort(8333));
	}

	@Bean
	DynamicPropertyRegistrar webPushKeys() {
		return (properties) -> {
			properties.add("school.push.webpush.vapid-public-key", () -> TestVapidKeys.PUBLIC);
			properties.add("school.push.webpush.vapid-private-key", () -> TestVapidKeys.PRIVATE);
		};
	}

}
