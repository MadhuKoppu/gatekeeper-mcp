package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import java.util.List;
import java.util.Optional;

public interface CloudReadPort {

    List<Instance> listInstances();

    Optional<Instance> getInstance(String instanceId);
}
