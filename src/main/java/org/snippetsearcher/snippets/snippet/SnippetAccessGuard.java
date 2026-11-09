package org.snippetsearcher.snippets.snippet;

import java.util.UUID;
import org.snippetsearcher.snippets.shared.ForbiddenOperationException;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.springframework.stereotype.Component;

/**
 * Loads a snippet only if the caller may access it. Owners have full access; users it was shared
 * with can read it. Snippets the caller cannot read are reported as not found so their existence is
 * not leaked.
 */
@Component
public class SnippetAccessGuard {

  private final SnippetRepository snippets;

  public SnippetAccessGuard(SnippetRepository snippets) {
    this.snippets = snippets;
  }

  public Snippet requireReadable(UUID snippetId, String userId) {
    Snippet snippet = snippets.findById(snippetId).orElseThrow(() -> notFound(snippetId));
    if (!snippet.canBeReadBy(userId)) {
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
