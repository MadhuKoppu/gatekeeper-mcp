package dev.madhukoppu.gatekeeper.domain.policy;

/**
 * A hard rule fired. {@code overridable} rules become a forced human approval when the operator has
 * enabled the override; all others are a flat DENY.
 */
public record RuleViolation(String ruleId, String message, boolean overridable) {
}
