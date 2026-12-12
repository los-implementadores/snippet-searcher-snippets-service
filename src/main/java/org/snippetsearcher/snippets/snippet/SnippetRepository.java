package org.snippetsearcher.snippets.snippet;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface SnippetRepository
    extends JpaRepository<Snippet, UUID>, JpaSpecificationExecutor<Snippet> {

  @Query("SELECT s.id FROM Snippet s WHERE s.ownerId = :ownerId AND s.language = :language")
  List<UUID> findIdsByOwnerIdAndLanguage(String ownerId, String language);

  @Query("SELECT s.id FROM Snippet s WHERE s.language = :language")
  List<UUID> findIdsByLanguage(String language);
}
