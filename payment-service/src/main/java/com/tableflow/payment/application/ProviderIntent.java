package com.tableflow.payment.application;

import java.util.Objects;

/**
 * A charge prepared at the processor.
 *
 * @param id the processor's reference, by which its notifications name the charge
 * @param clientSecret lets the paying device, and only it, confirm the charge; never logged
 */
public record ProviderIntent(String id, String clientSecret) {

  public ProviderIntent {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(clientSecret, "clientSecret");
  }

  @Override
  public String toString() {
    return "ProviderIntent[id=%s, clientSecret=***]".formatted(id);
  }
}
