package org.snippetsearcher.snippets.permission;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param url base url of the permissions service
 */
@ConfigurationProperties("permissions")
public record PermissionProperties(String url) {}
