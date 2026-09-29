package org.snippetsearcher.snippets.snippet;

import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Snippet endpoints. The caller is identified by the {@code sub} claim of the bearer token. Create
 * and update accept either JSON (embedded editor) or a multipart form with a {@code file} part.
 */
@RestController
@RequestMapping("/snippets")
public class SnippetController {

  private final SnippetService service;

  public SnippetController(SnippetService service) {
    this.service = service;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public SnippetResponses.Detail create(
      @AuthenticationPrincipal Jwt user, @Valid @RequestBody SnippetRequests.Create request) {
    return SnippetResponses.Detail.of(
        service.create(user.getSubject(), request.metadata(), request.content()));
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public SnippetResponses.Detail upload(
      @AuthenticationPrincipal Jwt user, @Valid @ModelAttribute SnippetRequests.Upload request) {
    return SnippetResponses.Detail.of(
        service.create(user.getSubject(), request.metadata(), read(request.file())));
  }

  @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
  public SnippetResponses.Detail update(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID id,
      @Valid @RequestBody SnippetRequests.Update request) {
    return SnippetResponses.Detail.of(service.update(user.getSubject(), id, request.changes()));
  }

  @PutMapping(path = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public SnippetResponses.Detail uploadUpdate(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID id,
      @Valid @ModelAttribute SnippetRequests.UploadUpdate request) {
    String content = request.file() == null ? null : read(request.file());
    SnippetChanges changes =
        new SnippetChanges(
            request.name(), request.description(), request.language(), request.version(), content);
    return SnippetResponses.Detail.of(service.update(user.getSubject(), id, changes));
  }

  @GetMapping
  public Page<SnippetResponses.Summary> list(
      @AuthenticationPrincipal Jwt user,
      @RequestParam(required = false) SnippetRelation relation,
      @RequestParam(required = false) String name,
      @RequestParam(required = false) String language,
      @RequestParam(required = false) ComplianceStatus compliance,
      @PageableDefault(sort = "name") Pageable pageable) {
    SnippetFilter filter = new SnippetFilter(relation, name, language, compliance);
    return service.list(user.getSubject(), filter, pageable).map(SnippetResponses.Summary::of);
  }

  @GetMapping("/{id}")
  public SnippetResponses.Detail get(@AuthenticationPrincipal Jwt user, @PathVariable UUID id) {
    return SnippetResponses.Detail.of(service.get(user.getSubject(), id));
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@AuthenticationPrincipal Jwt user, @PathVariable UUID id) {
    service.delete(user.getSubject(), id);
  }

  @PostMapping("/{id}/shares")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void share(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID id,
      @Valid @RequestBody SnippetRequests.Share request) {
    service.share(user.getSubject(), id, request.userId());
  }

  @GetMapping("/{id}/download")
  public ResponseEntity<String> download(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID id,
      @RequestParam(defaultValue = "false") boolean formatted) {
    SnippetFile file = service.download(user.getSubject(), id, formatted);
    return ResponseEntity.ok()
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(file.fileName()).build().toString())
        .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
        .body(file.content());
  }

  private static String read(MultipartFile file) {
    if (file.isEmpty()) {
      throw new BadRequestException("The uploaded file is empty");
    }
    try {
      return new String(file.getBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the uploaded file", e);
    }
  }
}
