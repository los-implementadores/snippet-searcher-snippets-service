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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * Snippet metadata. The source code lives in the bucket under the snippet id (see {@code
 * SnippetContentStore}); collaborators live in the permissions service.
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

  public void recordLint(List<LintViolation> violations) {
    lintViolations.clear();
    lintViolations.addAll(violations);
    compliance = violations.isEmpty() ? ComplianceStatus.COMPLIANT : ComplianceStatus.NOT_COMPLIANT;
  }

  public void markLintPending() {
    lintViolations.clear();
    compliance = ComplianceStatus.PENDING;
  }

  public boolean isOwnedBy(String userId) {
    return ownerId.equals(userId);
  }

  public SnippetMetadata metadata() {
    return new SnippetMetadata(name, description, language, version);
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

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
