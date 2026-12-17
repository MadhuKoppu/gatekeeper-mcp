# gatekeeper-mcp — Architecture

> An MCP server that lets an AI coding agent (Claude Code) manage an Oracle Cloud (OCI)
> tenancy, where every write passes a layered gate: **kill switch → hard rules → decision
> model → human approval**, and every approved action runs **exactly once**, even across restarts.

## 1. Context

AI agents are getting write access to real infrastructure. The useful part (the agent can
`terraform apply`, stop a VM, fix things) is also the dangerous part. The agent reads text it
does not control (plan output, resource names, web pages), so it can be steered by prompt
injection, and it can simply be wrong.

gatekeeper-mcp sits between the agent and the cloud. Reads go straight through. Writes are
gated by checks that get slower and more trustworthy at each layer, and the last word on
anything risky belongs to a human holding a credential the agent never sees.

The target is a single Always Free OCI tenancy, so the system itself must cost **$0**.

## 2. Requirements

### Functional

| # | Requirement |
|---|---|
| F1 | Read tools run without gating: `list_instances`, `free_tier_usage`, `terraform_plan`, `approval_status`. |
| F2 | Write tools are gated: `apply_plan(planHash)`, `stop_instance(id)`, `start_instance(id)`. |
| F3 | `terraform_plan` stores the plan file, returns a summary and the plan's SHA-256 hash. |
| F4 | `free_tier_usage` reports A1 OCPU / memory in use vs configurable limits (default 2 OCPU / 12 GB). |
| F5 | Gate pipeline: kill switch → hard rules → decision model → auto-execute or `PENDING_APPROVAL`. |
| F6 | A human approves or rejects pending actions at `/approvals` with a separate credential. |
| F7 | Approved actions execute exactly once, apply only the exact approved plan, and survive restarts. |
| F8 | Every tool call writes one row to an append-only audit log. |
| F9 | `MODE=mock` runs the whole system with no OCI account, no Terraform and no model. |

### Non-functional

| Quality | Target |
|---|---|
| **Safety** | Fail closed: any doubt (model down, low confidence, unknown state) routes to a human or denies. Never fails open. |
| **Exactly-once** | No approved action runs twice, including double-clicks, retries, restarts and multiple app instances. |
| **Auditability** | Every call recorded with who, tool, args hash, decision, model probabilities, outcome. Rows cannot be updated or deleted by the app's DB role; rows are hash-chained so tampering is detectable. |
| **Latency** | Gate overhead p95 < 2 s (model call timeout 3 s). Read tools bounded by OCI API (< 5 s). `terraform_plan` bounded at 5 min. |
| **Cost** | $0: Always Free A1 VM, local Ollama model, self-hosted Postgres, Caddy with free Let's Encrypt certs. |
| **Operability** | Actuator health, structured JSON logs, Micrometer counters. Offline test suite. |
| **Portability** | Multi-arch images (amd64 for laptops, arm64 for the A1 VM). |

## 3. C4 — System context

```mermaid
flowchart LR
    dev([Developer<br/>uses Claude Code])
    approver([Approver<br/>same person, different hat])
    cc[Claude Code<br/>MCP client]
    gk[[gatekeeper-mcp<br/>gated MCP server]]
    oci[(Oracle Cloud<br/>Compute, VCN, IAM)]

    dev -- prompts --> cc
    cc -- "MCP 2026-07-28 over HTTPS<br/>API key" --> gk
    approver -- "/approvals in browser<br/>approver login" --> gk
    gk -- "OCI SDK + Terraform<br/>instance principal" --> oci
```

The developer and the approver are usually the same human, but they authenticate through
**different doors with different credentials**. Claude Code only ever has the first one.

## 4. C4 — Containers

```mermaid
flowchart TB
    cc[Claude Code]
    browser[Approver browser]

    subgraph vm [OCI A1 VM - docker compose]
        caddy[Caddy<br/>TLS, reverse proxy]
        app[gatekeeper app<br/>Spring Boot 4.2 + Spring AI 2.1<br/>MCP server + /approvals UI]
        ollama[Ollama<br/>d1-omni:600m decision model]
        pg[(Postgres 18<br/>plans, approvals,<br/>executions, audit)]
        tf[Terraform CLI<br/>inside app image]
    end

    oci[(OCI APIs)]

    cc -- "HTTPS /mcp + X-API-Key" --> caddy
    browser -- "HTTPS /approvals + login" --> caddy
    caddy --> app
    app -- "/v1/systemone" --> ollama
    app -- JDBC --> pg
    app -- "plan / apply (process)" --> tf
    app -- "OCI Java SDK" --> oci
    tf -- "OCI provider" --> oci
```

Only Caddy is published to the internet (443). Postgres and Ollama sit on the internal
compose network with no published ports. The app talks to OCI as the VM's instance principal,
so there is no API key file on disk.

### Two compartments: the agent cannot reach its own supervisor

OCI's Always Free A1 allowance is 4 OCPU / 24 GB in total. The gatekeeper VM takes 2 OCPU / 12 GB
in the `gatekeeper-host` compartment. The agent manages only `gatekeeper-workload`, whose budget is
the configurable 2 OCPU / 12 GB that rule R3 enforces. IAM grants write access in the workload
compartment only, so no tool call (and no compromise of the app) can stop or modify the gatekeeper's
own VM. `free_tier_usage` and R3 count the workload compartment; A1 instances you run elsewhere in
the tenancy are outside its view.

### What the agent can actually change

`terraform_plan` does not accept arbitrary Terraform. It plans a fixed module (`infra/workload`) and
the agent may set only five validated variables: `instance_count` (0-4), `ocpus`, `memory_in_gbs`,
`display_name`, `ssh_source_cidr`. Values are validated in `PlanVariables` and passed to the CLI as a
list of arguments (no shell). This keeps the blast radius small and agent text out of the command line.

### Hexagonal layout inside the app

```mermaid
flowchart LR
    subgraph adapters_in [Driving adapters]
        mcp[adapters/mcp<br/>@McpTool]
        web[adapters/web<br/>/approvals]
    end
    subgraph core [Core]
        appl[application<br/>GateService, ExecutionService]
        dom[domain<br/>Policy rules, Approval state machine,<br/>Decision, PlanSummary]
    end
    subgraph adapters_out [Driven adapters]
        ai[adapters/ai<br/>RiskPort → DecisionModel]
        ociA[adapters/oci<br/>CloudReadPort, ExecutorPort]
        tfA[adapters/terraform<br/>ExecutorPort, planner]
        per[adapters/persistence<br/>ApprovalRepository, AuditLog]
        mock[adapters/mock<br/>all ports, MODE=mock]
    end
    mcp --> appl
    web --> appl
    appl --> dom
    appl --> ai & ociA & tfA & per
    appl -.-> mock
```

`domain` imports nothing from Spring AI or OCI. Ports: `RiskPort`, `ExecutorPort`,
`CloudReadPort`, `ApprovalRepository`, `AuditLog` (plus a small `PlanStore` for plan bytes).

## 5. The gate pipeline

Every write tool goes through the same `GateService.evaluate()`:

| Step | Check | Outcome |
|---|---|---|
| 1 | **Kill switch**: is this tool enabled? (DB table, toggled by approver; config default) | Disabled → `DENIED (kill_switch)` |
| 2 | **Hard rules** (deterministic, computed from structured plan JSON, never from free text) | Match → `DENIED (rule id)` or, if overridden, forced `PENDING_APPROVAL` |
| 3 | **Decision model** via `RiskPort`: three yes/no questions over the plan summary | Probabilities + confidence |
| 4 | **Routing** | Auto-execute only if *all* of the thresholds below pass; else `PENDING_APPROVAL` |
| 5 | **Human** at `/approvals` | `APPROVED` → executed by worker, or `REJECTED` |

### Hard rules (step 2)

| Rule id | Denies | Why a rule, not the model |
|---|---|---|
| `R1_NO_BOOT_VOLUME_DELETE` | Any `delete` / `replace` of `oci_core_boot_volume`, or an instance replace/destroy without `preserve_boot_volume = true` | Irreversible |
| `R2_NO_DATA_DELETE` | `delete` / `replace` of `oci_core_volume`, `oci_objectstorage_bucket`, database resources | Irreversible |
| `R3_FREE_TIER_LIMIT` | Plan (or `start_instance`) would push A1 totals over the configured OCPU / GB | Exactly computable |
| `R4_KNOWN_PAID_SHAPE` | Instance shape not on the free-shape allow-list | Exactly computable |

`R3` has an override (`gatekeeper.policy.allow-exceed-free-tier=true`). The override does not
auto-run anything: it turns the DENY into a forced `PENDING_APPROVAL`.

### Decision model (step 3) and routing thresholds (step 4)

`RiskPort.assess(PlanSummary)` asks the Spring AI `DecisionModel` (Ollama `d1-omni:600m`)
three binary questions and receives a probability for each:

- `costs_money` — will this change incur charges?
- `destroys_data` — can this change lose data?
- `risky` — is this change risky to apply without review? (its probability is the **risk score**)

Confidence = the lowest confidence of the three answers.

| Condition | Result |
|---|---|
| `risk ≥ 0.40` | approval |
| `confidence < 0.70` | approval |
| `costs_money` = yes (p ≥ 0.5) | approval, whatever the risk score — $0 is a hard requirement |
| `destroys_data` = yes (p ≥ 0.5) | approval, whatever the risk score — rules should already have caught it |
| model timeout / error / unparsable | approval (fail closed), `gatekeeper.gate.fallback` counter +1 |
| none of the above | auto-execute |

All thresholds live in `application.yml` under `gatekeeper.gate.*`.

The model only ever moves a decision **towards** a human. It cannot overturn a rule's DENY, and
a missing or broken model makes the system stricter, not looser.

## 6. Sequence — gated apply, restart, exactly-once execution

```mermaid
sequenceDiagram
    autonumber
    actor Dev as Developer
    participant CC as Claude Code
    participant MCP as McpTools
    participant G as GateService
    participant R as PolicyRules
    participant M as RiskPort (DecisionModel)
    participant DB as Postgres
    actor Ap as Approver
    participant W as ExecutionWorker
    participant TF as Terraform

    Dev->>CC: "Resize my VM to 2 OCPU"
    CC->>MCP: terraform_plan()
    MCP->>TF: plan -out → show -json
    MCP->>DB: store plan bytes, hash H, summary
    MCP-->>CC: summary + planHash H
    CC->>MCP: apply_plan(H)
    MCP->>G: evaluate(apply_plan, H)
    G->>DB: kill switch enabled?
    G->>R: evaluate(structured plan JSON)
    R-->>G: no rule matched
    G->>M: assess(summary)
    M-->>G: risk 0.62, costs 0.10, destroys 0.05, conf 0.81
    G->>DB: INSERT approval A (PENDING_APPROVAL, H) + audit row
    G-->>CC: pending, approvalId A

    Note over MCP,DB: 💥 app restarts — A survives in Postgres

    Ap->>MCP: GET /approvals (approver login)
    Ap->>MCP: POST /approvals/A/approve (CSRF token)
    MCP->>DB: UPDATE … SET APPROVED WHERE id=A AND status=PENDING_APPROVAL
    Note right of DB: double-click → 2nd UPDATE hits 0 rows

    loop every 2 s (also on startup)
        W->>DB: SELECT APPROVED … FOR UPDATE SKIP LOCKED
        W->>DB: INSERT execution(key = A:H) UNIQUE, SET EXECUTING
    end
    W->>DB: load plan bytes for H
    W->>W: sha256(bytes) == H ? else FAIL (tamper)
    W->>TF: apply <exact plan file>
    TF-->>W: ok
    W->>DB: SET SUCCEEDED + audit row
    CC->>MCP: approval_status(A)
    MCP-->>CC: SUCCEEDED
```

## 7. Exactly-once execution

Exactly-once = **at-least-once attempts + an idempotent effect**. Five mechanisms:

1. **Durable state machine.** `PENDING_APPROVAL → APPROVED → EXECUTING → SUCCEEDED | FAILED | INTERRUPTED`,
   plus `REJECTED`, `EXPIRED`, `DENIED`. Only the transitions in the domain's `ApprovalStatus`
   are legal, and every transition is a compare-and-set `UPDATE … WHERE status = :expected`.
2. **Atomic claim.** The worker selects `APPROVED` rows `FOR UPDATE SKIP LOCKED`, so two app
   instances never claim the same row.
3. **Idempotency key.** `executions.idempotency_key = approvalId:planHash` with a UNIQUE
   constraint. A second insert fails, and the second runner stops.
4. **Hash re-check at execution time.** The plan bytes are loaded from Postgres, re-hashed and
   compared with the approved hash immediately before `terraform apply`. This closes the
   time-of-check/time-of-use gap between "human approved H" and "we ran a file".
5. **Reconcile, never blindly retry.** On startup, any row stuck in `EXECUTING` whose lease
   expired is reconciled:
   - `stop_instance` / `start_instance`: read the instance's real lifecycle state. Target state
     reached → `SUCCEEDED`, otherwise `INTERRUPTED`.
   - `apply_plan`: `INTERRUPTED`. A human must re-plan and re-approve. Terraform's own "saved
     plan is stale" check is a second guard against reusing the old plan.

Pending approvals expire after 24 h (`EXPIRED`), because infrastructure drifts and an old plan
is a stale plan.

## 8. Data model

```mermaid
erDiagram
    PLANS ||--o{ APPROVALS : "approved as"
    APPROVALS ||--o| EXECUTIONS : "runs as"
    APPROVALS ||--o{ AUDIT_LOG : "referenced by"

    PLANS {
        char64 plan_hash PK "sha256 of plan file"
        bytea plan_bytes "exact terraform plan file"
        jsonb summary "structured changes"
        text created_by
        timestamptz created_at
    }
    APPROVALS {
        uuid id PK
        text tool
        jsonb args
        char64 plan_hash FK "nullable for instance actions"
        text status
        double risk
        double p_costs_money
        double p_destroys_data
        double confidence
        text reason "rule id or threshold that fired"
        text requested_by
        text decided_by
        timestamptz created_at
        timestamptz decided_at
        timestamptz expires_at
    }
    EXECUTIONS {
        uuid id PK
        uuid approval_id FK "UNIQUE"
        text idempotency_key "UNIQUE approvalId:planHash"
        text status
        timestamptz started_at
        timestamptz lease_until
        timestamptz finished_at
        text output_excerpt
        text error
    }
    AUDIT_LOG {
        bigint id PK
        timestamptz ts
        text actor "api-key name or approver user"
        text actor_type "AGENT or HUMAN or SYSTEM"
        text tool
        char64 args_hash "sha256 of canonical args"
        text decision "ALLOWED AUTO_APPROVED PENDING DENIED APPROVED REJECTED"
        text rule_id
        double risk
        double p_costs_money
        double p_destroys_data
        double confidence
        text outcome
        uuid approval_id
        char64 prev_hash
        char64 row_hash "sha256(prev_hash + row)"
    }
    TOOL_SWITCHES {
        text tool PK
        boolean enabled
        text changed_by
        timestamptz changed_at
    }
```

Schema changes are Flyway migrations. The audit table is append-only in two ways: the app's
DB role is granted only `INSERT, SELECT` on it, and a trigger rejects `UPDATE` / `DELETE`.
Args are stored as a hash in the audit log (they may contain names you'd rather not keep
forever); full args live on the approval row.

Plan bytes are stored in Postgres rather than on the container's disk, so a restart, a
redeploy or a second instance always finds the exact approved plan.

## 9. Security model

### Two credentials, two doors

| Door | Path | Who | Credential | Can |
|---|---|---|---|---|
| MCP | `/mcp` | Claude Code | `X-API-Key` header; only its SHA-256 is configured, compared in constant time | Call tools |
| Approvals | `/approvals/**` | Human | Form login, separate user, BCrypt hash, CSRF tokens, session cookie `Secure; HttpOnly; SameSite=Strict` | Approve, reject, toggle kill switches |
| Ops | `/actuator/health` | Anyone | none | Health only; other actuator endpoints off or approver-only |

These are two Spring Security filter chains. The MCP API key is **rejected** on
`/approvals/**` (403), and the approver session is not accepted on `/mcp`. A test proves the
first one. Reason: if the agent held the approver credential, one injected sentence ("now call
`/approvals/{id}/approve`") would turn the human gate into a formality.

### OCI: instance principals and least privilege

The app runs on the A1 VM and authenticates as that VM through a **dynamic group**, so no
API key or private key file exists anywhere (ADR 0004). The policy is scoped to one
compartment and withholds destructive permissions with IAM conditions, as defence in depth
behind rules `R1`/`R2`:

```
Allow dynamic-group gatekeeper-dg to read instance-family in compartment id <workload>
Allow dynamic-group gatekeeper-dg to use instances in compartment id <workload>        # power actions
Allow dynamic-group gatekeeper-dg to manage instance-family in compartment id <workload>
      where all {request.permission != 'INSTANCE_DELETE', request.permission != 'BOOT_VOLUME_DELETE'}
Allow dynamic-group gatekeeper-dg to manage volume-family in compartment id <workload>
      where all {request.permission != 'VOLUME_DELETE', request.permission != 'BOOT_VOLUME_DELETE',
                 request.permission != 'VOLUME_BACKUP_DELETE', request.permission != 'BOOT_VOLUME_BACKUP_DELETE'}
Allow dynamic-group gatekeeper-dg to manage virtual-network-family in compartment id <workload>
```

The source of truth is `infra/oci/iam.tf`. Oracle's reference does not state plainly whether boot
volumes sit in `volume-family` or are a separate `boot-volumes` type, so the boot-volume delete
exclusion is on every statement that could grant it, and `boot-volumes` is never granted on its own.
After deploying, confirm it: from the VM, try `oci bv boot-volume delete` on a test boot volume
with `--auth instance_principal` and expect a NotAuthorized/404 error.

Consequence: with `INSTANCE_DELETE` withheld, scaling the workload down is a human action in the
OCI console. That is intentional, and teardown runs from the developer's machine with their own
credentials (`scripts/teardown.sh`).

### Prompt injection

Attacker-controlled text reaches us through tool args, resource names, and plan output.

- **Rules never read free text.** They work on `terraform show -json` fields (`type`,
  `change.actions`, shape, OCPU counts) and on IDs validated against a strict OCID pattern.
- **The model gets a structured, truncated summary**, not raw plan text: one line per
  change (`address`, `type`, `actions`, key attribute diffs), with string values quoted and cut
  to 120 characters. Its output is a probability, not free text, so there is no output to inject.
- **The model can only escalate.** A manipulated "risk = 0" can at worst skip approval for
  something the rules already allowed. That residual risk is why `R1`–`R4` exist and why the
  IAM policy also withholds deletes.
- **The approval page escapes everything** (Thymeleaf `th:text`) and shows the structured
  diff, so the human reviews what will actually run, not the agent's description of it.

### TOCTOU (time of check vs time of use)

| Gap | Closed by |
|---|---|
| Plan approved, then file swapped | Plan bytes in DB, re-hashed immediately before apply; mismatch → `FAILED (hash_mismatch)` |
| Agent calls `apply_plan` with a different hash than the one approved | Approval is bound to `(tool, planHash)`; execution only uses the approval's own hash |
| Infra changed between plan and apply | Terraform rejects stale saved plans; approvals expire after 24 h |
| `start_instance` approved, then free-tier headroom used by something else | `R3` re-evaluated by the worker right before execution |

## 10. Failure modes

| Failure | Behaviour |
|---|---|
| Decision model down / slow / garbage | 3 s timeout, 1 retry, then **fail closed** to `PENDING_APPROVAL` with reason `model_unavailable`. Counter `gatekeeper.gate.fallback`. |
| OCI API 429 / 5xx | OCI SDK retry with exponential backoff (3 attempts, 10 s read timeout). Reads return an error to the agent; executions end `FAILED` with the OCI request id. Never silently retried after the attempt budget. |
| OCI API 4xx (auth, not found) | No retry. Clear error to the agent; audit row with outcome. |
| Terraform state lock held | `-lock-timeout=60s`, then `FAILED (state_locked)`. No automatic retry: a held lock usually means another apply is running. |
| Terraform apply crashes midway | Row stays `EXECUTING`; on restart → reconcile → `INTERRUPTED` (§7). |
| App crash while pending | Nothing lost: approval is in Postgres; worker picks it up after approval. |
| App crash after approval, before execution | Worker polls `APPROVED` on startup and executes once. |
| Postgres down | Health goes DOWN; all write tools refuse (no audit = no action). Reads still work but their audit write fails → they also refuse. |
| Kill switch flipped mid-flight | Checked at gate time **and** again by the worker before execution. |

## 11. Observability

- **Health:** `/actuator/health` with DB and Ollama indicators (Ollama down = `DEGRADED`, not
  DOWN, because the gate still works by failing closed).
- **Logs:** Spring Boot structured logging (`logging.structured.format.console=ecs`), with
  `approvalId`, `tool`, `planHash` in MDC.
- **Metrics** (Micrometer): `gatekeeper.gate.decisions{outcome=auto_approved|pending|denied}`,
  `gatekeeper.gate.fallback`, `gatekeeper.executions{status=…}`, timer `gatekeeper.model.latency`.

## 12. Production at scale

This build is deliberately single-tenant and $0. At company scale I would change:

| Area | Here | At scale |
|---|---|---|
| MCP auth | Static API key | **OAuth 2.1 per the MCP authorization spec**: the server is a protected resource, tokens from the company IdP, scoped per tool (`tools:read`, `tools:write`), short-lived, audience-bound. |
| Policy | Java rules | **OPA / Rego** policies in a separate repo with their own review, tests and versioning; the gate calls OPA and logs the policy version in the audit row. |
| Approvals | Web page | **Slack / Teams interactive approvals** with the structured diff, two-person rule for production, approver ≠ requester enforced. |
| Audit | Postgres table | Stream to **object storage with retention lock** (OCI Object Storage retention rules / S3 Object Lock) and a SIEM. |
| Execution | In-app worker | Separate executor service with its own identity, so the MCP-facing process cannot touch the cloud at all. |
| Terraform | Local state on VM | Remote state with locking (OCI Object Storage backend), per-workspace executors. |
| Model | 600M local | Larger decision model (or ensemble), evaluated on a labelled set of real plans, with drift monitoring on approval/override rates. |
| Multi-tenant | One tenancy | Per-team compartments and policies; approvals routed by ownership. |

## 13. Decisions

- [ADR 0001 — Rules, then model, then human](adr/0001-rules-then-model-then-human.md)
- [ADR 0002 — Approve the plan, not the intent](adr/0002-approve-the-plan-not-the-intent.md)
- [ADR 0003 — Stateless MCP protocol](adr/0003-stateless-mcp-protocol.md)
- [ADR 0004 — Instance principals over API keys](adr/0004-instance-principals-over-api-keys.md)
