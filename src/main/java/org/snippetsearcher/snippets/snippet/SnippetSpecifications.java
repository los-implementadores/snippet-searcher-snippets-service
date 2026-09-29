package org.snippetsearcher.snippets.snippet;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;

/** Query fragments for listing snippets. A null filter value matches everything. */
final class SnippetSpecifications {

  private SnippetSpecifications() {}

  static Specification<Snippet> ownedBy(String userId) {
    return (root, query, cb) -> cb.equal(root.get("ownerId"), userId);
  }

  static Specification<Snippet> notOwnedBy(String userId) {
    return (root, query, cb) -> cb.notEqual(root.get("ownerId"), userId);
  }

  static Specification<Snippet> idIn(Set<UUID> ids) {
    return (root, query, cb) -> ids.isEmpty() ? cb.disjunction() : root.get("id").in(ids);
  }

  static Specification<Snippet> nameContains(String name) {
    return (root, query, cb) ->
        isBlank(name)
            ? null
            : cb.like(cb.lower(root.get("name")), "%" + name.toLowerCase(Locale.ROOT) + "%");
  }

  static Specification<Snippet> languageIs(String language) {
    return (root, query, cb) ->
        isBlank(language)
            ? null
            : cb.equal(root.get("language"), language.trim().toLowerCase(Locale.ROOT));
  }

  static Specification<Snippet> complianceIs(ComplianceStatus compliance) {
    return (root, query, cb) ->
        compliance == null ? null : cb.equal(root.get("compliance"), compliance);
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
