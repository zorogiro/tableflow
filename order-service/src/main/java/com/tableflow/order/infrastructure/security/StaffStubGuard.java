package com.tableflow.order.infrastructure.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Keeps the staff stand-in from reaching anything but a developer's machine. */
final class StaffStubGuard {

  private static final Logger log = LoggerFactory.getLogger(StaffStubGuard.class);

  private StaffStubGuard() {}

  /** Refuses to start if the stand-in is on and the service is reachable from the network. */
  static void check(
      StaffStubProperties stub, TableTokenProperties tokenKeys, String serverAddress) {
    if (stub.configuredKey().isEmpty()) {
      return;
    }
    if (!isLoopback(serverAddress)) {
      throw new IllegalStateException(
          "The staff stand-in is for local use only: unset STAFF_STUB_KEY, or listen on loopback");
    }
    String key = stub.configuredKey().orElseThrow();
    if (tokenKeys.verificationKeys().stream().anyMatch(signing -> signing.secret().equals(key))) {
      throw new IllegalStateException("The staff stand-in key must differ from the signing keys");
    }
    log.warn("The staff stand-in is ON: anyone holding its key is an administrator");
  }

  /** No configured address means every interface. */
  private static boolean isLoopback(String address) {
    if (address.isBlank()) {
      return false;
    }
    try {
      return InetAddress.getByName(address).isLoopbackAddress();
    } catch (UnknownHostException e) {
      return false;
    }
  }
}
