package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * {@link TestRunLock} in Redis, shared by every replica: {@code SET test-run:<user> <token> NX PX}.
 * The key expires after {@link TestRunProperties#timeout()}, so a replica that dies mid-run does
 * not lock the user out for good. Releasing deletes the key only if it still holds this lease's
 * token, so an expired lease never frees someone else's run.
 */
@Component
public class RedisTestRunLock implements TestRunLock {

  private static final String PREFIX = "test-run:";

  private static final RedisScript<Long> RELEASE =
      RedisScript.of(
          "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) "
              + "else return 0 end",
          Long.class);

  private final StringRedisTemplate redis;
  private final TestRunProperties properties;

  public RedisTestRunLock(StringRedisTemplate redis, TestRunProperties properties) {
    this.redis = redis;
    this.properties = properties;
  }

  @Override
  public Optional<Lease> tryAcquire(String userId) {
    String key = PREFIX + userId;
    String token = UUID.randomUUID().toString();
    Boolean acquired = redis.opsForValue().setIfAbsent(key, token, properties.timeout());
    if (!Boolean.TRUE.equals(acquired)) {
      return Optional.empty();
    }
    return Optional.of(() -> redis.execute(RELEASE, List.of(key), token));
  }
}
