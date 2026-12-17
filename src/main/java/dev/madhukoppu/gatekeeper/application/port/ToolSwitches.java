package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.Tool;
import java.util.Map;

/** Kill switches, one per tool. */
public interface ToolSwitches {

    boolean isEnabled(Tool tool);

    void set(Tool tool, boolean enabled, String changedBy);

    Map<Tool, Boolean> all();
}
