# ADR 0001 — Rules, then model, then human

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

Write tools change real infrastructure. We need a gate that is safe, cheap enough to run on
every call, and does not drown the human in approvals. Three kinds of check are available:

| Check | Cost | Predictable | Can be manipulated by text | Covers unforeseen cases |
|---|---|---|---|---|
| Deterministic rules | ~0 ms, free | Yes | No | No |
| Decision model (`d1-omni:600m`) | ~100 ms–2 s, free (local) | No | Yes (prompt injection) | Yes |
| Human | Minutes | Mostly | Less so, if shown the real diff | Yes |

No single check is enough. Rules miss what nobody wrote down. A small model is sometimes wrong
and sometimes unsure (Spring's own evaluation shows a REVIEW verdict at 0.68 confidence).
Humans approving everything leads to approval fatigue, and the gate turns into rubber-stamping.

## Decision

Evaluate every write in a fixed order, cheapest and most trustworthy first:

1. **Kill switch**: per-tool on/off.
2. **Hard rules**: deny irreversible or exactly computable violations (boot-volume and data
   deletion, free-tier limits, paid shapes). Rules read structured plan JSON only.
3. **Decision model**: probabilities for `costs_money`, `destroys_data`, `risky`, plus confidence.
4. **Routing**: auto-execute only if risk < 0.40, confidence ≥ 0.70, costs_money = no and
   destroys_data = no. Anything else, including any model failure, goes to a human.
5. **Human**: approves or rejects with a separate credential.

Each layer may only make the outcome **stricter**. The model cannot overturn a rule's DENY,
and a missing model means more approvals, not fewer.

## Consequences

- Irreversible damage depends on code and IAM, never on a model's judgment.
- Routine low-risk changes (tags, starting a stopped VM within limits) need no human.
- Thresholds are config, so they can be tuned from audit data (approval vs override rates).
- Residual risk: a successful injection could lower the risk score for a change the rules
  allowed. Mitigated by keeping irreversible actions in rules and IAM.

## Alternatives considered

- **Model only:** rejected. A probabilistic, injectable component as the only safeguard for
  irreversible actions.
- **Human for everything:** rejected. Approval fatigue removes the safety it is meant to add.
- **Rules only:** rejected. Fails open on anything nobody anticipated.
