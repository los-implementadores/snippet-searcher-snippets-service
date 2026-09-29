package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SnippetTestCaseRepository extends JpaRepository<SnippetTestCase, UUID> {

  List<SnippetTestCase> findBySnippetIdOrderByName(UUID snippetId);

  Optional<SnippetTestCase> findByIdAndSnippetId(UUID id, UUID snippetId);
}
