package com.tableflow.order.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** What a customer asks for. Prices are not part of it: they come from the menu. */
public record NewOrder(List<Item> items) {

  public record Item(UUID menuItemId, int quantity) {}

  public NewOrder {
    items = List.copyOf(items);
  }

  /** Identifies the request: the same items, in the same order, give the same value. */
  String fingerprint() {
    String canonical =
        items.stream()
            .map(item -> item.menuItemId() + "x" + item.quantity())
            .collect(Collectors.joining(";"));
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
    }
  }
}
