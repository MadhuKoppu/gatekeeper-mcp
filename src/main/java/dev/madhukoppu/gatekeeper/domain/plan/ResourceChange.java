package dev.madhukoppu.gatekeeper.domain.plan;

import java.util.List;
import java.util.Map;

/**
 * One resource change from {@code terraform show -json}. Only selected, typed attributes are kept.
 * Rules use {@link #type()}, {@link #actions()} and numeric/boolean attributes, never free text.
 */
public record ResourceChange(String address, String type, List<String> actions,
                             Map<String, String> before, Map<String, String> after) {

    public ResourceChange {
        actions = List.copyOf(actions);
        before = before == null ? Map.of() : Map.copyOf(before);
        after = after == null ? Map.of() : Map.copyOf(after);
    }

    public boolean deletes() {
        return actions.contains("delete");
    }

    public boolean creates() {
        return actions.contains("create");
    }

    public boolean isNoOp() {
        return actions.isEmpty() || actions.equals(List.of("no-op")) || actions.equals(List.of("read"));
    }

    public double number(Map<String, String> side, String key) {
        String v = side.get(key);
        if (v == null || v.isBlank()) {
            return 0;
        }
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
