package org.snippetsearcher.snippets.testcase;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A test of a snippet: inputs are consumed in order by the snippet's input reads and the expected
 * outputs are compared, in order, with what the snippet prints. A test whose expectations do not
 * hold is still a valid test.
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
