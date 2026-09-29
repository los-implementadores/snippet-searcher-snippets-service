package org.snippetsearcher.snippets.storage;

import java.util.Optional;

/**
 * Generic bucket port. The service only depends on this interface; the real bucket implementation
 * is plugged in through an adapter that implements it (see README, "Bucket adapter").
 *
 * <p>Objects are addressed by a container (bucket / folder) and a key inside it. Implementations
 * must overwrite an existing object on {@link #put} and must treat {@link #delete} of a missing
 * object as a no-op.
 */
public interface ObjectStorage {

  void put(String container, String key, byte[] content);

  Optional<byte[]> get(String container, String key);

  void delete(String container, String key);
}
