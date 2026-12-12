package org.snippetsearcher.snippets.testcase;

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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A test of a snippet: inputs are consumed in order by the snippet's input reads and the expected
 * outputs are compared, in order, with what the snippet prints. A test whose expectations do not
 * hold is still a valid test.
 *
 * <p>The tests run automatically in the language service after every change (US 16). The last
 * result is kept with the test revision it answers: it only counts while that revision is the
 * snippet's current one.
 */
@Entity
@Table(name = "snippet_test_case")
public class SnippetTestCase {

  @Id private UUID id;

  @Column(name = "snippet_id", nullable = false, updatable = false)
  private UUID snippetId;

  @Column(nullable = false)
  private String name;

  @ElementCollection
  @CollectionTable(
      name = "snippet_test_case_input",
      joinColumns = @JoinColumn(name = "test_case_id"))
  @OrderColumn(name = "idx")
  @Column(name = "item", nullable = false, length = 4000)
  private List<String> inputs = new ArrayList<>();

  @ElementCollection
  @CollectionTable(
      name = "snippet_test_case_output",
      joinColumns = @JoinColumn(name = "test_case_id"))
  @OrderColumn(name = "idx")
  @Column(name = "item", nullable = false, length = 4000)
  private List<String> expectedOutputs = new ArrayList<>();

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "result")
  private TestStatus result;

  /** Test revision of the snippet that {@link #result} answers. */
  @Column(name = "result_revision")
  private Long resultRevision;

  @Column(name = "result_error", length = 1000)
  private String resultError;

  @ElementCollection
  @CollectionTable(
      name = "snippet_test_case_actual_output",
      joinColumns = @JoinColumn(name = "test_case_id"))
  @OrderColumn(name = "idx")
  @Column(name = "item", nullable = false, length = 4000)
  private List<String> actualOutputs = new ArrayList<>();

  protected SnippetTestCase() {}

  public SnippetTestCase(UUID id, UUID snippetId, TestCaseDefinition definition) {
    this.id = id;
    this.snippetId = snippetId;
    redefine(definition);
  }

  public final void redefine(TestCaseDefinition definition) {
    this.name = definition.name();
    this.inputs.clear();
    this.inputs.addAll(definition.inputs());
    this.expectedOutputs.clear();
    this.expectedOutputs.addAll(definition.expectedOutputs());
  }

  /** Keeps the result of running the test for the given test revision of its snippet. */
  public void recordResult(long revision, TestStatus status, List<String> outputs, String error) {
    this.resultRevision = revision;
    this.result = status;
    this.resultError = truncate(error, 1000);
    this.actualOutputs.clear();
    outputs.stream().map(output -> truncate(output, 4000)).forEach(this.actualOutputs::add);
  }

  /** The last result if it answers {@code currentRevision}; otherwise the test is pending. */
  public TestStatus statusAt(long currentRevision) {
    return isCurrent(currentRevision) ? result : TestStatus.PENDING;
  }

  /** What the snippet printed in the run of {@code currentRevision}, empty while pending. */
  public List<String> actualOutputsAt(long currentRevision) {
    return isCurrent(currentRevision) ? List.copyOf(actualOutputs) : List.of();
  }

  /** Why the run of {@code currentRevision} failed, or null. */
  public String errorAt(long currentRevision) {
    return isCurrent(currentRevision) ? resultError : null;
  }

  private boolean isCurrent(long currentRevision) {
    return result != null && resultRevision != null && resultRevision == currentRevision;
  }

  private static String truncate(String text, int max) {
    return text == null || text.length() <= max ? text : text.substring(0, max);
  }

  public UUID getId() {
    return id;
  }

  public UUID getSnippetId() {
    return snippetId;
  }

  public String getName() {
    return name;
  }

  public List<String> getInputs() {
    return List.copyOf(inputs);
  }

  public List<String> getExpectedOutputs() {
    return List.copyOf(expectedOutputs);
  }
}
