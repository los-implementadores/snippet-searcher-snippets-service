package org.snippetsearcher.snippets.snippet;

import java.util.UUID;
import org.snippetsearcher.snippets.permission.Permission;
import org.snippetsearcher.snippets.permission.PermissionClient;
import org.snippetsearcher.snippets.shared.ForbiddenOperationException;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.springframework.stereotype.Component;

/**
 * Loads a snippet only if the caller may access it. Owners have full access; everyone else needs a
 * grant from the permissions service. Snippets the caller cannot read are reported as not found so
 * their existence is not leaked.
 */
@Component
public class SnippetAccessGuard {

  private final SnippetRepository snippets;
  private final PermissionClient permissions;

  public SnippetAccessGuard(SnippetRepository snippets, PermissionClient permissions) {
    this.snippets = snippets;
    this.permissions = permissions;
  }

  public Snippet requireReadable(UUID snippetId, String userId) {
    Snippet snippet = snippets.findById(snippetId).orElseThrow(() -> notFound(snippetId));
    if (!snippet.isOwnedBy(userId)
        && !permissions.hasPermission(snippetId, userId, Permission.READ)) {
      throw notFound(snippetId);
    }
    return snippet;
  }

  public Snippet requireOwned(UUID snippetId, String userId) {
    Snippet snippet = requireReadable(snippetId, userId);
    if (!snippet.isOwnedBy(userId)) {
      throw new ForbiddenOperationException("Only the owner can modify snippet " + snippetId);
    }
    return snippet;
  }

  private static ResourceNotFoundException notFound(UUID snippetId) {
    return new ResourceNotFoundException("Snippet " + snippetId + " not found");
  }
}
