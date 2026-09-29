package org.snippetsearcher.snippets.testcase;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/snippets/{snippetId}/tests")
public class SnippetTestCaseController {

  private final SnippetTestCaseService service;

  public SnippetTestCaseController(SnippetTestCaseService service) {
    this.service = service;
  }

  @GetMapping
  public List<TestCaseResponse> list(
      @AuthenticationPrincipal Jwt user, @PathVariable UUID snippetId) {
    return service.list(user.getSubject(), snippetId).stream().map(TestCaseResponse::of).toList();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public TestCaseResponse create(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID snippetId,
      @Valid @RequestBody TestCaseDefinition definition) {
    return TestCaseResponse.of(service.create(user.getSubject(), snippetId, definition));
  }

  @PutMapping("/{testCaseId}")
  public TestCaseResponse update(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID snippetId,
      @PathVariable UUID testCaseId,
      @Valid @RequestBody TestCaseDefinition definition) {
    return TestCaseResponse.of(
        service.update(user.getSubject(), snippetId, testCaseId, definition));
  }

  @DeleteMapping("/{testCaseId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID snippetId,
      @PathVariable UUID testCaseId) {
    service.delete(user.getSubject(), snippetId, testCaseId);
  }
}
