package org.snippetsearcher.snippets.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param type which {@link ObjectStorage} implementation to activate: {@code asset-service} (the
 *     course's asset service) or {@code in-memory} (tests only: content is lost on restart)
 * @param container bucket / container where snippet sources are stored
 * @param assetServiceUrl base url of the asset service
 */
@ConfigurationProperties("storage")
public record StorageProperties(
    @DefaultValue("asset-service") String type,
    @DefaultValue("snippets") String container,
    @DefaultValue("http://localhost:8081") String assetServiceUrl) {}
