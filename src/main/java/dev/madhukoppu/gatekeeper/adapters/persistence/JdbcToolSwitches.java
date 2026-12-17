package dev.madhukoppu.gatekeeper.adapters.persistence;

import dev.madhukoppu.gatekeeper.application.GatekeeperProperties;
import dev.madhukoppu.gatekeeper.application.port.ToolSwitches;
import dev.madhukoppu.gatekeeper.domain.Tool;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcToolSwitches implements ToolSwitches {

    private final JdbcClient jdbc;
    private final GatekeeperProperties props;
    private final Clock clock;

    public JdbcToolSwitches(JdbcClient jdbc, GatekeeperProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.props = props;
        this.clock = clock;
    }

    /** First start only: seed configured disabled tools. Existing rows (operator decisions) are never overwritten. */
    @EventListener(ApplicationStartedEvent.class)
    public void seed() {
        for (String name : props.tools().disabled()) {
            jdbc.sql("INSERT INTO tool_switches (tool, enabled, changed_by, changed_at) VALUES (:t, false, 'config', :at) "
                            + "ON CONFLICT (tool) DO NOTHING")
                    .param("t", Tool.fromMcpName(name).mcpName()).param("at", Timestamp.from(clock.instant())).update();
        }
    }

    @Override
    public boolean isEnabled(Tool tool) {
        return jdbc.sql("SELECT enabled FROM tool_switches WHERE tool = :t").param("t", tool.mcpName())
                .query(Boolean.class).optional().orElse(true);
    }

    @Override
    public void set(Tool tool, boolean enabled, String changedBy) {
        jdbc.sql("INSERT INTO tool_switches (tool, enabled, changed_by, changed_at) VALUES (:t, :e, :by, :at) "
                        + "ON CONFLICT (tool) DO UPDATE SET enabled = :e, changed_by = :by, changed_at = :at")
                .param("t", tool.mcpName()).param("e", enabled).param("by", changedBy)
                .param("at", Timestamp.from(clock.instant())).update();
    }

    @Override
    public Map<Tool, Boolean> all() {
        Map<Tool, Boolean> m = new EnumMap<>(Tool.class);
        for (Tool t : Tool.values()) {
            m.put(t, isEnabled(t));
        }
        return m;
    }
}
