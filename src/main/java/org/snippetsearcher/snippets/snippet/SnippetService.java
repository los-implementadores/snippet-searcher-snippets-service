package org.snippetsearcher.snippets.snippet;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.language.InvalidSnippetException;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.LanguageRegistry;
import org.snippetsearcher.snippets.language.RuleViolation;
import org.snippetsearcher.snippets.permission.Permission;
import org.snippetsearcher.snippets.permission.PermissionClient;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Snippet lifecycle: create, read, update, delete, share and download. */
@Service
@Transactional
public class SnippetService {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetService.class);
  private static final Set<String> SORTABLE_FIELDS =
      Set.of("name", "language", "version", "compliance", "createdAt", "updatedAt");

  private final SnippetRepository snippets;
  private final SnippetAccessGuard guard;
  private final SnippetContentStore contents;
  private final LanguageRegistry languages;
  private final PermissionClient permissions;

  public SnippetService(
      SnippetRepository snippets,
      SnippetAccessGuard guard,
      SnippetContentStore contents,
      LanguageRegistry languages,
      PermissionClient permissions) {
    this.snippets = snippets;
    this.guard = guard;
    this.contents = contents;
    this.languages = languages;
    this.permissions = permissions;
  }

  public SnippetDetails create(String userId, SnippetMetadata metadata, String content) {
    SnippetMetadata supported = requireValid(metadata, content);
    Snippet snippet = new Snippet(UUID.randomUUID(), userId, supported);
    lint(snippet, content);
    Snippet saved = snippets.save(snippet);
    contents.save(saved.getId(), content);
    return new SnippetDetails(saved, content);
  }

  public SnippetDetails update(String userId, UUID snippetId, SnippetChanges changes) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    String content = changes.content() == null ? contents.load(snippetId) : changes.content();
    snippet.describe(requireValid(snippet.metadata().apply(changes), content));
    lint(snippet, content);
    Snippet saved = snippets.save(snippet);
    contents.save(snippetId, content);
    return new SnippetDetails(saved, content);
  }

  @Transactional(readOnly = true)
  public SnippetDetails get(String userId, UUID snippetId) {
    Snippet snippet = guard.requireReadable(snippetId, userId);
    return new SnippetDetails(snippet, contents.load(snippetId));
  }

  @Transactional(readOnly = true)
  public Page<Snippet> list(String userId, SnippetFilter filter, Pageable pageable) {
    requireSortable(pageable.getSort());
    Specification<Snippet> query =
        Specification.allOf(
            visibleTo(userId, filter.relation()),
            SnippetSpecifications.nameContains(filter.name()),
            SnippetSpecifications.languageIs(filter.language()),
            SnippetSpecifications.complianceIs(filter.compliance()));
    return snippets.findAll(query, pageable);
  }

  public void delete(String userId, UUID snippetId) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    permissions.revokeAll(snippetId);
    snippets.delete(snippet);
    contents.delete(snippetId);
  }

  public void share(String userId, UUID snippetId, String collaboratorId) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    if (snippet.isOwnedBy(collaboratorId)) {
      throw new BadRequestException("A snippet cannot be shared with its owner");
    }
    permissions.grant(snippetId, collaboratorId, Permission.READ);
  }

  @Transactional(readOnly = true)
  public SnippetFile download(String userId, UUID snippetId, boolean formatted) {
    Snippet snippet = guard.requireReadable(snippetId, userId);
    String content = contents.load(snippetId);
    if (formatted) {
      content =
          languages
              .clientFor(snippet.getLanguage())
              .format(content, snippet.getVersion(), snippet.getOwnerId());
    }
    String extension = languages.extensionOf(snippet.getLanguage());
    return new SnippetFile(fileName(snippet.getName(), extension), content);
  }

  /** Checks language support and parsing; returns the metadata with the canonical language. */
  private SnippetMetadata requireValid(SnippetMetadata metadata, String content) {
    String language = languages.requireSupported(metadata.language(), metadata.version());
    List<RuleViolation> violations =
        languages.clientFor(language).validate(content, metadata.version());
    if (!violations.isEmpty()) {
      throw new InvalidSnippetException(violations);
    }
    return metadata.withLanguage(language);
  }

  /** Lint findings never block a save; if the language service is down the result stays pending. */
  private void lint(Snippet snippet, String content) {
    LanguageClient client = languages.clientFor(snippet.getLanguage());
    try {
      snippet.recordLint(
          client.lint(content, snippet.getVersion(), snippet.getOwnerId()).stream()
              .map(LintViolation::from)
              .toList());
    } catch (DownstreamServiceException e) {
      LOGGER.warn("Lint of snippet {} left pending: {}", snippet.getId(), e.getMessage());
      snippet.markLintPending();
    }
  }

  private Specification<Snippet> visibleTo(String userId, SnippetRelation relation) {
    Specification<Snippet> owned = SnippetSpecifications.ownedBy(userId);
    if (relation == SnippetRelation.OWNED) {
      return owned;
    }
    Specification<Snippet> shared =
        SnippetSpecifications.idIn(permissions.snippetsWith(userId, Permission.READ))
            .and(SnippetSpecifications.notOwnedBy(userId));
    return relation == SnippetRelation.SHARED ? shared : owned.or(shared);
  }

  private static void requireSortable(Sort sort) {
    for (Sort.Order order : sort) {
      if (!SORTABLE_FIELDS.contains(order.getProperty())) {
        throw new BadRequestException(
            "Cannot sort by '" + order.getProperty() + "'. Sortable fields: " + SORTABLE_FIELDS);
      }
    }
  }

  private static String fileName(String snippetName, String extension) {
    String base = snippetName.replaceAll("[^A-Za-z0-9._-]+", "_");
    return extension == null || extension.isBlank() ? base : base + "." + extension;
  }
}
