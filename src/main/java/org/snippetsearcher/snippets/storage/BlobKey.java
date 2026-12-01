package org.snippetsearcher.snippets.storage;

import jakarta.validation.constraints.NotBlank;

/**
 * Where an object lives in the bucket. Events carry it instead of the code (claim check): the
 * reader fetches the object itself.
 */
public record BlobKey(@NotBlank String container, @NotBlank String key) {}
