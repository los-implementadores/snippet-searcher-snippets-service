package org.snippetsearcher.snippets.permission;

import java.util.Set;
import java.util.UUID;

/** Port to the permissions service, which owns who collaborates on which snippet. */
public interface PermissionClient {

  void grant(UUID snippetId, String userId, Permission permission);

  boolean hasPermission(UUID snippetId, String userId, Permission permission);

  /** Ids of every snippet the user was granted the permission on. */
  Set<UUID> snippetsWith(String userId, Permission permission);

  /** Removes every grant on the snippet. Called when the snippet is deleted. */
  void revokeAll(UUID snippetId);
}
