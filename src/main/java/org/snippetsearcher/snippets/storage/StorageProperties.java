package org.snippetsearcher.snippets.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param type which {@link ObjectStorage} implementation to activate
 * @param container bucket / container where snippet sources are stored
 */
@ConfigurationProperties("storage")
public record StorageProperties(
    @DefaultValue("in-memory") String type, @DefaultValue("snippets") String container) {}
