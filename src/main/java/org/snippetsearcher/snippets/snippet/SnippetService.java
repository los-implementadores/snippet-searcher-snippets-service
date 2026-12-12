package org.snippetsearcher.snippets.snippet;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.snippetsearcher.snippets.events.EventPublisher;
import org.snippetsearcher.snippets.language.InvalidSnippetException;
import org.snippetsearcher.snippets.language.LanguageRegistry;
import org.snippetsearcher.snippets.language.RuleViolation;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.snippetsearcher.snippets.shared.ConflictException;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Snippet lifecycle: create, read, update, delete and download.
 *
 * <p>Validation is the only call to the language service the user waits for: an invalid snippet is
 * never saved. Lint and format happen afterwards, through events.
 *
 * <p>Calls to the language service and reads from the bucket happen outside the database
 * transaction, so a slow or hung service doesn't hold a connection from the pool while it waits
 * (issue #12). Writes to the bucket stay inside, next to the change they belong to. That's why the
 * class isn't {@code @Transactional}: each method opens only the transactions it needs.
 */
@Service
public class SnippetService {

  private static final Set<String> SORTABLE_FIELDS =
      Set.of("name", "language", "version", "compliance", "createdAt", "updatedAt");

  private final SnippetRepository snippets;
  private final SnippetAccessGuard guard;
  private final SnippetContentStore contents;
  private final LanguageRegistry languages;
  private final EventPublisher events;
  private final TransactionTemplate writeTx;
  private final TransactionTemplate readTx;

  public SnippetService(
      SnippetRepository snippets,
      SnippetAccessGuard guard,
      SnippetContentStore contents,
      LanguageRegistry languages,
      EventPublisher events,
      PlatformTransactionManager transactionManager) {
    this.snippets = snippets;
    this.guard = guard;
    this.contents = contents;
    this.languages = languages;
    this.events = events;
    this.writeTx = new TransactionTemplate(transactionManager);
    this.readTx = new TransactionTemplate(transactionManager);
    this.readTx.setReadOnly(true);
  }

  public SnippetDetails create(String userId, SnippetMetadata metadata, String content) {
    SnippetMetadata valid = requireValid(metadata, content);
    return writeTx.execute(
        status -> {
          Snippet snippet = new Snippet(UUID.randomUUID(), userId, valid);
          snippet.contentChanged();
          Snippet saved = snippets.save(snippet);
          contents.save(saved.getId(), content);
          events.publish(SnippetMessages.SNIPPET_SAVED, snippetSaved(saved, content));
          return new SnippetDetails(saved, content);
        });
  }

  public SnippetDetails update(String userId, UUID snippetId, SnippetChanges changes) {
    Snippet current = readTx.execute(status -> guard.requireOwned(snippetId, userId));
    SnippetMetadata metadata = current.metadata().apply(changes);
    String content = changes.content() == null ? contents.load(snippetId) : changes.content();
    if (!changes.affectsAnalysis()) {
      return writeTx.execute(
          status -> {
            Snippet snippet = guard.requireOwned(snippetId, userId);
            snippet.describe(metadata);
            return new SnippetDetails(snippets.save(snippet), content);
          });
    }
    SnippetMetadata valid = requireValid(metadata, content);
    return writeTx.execute(
        status -> {
          Snippet snippet = guard.requireOwned(snippetId, userId);
          snippet.describe(valid);
          snippet.contentChanged();
          Snippet saved = snippets.saveAndFlush(snippet);
          if (changes.content() != null) {
            contents.save(snippetId, content);
          }
          events.publish(SnippetMessages.SNIPPET_SAVED, snippetSaved(saved, content));
          return new SnippetDetails(saved, content);
        });

  }

  public SnippetDetails get(String userId, UUID snippetId) {
    Snippet snippet = readTx.execute(status -> guard.requireReadable(snippetId, userId));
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

  @Transactional
  public void delete(String userId, UUID snippetId) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    snippets.delete(snippet);
    contents.delete(snippetId, snippet.getFormattedKey());
    events.publish(
        SnippetMessages.SNIPPET_DELETED,
        new SnippetMessages.SnippetDeleted(snippetId, snippet.getOwnerId()));
  }

  /**
   * The formatted version is produced asynchronously after every change of content or format rules.
   *
   * @throws ConflictException if it is not ready yet
   */
  public SnippetFile download(String userId, UUID snippetId, boolean formatted) {
    Snippet snippet = readTx.execute(status -> guard.requireReadable(snippetId, userId));
    String content;
    if (!formatted) {
      content = contents.load(snippetId);
    } else if (snippet.hasFormattedVersion()) {
      content = contents.loadFormatted(snippetId, snippet.getFormattedKey());
    } else {
      throw new ConflictException(
          "The formatted version of snippet " + snippetId + " is not ready yet");
    }
    String extension = languages.extensionOf(snippet.getLanguage());
    return new SnippetFile(fileName(snippet.getName(), extension), content);
  }

  private SnippetMessages.SnippetSaved snippetSaved(Snippet snippet, String content) {
    return new SnippetMessages.SnippetSaved(
        snippet.getId(),
        snippet.getOwnerId(),
        snippet.getLanguage(),
        snippet.getVersion(),
        content,
        contents.contentKey(snippet.getId()),
        contents.formattedKey(snippet.getId(), snippet.getFormatRevision()),
        snippet.getLintRevision(),
        snippet.getFormatRevision());
  }

  /**
   * Checks the language is supported and asks its service to parse the snippet, which also rejects
   * a version it does not know. Returns the metadata with the canonical language.
   */
  private SnippetMetadata requireValid(SnippetMetadata metadata, String content) {
    String language = languages.requireSupported(metadata.language());
    List<RuleViolation> violations =
        languages.clientFor(language).validate(content, metadata.version());
    if (!violations.isEmpty()) {
      throw new InvalidSnippetException(violations);
    }
    return metadata.withLanguage(language);
  }

  private static Specification<Snippet> visibleTo(String userId, SnippetRelation relation) {
    Specification<Snippet> owned = SnippetSpecifications.ownedBy(userId);
    Specification<Snippet> shared = SnippetSpecifications.sharedWith(userId);
    return switch (relation) {
      case OWNED -> owned;
      case SHARED -> shared;
      case ALL -> owned.or(shared);
    };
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
