package org.snippetsearcher.snippets.testcase;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** One test run at a time per user, against a real Redis. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
class RedisTestRunLockTest {

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private LettuceConnectionFactory connections;
  private StringRedisTemplate redis;
  private String user;

  @BeforeEach
  void connect() {
    connections =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
    connections.afterPropertiesSet();
    connections.start();
    redis = new StringRedisTemplate(connections);
    user = "auth0|" + UUID.randomUUID();
  }

  @AfterEach
  void disconnect() {
    connections.destroy();
  }

  @Test
  void aUserRunsOneTestAtATime() {
    RedisTestRunLock lock = lockFor(Duration.ofSeconds(30));

    TestRunLock.Lease first = lock.tryAcquire(user).orElseThrow();

    assertThat(lock.tryAcquire(user)).isEmpty();
    assertThat(lock.tryAcquire(user + "-other")).isPresent();
    first.release();
    assertThat(lock.tryAcquire(user)).isPresent();
  }

  @Test
  void expiresIfNobodyReleasesIt() throws InterruptedException {
    RedisTestRunLock lock = lockFor(Duration.ofMillis(200));
    lock.tryAcquire(user).orElseThrow();

    Thread.sleep(400);

    assertThat(lock.tryAcquire(user)).isPresent();
  }

  @Test
  void anExpiredLeaseDoesNotFreeTheNextRun() throws InterruptedException {
    RedisTestRunLock lock = lockFor(Duration.ofMillis(200));
    TestRunLock.Lease expired = lock.tryAcquire(user).orElseThrow();
    Thread.sleep(400);
    TestRunLock.Lease current = lock.tryAcquire(user).orElseThrow();

    expired.release();

    assertThat(lock.tryAcquire(user)).isEmpty();
    current.release();
  }

  private RedisTestRunLock lockFor(Duration timeout) {
    return new RedisTestRunLock(redis, new TestRunProperties(timeout));
  }
}
