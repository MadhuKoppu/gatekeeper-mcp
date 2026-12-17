# ADR 0002 — Approve the plan, not the intent

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

An agent describes what it wants ("resize the VM"). What actually runs is a Terraform plan.
The two can differ: the agent may be mistaken, manipulated, or the infrastructure may change
between the request and the execution. If a human approves the *intent* and we then generate
and apply a fresh plan, the human approved something they never saw.

## Decision

- `terraform_plan` saves the binary plan file and returns its **SHA-256 hash**.
- `apply_plan` takes that hash. The approval row is bound to `(tool, planHash)`.
- Plan bytes are stored in Postgres, content-addressed by hash.
- The approval page renders the structured diff from `terraform show -json` of **that** plan.
- Immediately before execution, the worker loads the bytes, re-hashes them, and refuses to run
  on mismatch. It applies that exact file (`terraform apply <planfile>`), never a re-plan.
- Execution is keyed by `approvalId:planHash` (UNIQUE) so it runs at most once; see
  `architecture.md` §7.

## Consequences

- What the human approved is byte-for-byte what runs (closes the TOCTOU gap).
- If infrastructure drifts, Terraform rejects the stale plan; the agent must re-plan and the
  human must re-approve. This is a feature.
- Approvals expire after 24 h to limit drift.
- Plan files can contain sensitive values; they stay in Postgres (not in logs or the audit
  table), and the audit log stores only the hash.

## Alternatives considered

- **Approve a natural-language description:** rejected. Not what runs.
- **Re-plan at execution and compare summaries:** rejected. Summary equality is not plan
  equality, and it reopens the race window.
