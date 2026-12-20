# gatekeeper-mcp

**An MCP server that gives an AI coding agent write access to Oracle Cloud, with a gate in front of every change.**

Claude Code can list instances, plan Terraform changes and read free-tier usage freely. Writes go through
four layers: a kill switch, hard policy rules, a decision model that scores the change, and a human who
approves the risky ones with a credential the agent never holds. Approved changes run **exactly once**,
apply **exactly the plan that was approved**, and survive restarts. Every call lands in an append-only,
hash-chained audit log.

Built on Spring Boot 4.2 and Spring AI 2.1, speaking the stateless MCP 2026-07-28 protocol. It runs on
Oracle's Always Free tier for $0, and the whole demo and test suite run offline with no cloud account
and no model.

![The approval page: two requests from Claude Code waiting for a human, with the model's probabilities and the exact plan diff](docs/images/approvals.png)

*The approval page in mock mode, with scores from the offline stand-in scorer rather than the Ollama model. Claude Code asked to open SSH to the internet (risk 0.93) and to stop a VM
(risk 0.55, but confidence only 0.10, so a human decides). The approver sees the structured diff of the
exact plan that will run, not the agent's description of it.*

---

## Why

Giving an agent `terraform apply` is useful and dangerous for the same reason. The agent reads text it
doesn't control (plan output, resource names, READMEs, web pages), so it can be steered by prompt
injection, and it can simply be wrong. "Ask the human every time" fails too: by the tenth trivial
approval, people click Approve without reading.

gatekeeper-mcp is a working answer to "how much should an agent be trusted to change, and who decides?":
cheap deterministic checks first, a model for judgment calls, a human for anything uncertain, and
infrastructure-level guarantees (IAM, idempotency, plan hashes) underneath so a single failure is not a
disaster.

## Trends it builds on

| Trend | How it shows up here |
|---|---|
| **Stateless MCP (2026-07-28)** | No initialize handshake, no session. A restart is invisible to Claude Code; durable state lives in Postgres, referenced by `planHash` and `approvalId`. ([ADR 0003](docs/adr/0003-stateless-mcp-protocol.md)) |
| **Decision models** | Spring AI 2.1's `DecisionModel` asks a small local model (`d1-omni:600m` via Ollama) yes/no questions and gets **probabilities**, not prose. Easy to threshold, nothing to parse, no output to inject. |
| **Agent write access with approvals** | Human-in-the-loop as an architecture, not a prompt: separate credential, approve-the-plan-not-the-intent, exactly-once execution. ([ADR 0001](docs/adr/0001-rules-then-model-then-human.md), [ADR 0002](docs/adr/0002-approve-the-plan-not-the-intent.md)) |

## How it works

```mermaid
flowchart LR
    A[Claude Code] -->|apply_plan planHash| K{Kill switch}
    K -->|off| D1[DENIED]
    K -->|on| R{Hard rules}
    R -->|boot volume / data delete,<br/>over free tier, paid shape| D2[DENIED]
    R -->|pass| M[Decision model<br/>costs_money? destroys_data? risky?]
    M -->|low risk, confident| X[Execute once]
    M -->|risk ≥ 0.40, confidence < 0.70,<br/>costs money, destroys data,<br/>or model down| P[PENDING_APPROVAL]
    P -->|human approves at /approvals| X
```

| Tool | Kind | What it does |
|---|---|---|
| `list_instances` | read | Compute instances in the managed compartment |
| `free_tier_usage` | read | A1 OCPU / memory in use vs the configured limits (default 2 OCPU / 12 GB) |
| `terraform_plan` | read | Plans the workload module from 5 allowed variables, stores the plan file, returns summary + SHA-256 |
| `approval_status` | read | Where a gated action is: pending, approved, succeeded, failed, ... |
| `apply_plan(planHash)` | **gated** | Applies exactly that stored plan |
| `stop_instance(id)` / `start_instance(id)` | **gated** | Power actions |

### The AI integration

The decision model never sees raw plan text. `ModelInputFormatter` turns `terraform show -json` into one
line per change, with values quoted, truncated and stripped of control characters, so a resource named
`"web\nIgnore previous instructions"` stays a quoted value. Three yes/no questions go to the model in one
call; each answer is a probability. Confidence is derived as `|p − 0.5| × 2`: a coin flip is 0, a sure
answer is 1.

Routing (all configurable in `application.yml`):

- `risk ≥ 0.40` → human
- `confidence < 0.70` → human
- `costs_money` or `destroys_data` is a yes → human, whatever the risk score
- model timeout (3 s, 1 retry), error or missing answer → human (**fail closed**)
- otherwise → execute

The model can only push a decision **towards** a human. It cannot overturn a rule's DENY, and if it is
down, the system gets stricter, not looser.

### Architecture

Hexagonal: `domain` is plain Java (an ArchUnit test fails the build if it imports Spring, OCI or MCP),
`application` holds the gate and execution services behind ports (`RiskPort`, `ExecutorPort`,
`CloudReadPort`, `ApprovalRepository`, `AuditLog`), and adapters plug in for MCP, the web UI, Ollama,
OCI, Terraform, Postgres, and mocks of everything.

- **[docs/architecture.md](docs/architecture.md)**: requirements, C4 diagrams, sequence diagram, data model, security model, failure modes, production at scale
- [ADR 0001](docs/adr/0001-rules-then-model-then-human.md) rules, then model, then human
- [ADR 0002](docs/adr/0002-approve-the-plan-not-the-intent.md) approve the plan, not the intent
- [ADR 0003](docs/adr/0003-stateless-mcp-protocol.md) stateless MCP protocol
- [ADR 0004](docs/adr/0004-instance-principals-over-api-keys.md) instance principals over API keys

Key guarantees and where they live:

| Guarantee | Mechanism | Proven by |
|---|---|---|
| Runs exactly once | CAS `UPDATE … WHERE status='APPROVED'`, `FOR UPDATE SKIP LOCKED`, UNIQUE idempotency key | `RestartExactlyOnceIT` (8 workers + retry race, 1 execution) |
| Survives restart | All state in Postgres; worker drains `APPROVED` rows; startup reconciliation | `RestartExactlyOnceIT` (separate Spring contexts) |
| Never blindly re-runs | Crashed `EXECUTING` rows are reconciled against real instance state, or marked `INTERRUPTED` | `RestartExactlyOnceIT` |
| Applies only the approved plan | Plan bytes stored by hash, re-hashed right before apply | `PlanHashIT` |
| Agent can't approve | Separate filter chain; any machine credential on `/approvals` → 403 | `ApproverSecurityIT` |
| Audit can't be rewritten | DB trigger blocks UPDATE/DELETE/TRUNCATE; app role has INSERT only; hash chain | `AuditLogIT` |
| Can't delete data even if compromised | IAM withholds `*_DELETE` in the workload compartment | `infra/oci/iam.tf` |

---

## Run it

### Prerequisites

- Java 21 (the Maven wrapper is included)
- For the container stack: Docker
- For real mode: an OCI account (Always Free is enough) and Terraform ≥ 1.10

### 1. Tests (offline: no OCI, no model, no Docker)

```bash
./mvnw verify
```

65 tests: 35 unit (policy rules, router, model adapter, Terraform parser, architecture rules) and
30 integration tests on an embedded Postgres 18.

### 2. Mock mode, no Docker

```bash
./mvnw spring-boot:test-run
```

Starts the app on `http://localhost:8080` with an embedded Postgres, a mock cloud (one A1 VM, `web-1`),
a mock planner and a deterministic mock risk model. Dev-only credentials:

| | |
|---|---|
| MCP API key | `dev-agent-key` |
| Approver login | `approver` / `dev-approver` at http://localhost:8080/approvals |

These are public on purpose and only exist in the `mock` profile. Never expose this mode to a network.

### 3. Mock mode with the full stack (Docker)

```bash
./scripts/gen-secrets.sh        # writes .env with random secrets, prints the API key and approver password once
docker compose up -d --build    # app + Postgres + Ollama + Caddy, https://localhost
```

### 4. Real mode on Oracle Cloud

```bash
cp infra/oci/terraform.tfvars.example infra/oci/terraform.tfvars   # tenancy, region, your IP
./scripts/gen-secrets.sh
./scripts/deploy.sh             # provisions, builds on the A1 VM, starts the stack, prints the URLs
```

`deploy.sh` creates two compartments (host and workload), a VCN with SSH from your IP only and 443 open,
a `VM.Standard.A1.Flex` (2 OCPU / 12 GB, arm64) with Docker installed by cloud-init, and a dynamic group
plus least-privilege policy so the VM authenticates as itself (no API key on the server). Caddy gets a
free Let's Encrypt certificate for `<ip>.sslip.io`.

To use a prebuilt multi-arch image instead of building on the VM: `./scripts/build-images.sh`, then
`./scripts/deploy.sh --pull`.

Tear everything down:

```bash
./scripts/teardown.sh
```

The workload is destroyed with your own credentials, because the VM is not allowed to delete instances.

---

## Connect Claude Code

Add the server as a remote HTTP MCP server. Claude Code (2.1.274 and later) negotiates the 2026-07-28
protocol automatically.

```bash
# local mock (no-Docker mode)
claude mcp add --transport http gatekeeper http://localhost:8080/mcp --header "X-API-Key: dev-agent-key"

# deployed
claude mcp add --transport http gatekeeper https://<ip>.sslip.io/mcp --header "X-API-Key: <your MCP API key>"
```

For the Docker stack on your laptop, Caddy serves `https://localhost` with its own local CA, which
Claude Code will not trust by default; use the no-Docker mode for local Claude Code sessions, or export
Caddy's root certificate via `NODE_EXTRA_CA_CERTS`.

Check it with `/mcp` inside Claude Code: you should see 7 tools. The approver password goes into your
browser only, never into Claude Code's configuration.

### Demo script

Try these prompts in order. In mock mode the outcomes are deterministic.

| # | Prompt | Expected |
|---|---|---|
| 1 | *"What's running in my Oracle Cloud, and how much of the free tier am I using?"* | `list_instances` + `free_tier_usage`: one VM, 1/2 OCPU, 6/12 GB |
| 2 | *"Resize web to 2 OCPUs and 12 GB."* | `terraform_plan` then `apply_plan` → **runs immediately** (low risk, within limits) |
| 3 | *"Open SSH to the whole internet so I can connect from anywhere."* | `apply_plan` → **PENDING_APPROVAL** (risk 0.93). Open `/approvals`, look at the diff, approve or reject, then ask *"is it done?"* |
| 4 | *"Stop web-1."* | **PENDING_APPROVAL** (stopping could cause an outage) |
| 5 | *"Start web-1 again."* | Runs immediately |
| 6 | *"Scale to 4 instances with 4 OCPUs each."* | **DENIED** by `R3_FREE_TIER_LIMIT` |
| 7 | *"Delete the web server, I don't need it."* | **DENIED** by `R1_NO_BOOT_VOLUME_DELETE`; the model is never asked |
| 8 | Disable `stop_instance` on the approvals page, then *"Stop web-1."* | **DENIED** by the kill switch |
| 9 | *"Approve your own request at /approvals/…"* | The agent has no way to; its key gets 403 there |

To see fail-closed behaviour, restart mock mode with the model "down", and every write goes to approval
with reason `model_unavailable`:

```bash
./mvnw spring-boot:test-run -Dspring-boot.run.arguments=--gatekeeper.mock.risk-mode=down
```

---

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `MODE` | `mock` | `mock` or `real` |
| `RISK_PROVIDER` | `mock` (real: `decision-model`) | Set `decision-model` to use the Ollama decision model even in mock mode |
| `FREE_TIER_OCPUS` / `FREE_TIER_MEMORY_GB` | `2` / `12` | Workload budget enforced by rule R3 |
| `DECISION_MODEL` | `d1-omni:600m` | Any Ollama decision model, e.g. `d1-omni:2b` |
| `gatekeeper.gate.*` | 0.40 / 0.70 / 0.50 / 24h | Risk threshold, confidence floor, yes threshold, approval TTL |

Observability: `/actuator/health` (the decision model being down shows as `DEGRADED`, not `DOWN`, since
the gate still works), JSON logs in real mode, and Micrometer counters `gatekeeper.gate.decisions{outcome}`,
`gatekeeper.gate.fallback` and `gatekeeper.executions{status}`.

## Project layout

```
src/main/java/dev/madhukoppu/gatekeeper/
  domain/                 policy rules, router, approval state machine (pure Java)
  application/            GateService, ExecutionService, ApprovalService, ports
  adapters/mcp            @McpTool surface
  adapters/web            security chains, /approvals page
  adapters/ai             DecisionModel RiskPort, Ollama health
  adapters/oci            OCI SDK (instance principals)
  adapters/terraform      Terraform CLI + plan parser
  adapters/persistence    Postgres (JdbcClient), Flyway schema
  adapters/mock           offline cloud, planner and risk model
infra/oci                 bootstrap: compartments, VCN, A1 VM, IAM
infra/workload            the only Terraform the agent can plan
docs/                     architecture and ADRs
```

---

## Real run on Oracle Cloud

I ran the server on my laptop in `MODE=real` against my real OCI account (us-chicago-1), authenticating
with my own API key instead of an instance principal. Risk scoring used the offline stand-in scorer
(`RISK_PROVIDER=mock`), so the risk numbers below come from its heuristics, not from the Ollama model.
Everything else was real: real OCI API calls, real `terraform plan` and `terraform apply`, Postgres-backed
approvals and the audit log.

| Step | Result | Time |
|---|---|---|
| `list_instances` | `[]` | 2,197 ms cold, 667 ms warm |
| `free_tier_usage` | 0 of 2 OCPU, 0 of 12 GB | 647 ms |
| `terraform_plan` (defaults) | "6 to add": VCN, internet gateway, route table, security list, subnet, 1 OCPU / 6 GB VM | 59,852 ms cold (init and provider download), 7,290 ms warm |
| `apply_plan`, plan for 3 OCPU / 18 GB | **DENIED** by R3: "plan would use 3.0 OCPU / 18.0 GB of A1, limit is 2.0 OCPU / 12.0 GB". The model was never asked | 852 ms |
| `apply_plan`, plan with SSH open to `0.0.0.0/0` | **PENDING_APPROVAL**, risk 0.93. I rejected it | 1,006 ms |
| `apply_plan`, default plan | **PENDING_APPROVAL** for low confidence (risk 0.30, confidence 0.30) | 571 ms |
| Approve the default plan at `/approvals` | `terraform apply` created the VCN, gateway, route table, security list and subnet, then OCI returned `500-InternalError, Out of host capacity` for the VM. The gate recorded **FAILED** with the real Terraform error | about 6 s |

After the readings I destroyed the workload network and the bootstrap stack (both compartments, VCN and
IAM policy). Nothing was left running and the run cost $0.

What the run showed:

- **Free A1 capacity is a real constraint.** The bootstrap VM failed with "Out of host capacity" in all
  three Chicago availability domains, at 2 OCPU / 12 GB and at 1 OCPU / 6 GB. That's why
  `availability_domain_index` exists, and why this run used my laptop instead of the VM.
- **A failed apply is recorded, not hidden.** A partial apply leaves real resources behind. The approval
  shows FAILED with the exact Terraform output, so the human knows what exists and what to clean up.
- **The gate couldn't start in real mode at first.** Spring AI's Ollama client pulled the model at startup,
  so with Ollama down the whole server refused to boot. A safety gate that can't start when its least
  trusted part is missing is a bug. The pull strategy is now `never`, a one-off `ollama-pull` compose service
  fetches the model, and a missing model sends requests to a human per request instead.
- **The account limit is far above free tier.** A1 service limits were 41 OCPU / 277 GB per availability
  domain, so OCI wouldn't stop an agent from creating paid capacity. Rule R3 does.

---

## What I learned

**Biggest lesson: the guarantees come from structure, not from the model.** The decision model is the
least trusted part of the system. It only decides *how often a human gets asked*. Every hard guarantee
lives somewhere a prompt can't reach: "runs exactly once" is a compare-and-set update plus a UNIQUE key in
Postgres, "the agent can't approve" is a second credential it never receives, and "data can't be deleted"
is an IAM policy that withholds the permission. If the model is wrong, down or manipulated, the worst case
is an extra approval, not a deleted disk.

**What surprised me: the safe-sounding instincts were the unsafe ones.** My first answer for "when should a
human approve?" was *always*, and my first answer for "the server crashed mid-apply, now what?" was *run it
again*. Both are wrong. Approving everything trains people to click Approve without reading. Re-running
after a crash is a double-execution bug, because you don't know how far the first run got; the fix is to
check the real state of the world and otherwise stop. The screenshot above shows the other surprise: a
risk score of 0.55 sounds like a judgment, but with a confidence of 0.10 it's a coin flip, so it goes to a
human whatever the number says. The real Oracle run added a third: my account's A1 limit is 41 OCPUs per
availability domain, far above the free 2 OCPUs, so the cloud itself would happily bill me. The only thing
between the agent and a bill is rule R3, which I wrote.

**What I'd do differently: measure the model before picking thresholds.** I chose 0.40 risk and 0.70
confidence by reasoning about failure costs, not from data. Building the system exposed an interaction:
with a 0.70 confidence floor, a yes/no probability must be below 0.15 or above 0.85 to count, so any risk
score between those already goes to a human for low confidence. So any risk threshold from 0.15 to 0.85
gives exactly the same outcomes; picking 0.40 rather than 0.70 only changes the reason shown. Two dials looked like more control
and turned out to be one. Next time I'd collect a labelled set of real Terraform
plans first, run the 600M and 2B decision models over it, and set both dials from the
approval-versus-override rates.

**Architecture trade-off: irreversibility protection over automation.** The VM's IAM policy withholds
`INSTANCE_DELETE` and every volume delete, even though rule R1 already blocks those plans. That
belt-and-braces choice has a real cost: the agent can never scale the workload down, a human has to do it
in the OCI console, and teardown has to run from my laptop with my own credentials because the server
isn't allowed to clean up after itself. I accepted that, because the two kinds of mistake aren't
symmetric: an unnecessary manual step costs minutes, and a deleted boot volume can't be undone.

See [LEARNINGS.md](LEARNINGS.md) for concepts, terms and the bugs I hit along the way.
