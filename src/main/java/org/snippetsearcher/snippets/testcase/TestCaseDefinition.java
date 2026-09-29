package org.snippetsearcher.snippets.testcase;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request body to create or replace a test case. */
public record TestCaseDefinition(
    @NotBlank @Size(max = 255) String name,
    @NotNull List<@NotNull String> inputs,
    @NotNull List<@NotNull String> expectedOutputs) {}
