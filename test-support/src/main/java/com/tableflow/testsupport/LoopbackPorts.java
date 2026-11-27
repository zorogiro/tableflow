package com.tableflow.testsupport;

import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.util.Arrays;

/**
 * Publishes a container's ports on 127.0.0.1 only. Reused containers stay up with test credentials,
 * so they must not be reachable from the network.
 */
final class LoopbackPorts {

  private LoopbackPorts() {}

  static void bind(CreateContainerCmd command) {
    var bindings =
        Arrays.stream(command.getExposedPorts())
            .map(port -> new PortBinding(Ports.Binding.bindIp("127.0.0.1"), port))
            .toList();
    command.getHostConfig().withPortBindings(bindings);
  }
}
