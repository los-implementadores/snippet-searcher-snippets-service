package org.snippetsearcher.snippets.storage;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Local-only storage used until the bucket adapter exists. Active when {@code storage.type} is
 * {@code in-memory} (the default). Content is lost on restart.
 */
@Component
@ConditionalOnProperty(name = "storage.type", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryObjectStorage implements ObjectStorage {

  private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

  @Override
  public void put(String container, String key, byte[] content) {
    objects.put(address(container, key), Arrays.copyOf(content, content.length));
  }

  @Override
  public Optional<byte[]> get(String container, String key) {
    return Optional.ofNullable(objects.get(address(container, key)))
        .map(content -> Arrays.copyOf(content, content.length));
  }

  @Override
  public void delete(String container, String key) {
    objects.remove(address(container, key));
  }

  private static String address(String container, String key) {
    return container + "/" + key;
  }
}
