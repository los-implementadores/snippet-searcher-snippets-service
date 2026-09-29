package org.snippetsearcher.snippets.snippet;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

/** Request bodies accepted by {@link SnippetController}. */
public final class SnippetRequests {

  private SnippetRequests() {}

  /** Snippet written in the embedded editor. */
  public record Create(
      @NotBlank @Size(max = 255) String name,
      @Size(max = 1000) String description,
      @NotBlank String language,
      @NotBlank String version,
      @NotBlank String content) {

    SnippetMetadata metadata() {
      return new SnippetMetadata(name, description, language, version);
    }
  }

  /** Snippet uploaded as a file (multipart form). */
  public record Upload(
      @NotBlank @Size(max = 255) String name,
      @Size(max = 1000) String description,
      @NotBlank String language,
      @NotBlank String version,
      @NotNull MultipartFile file) {

    SnippetMetadata metadata() {
      return new SnippetMetadata(name, description, language, version);
    }
  }

  /** Editor update; only the fields sent are changed. */
  public record Update(
      @Size(min = 1, max = 255) String name,
      @Size(max = 1000) String description,
      @Size(min = 1) String language,
      @Size(min = 1) String version,
      @Size(min = 1) String content) {

    SnippetChanges changes() {
      return new SnippetChanges(name, description, language, version, content);
    }
  }

  /** File update (multipart form); only the fields sent are changed. */
  public record UploadUpdate(
      @Size(min = 1, max = 255) String name,
      @Size(max = 1000) String description,
      @Size(min = 1) String language,
      @Size(min = 1) String version,
      MultipartFile file) {}

  public record Share(@NotBlank String userId) {}
}
