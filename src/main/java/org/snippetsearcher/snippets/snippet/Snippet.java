package org.snippetsearcher.snippets.snippet;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * Snippet metadata. The source code lives in the bucket, one key per content revision (see {@code
 * SnippetContentStore}). The users it was shared with are a local copy of what the permissions
 * service announces, so reading a snippet never needs another service.
 *
 * <p>Lint and format run asynchronously in the language service. Each request gets a new revision
 * and each result echoes the revision it answers, so a result that arrives late for older content
 * or older rules is discarded.
 *
 * <p>Updates are optimistically locked: a transaction that loaded an older copy fails instead of
 * overwriting what another one committed in the meantime (for example, a late lint result would
 * otherwise undo an edit and its new revision).
 */
@Entity
@Table(name = "snippet")
public class Snippet {

  @Id private UUID id;

  @Column(nullable = false)
  private String name;

  @Column(length = 1000)
  private String description;

  @Column(nullable = false)
  private String language;

  @Column(nullable = false)
  private String version;

  @Column(name = "owner_id", nullable = false, updatable = false)
  private String ownerId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(nullable = false)
  private ComplianceStatus compliance = ComplianceStatus.PENDING;

  @ElementCollection
  @CollectionTable(name = "snippet_lint_violation", joinColumns = @JoinColumn(name = "snippet_id"))
  @OrderColumn(name = "idx")
  private List<LintViolation> lintViolations = new ArrayList<>();

  /**
   * Revision of the current content: where it is in the bucket. 0 is the key used before content
   * had revisions.
   */
  @Column(name = "content_revision", nullable = false)
  private long contentRevision;

  /** Revision of the last lint request; only its result is accepted. */
  @Column(name = "lint_revision", nullable = false)
  private long lintRevision;

  /** Revision of the last format request; only its result is accepted. */
  @Column(name = "format_revision", nullable = false)
  private long formatRevision;

  /** Revision of the last test run request; only its results are accepted (US 16). */
  @Column(name = "test_revision", nullable = false)
  private long testRevision;

  /** Revision of the stored formatted version, if any. */
  @Column(name = "formatted_revision")
  private Long formattedRevision;

  /** Key in the bucket of the stored formatted version, if any. */
  @Column(name = "formatted_key")
  private String formattedKey;

  @ElementCollection
  @CollectionTable(name = "snippet_share", joinColumns = @JoinColumn(name = "snippet_id"))
  @Column(name = "user_id")
  private Set<String> sharedWith = new HashSet<>();

  @Version
  @Column(name = "lock_version", nullable = false)
  private long lockVersion;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected Snippet() {}

  public Snippet(UUID id, String ownerId, SnippetMetadata metadata) {
    this.id = id;
    this.ownerId = ownerId;
    describe(metadata);
  }

  public final void describe(SnippetMetadata metadata) {
    this.name = metadata.name();
    this.description = metadata.description();
    this.language = metadata.language();
    this.version = metadata.version();
  }

  /**
   * New content will be stored: returns the revision whose key it goes to. Call {@link
   * #contentChanged} too.
   */
  public long replaceContent() {
    contentRevision++;
    return contentRevision;
  }

  /** The content, language or version changed: previous lint and format results no longer apply. */
  public void contentChanged() {
    requestLint();
    requestFormat();
  }

  /** Starts a new lint: compliance is pending until the result for the returned revision. */
  public long requestLint() {
    lintRevision++;
    lintViolations.clear();
    compliance = ComplianceStatus.PENDING;
    return lintRevision;
  }

  /** Starts a new format: the formatted version is unavailable until the result arrives. */
  public long requestFormat() {
    formatRevision++;
    return formatRevision;
  }

  /**
   * Starts a new run of the snippet's tests: results of earlier runs no longer apply. Called when
   * the content, language or version changes, and when a test is added, changed or removed.
   */
  public long requestTests() {
    testRevision++;
    return testRevision;
  }

  /** Records a lint result. Returns false, and changes nothing, if it answers an older request. */
  public boolean applyLint(long revision, List<LintViolation> violations) {
    if (revision != lintRevision) {
      return false;
    }
    lintViolations.clear();
    lintViolations.addAll(violations);
    compliance = violations.isEmpty() ? ComplianceStatus.COMPLIANT : ComplianceStatus.NOT_COMPLIANT;
    return true;
  }

  /**
   * Records a format result stored under {@code key}. Returns false, and changes nothing, if it
   * answers an older request.
   */
  public boolean applyFormat(long revision, String key) {
    if (revision != formatRevision) {
      return false;
    }
    formattedRevision = revision;
    formattedKey = key;
    return true;
  }

  public boolean hasFormattedVersion() {
    return formattedKey != null && formattedRevision != null && formattedRevision == formatRevision;
  }

  /** Returns false if the user is the owner or already had access. */
  public boolean shareWith(String userId) {
    return !isOwnedBy(userId) && sharedWith.add(userId);
  }

  public boolean canBeReadBy(String userId) {
    return isOwnedBy(userId) || sharedWith.contains(userId);
  }

  public boolean isOwnedBy(String userId) {
    return ownerId.equals(userId);
  }

  public SnippetMetadata metadata() {
    return new SnippetMetadata(name, description, language, version);
  }

  public long getLockVersion() {
    return lockVersion;
  }

  public UUID getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public String getLanguage() {
    return language;
  }

  public String getVersion() {
    return version;
  }

  public String getOwnerId() {
    return ownerId;
  }

  public ComplianceStatus getCompliance() {
    return compliance;
  }

  public List<LintViolation> getLintViolations() {
    return List.copyOf(lintViolations);
  }

  public long getContentRevision() {
    return contentRevision;
  }

  public long getLintRevision() {
    return lintRevision;
  }

  public long getFormatRevision() {
    return formatRevision;
  }

  public long getTestRevision() {
    return testRevision;
  }

  /** Key in the bucket of the last formatted version stored, or null if there is none. */
  public String getFormattedKey() {
    return formattedKey;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
