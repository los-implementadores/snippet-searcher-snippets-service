package org.snippetsearcher.snippets;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.snippetsearcher.snippets.testcase.TestRunLock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** {@link TestRunLock} without Redis, for tests that don't start one. */
@TestConfiguration
public class InMemoryTestRunLock {

  @Bean
  @Primary
  Lock inMemoryTestRunLock() {
    return new Lock();
  }

  /** Users with a run going. */
  public static class Lock implements TestRunLock {

    private final Set<String> running = ConcurrentHashMap.newKeySet();

    @Override
    public Optional<Lease> tryAcquire(String userId) {
      return running.add(userId) ? Optional.of(() -> running.remove(userId)) : Optional.empty();
    }

    public boolean isRunning(String userId) {
      return running.contains(userId);
    }
  }
}
