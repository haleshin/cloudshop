package io.github.haleshin.cloudshop.files;

import java.time.Instant;

/** A time-limited download link: anyone with the URL can GET the object until {@code expiresAt}. */
public record PresignedLink(String url, Instant expiresAt) {
}
