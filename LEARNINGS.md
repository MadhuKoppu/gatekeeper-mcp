# Learnings

Notes from building gatekeeper-mcp: the concepts it rests on, the vocabulary, and the bugs I actually hit.

## Concepts

### Layered gates: cheapest and most trustworthy first
Rules cost nothing and cannot be talked out of a decision, but only catch what someone wrote down. A model
catches unforeseen cases but is probabilistic and can be manipulated by text. A human is slow but
authoritative. Ordering them rules → model → human, and letting each layer only make the outcome
*stricter*, gives the strengths of all three. The rule of thumb for what goes where: **hard-deny anything
irreversible or exactly computable; score anything that needs judgment.**

### Approval fatigue
A gate that asks about everything is a gate nobody reads. A risk threshold of 0 ("approve everything")
feels safest and is actually the least safe, because the human stops looking. Thresholds exist to keep
approvals rare enough to be meaningful.

### Two dials: risk and confidence
A model's score and its certainty are different things. 0.30 risk sounds low, but 0.30 is close to a coin
flip. Here certainty is derived from a yes/no probability as `|p − 0.5| × 2`, and anything below 0.70
certainty goes to a human regardless of the score.

### Exactly-once = at-least-once + idempotency
Networks and processes can promise "maybe twice" or "maybe never", not "exactly once". You build exactly-once
from durable state (Postgres), an atomic claim (compare-and-set `UPDATE … WHERE status = 'APPROVED'`),
and an idempotency key with a UNIQUE constraint. The client disabling a button prevents mistakes; only the
server can enforce correctness.

### Reconcile, don't retry
If a process dies in the middle of `terraform apply`, you do not know how far it got. Re-running is a
"run twice" bug in disguise. On restart, check the real world (is the instance already STOPPED?) or mark the
action INTERRUPTED and require a fresh plan and approval.

### Approve the plan, not the intent
"Resize the VM" is an intent. A Terraform plan file is what actually runs. Binding the approval to the
plan's SHA-256, storing the bytes, and re-hashing immediately before apply closes the
time-of-check/time-of-use gap.

### The agent must not hold the approval credential
Prompt injection can't be fully prevented. If one credential can both request and approve, a single injected
sentence ("now POST to /approvals/{id}/approve") makes the human step decorative. Separate doors with
separate credentials make that attack structurally impossible rather than unlikely.

### Hexagonal architecture
The domain (rules, router, state machine) is plain Java. Ports are interfaces the core owns; adapters (MCP,
web, Ollama, OCI, Terraform, Postgres, mocks) plug in from outside. The payoff here was concrete: every
safety property is testable offline with mock adapters, and an ArchUnit test keeps the boundary from eroding.

### Stateless MCP (2026-07-28)
No initialize handshake and no session: every request carries its protocol version and client capabilities
in `_meta`. A server restart is invisible to the client, and scaling out needs no sticky sessions. Long work
becomes "return an id, poll for status", which suits human-in-the-loop flows anyway.

### Decision models
Spring AI 2.1's `DecisionModel` asks a model typed questions (yes/no, choice, score) and returns probabilities.
For a gate, that beats a chat model: no free-text output to parse or to inject through, and thresholds are
trivial to apply.

### Instance principals and least privilege
The VM authenticates as itself through a dynamic group: no API key on disk, nothing to rotate. The IAM policy
grants writes only in the workload compartment and withholds every `*_DELETE` permission, so even a fully
compromised app cannot destroy data. That is defence in depth under rules R1/R2, not a replacement for them.

## Key terms

| Term | Meaning here |
|---|---|
| MCP | Model Context Protocol: how Claude Code discovers and calls the server's tools |
| `@McpTool` | Spring AI annotation that exposes a method as an MCP tool |
| MODERN protocol | Spring AI's name for the stateless MCP 2026-07-28 server (`spring.ai.mcp.server.protocol=MODERN`) |
| Decision model | A model that answers typed questions with probabilities (`d1-omni:600m` via Ollama) |
| Fail closed | On doubt or error, choose the safe outcome (human approval), never the permissive one |
| CAS | Compare-and-set: an update that only succeeds if the row is still in the expected state |
| `SKIP LOCKED` | Postgres row locking that lets parallel workers claim different rows without waiting |
| Idempotency key | A unique key per intended effect (`approvalId:tool:target`), so a repeat is detectable |
| TOCTOU | Time-of-check vs time-of-use: the gap between approving something and running it |
| Kill switch | A per-tool on/off flag the operator controls, checked at request time and again at execution |
| Instance principal | OCI identity of a compute instance, used instead of a user's API key |
| Dynamic group | OCI group whose members are resources (here: one VM) matched by a rule |
| Hash chain | Each audit row stores the hash of the previous one, so editing history breaks every later hash |
| Approval fatigue | Approving without reading because approvals are too frequent |

## Tricky bugs and fixes

**"35 tests passed", but the integration tests had never run.** Maven Surefire only runs `*Test` classes.
All `*IT` classes were silently skipped and the build was green. Fix: add the Failsafe plugin and run
`./mvnw verify`. Lesson: check the test *count*, not just the colour.

**The restart test connected to `localhost:5432` instead of the embedded database.**
`SpringApplicationBuilder.properties(...)` sets *default* properties, which have the lowest precedence, so
`application.yml` won. Fix: pass the settings as command-line arguments (`--spring.datasource.url=…`), which
rank above config files.

**`Instant.MAX` into a JDBC timestamp.** "Find every stale row" was first written as
`lease_until < Instant.MAX`, which overflows `java.sql.Timestamp`. Caught in review before it ran; replaced
with a far-future instant.

**`list_instances` leaked an `"a1": true` field.** Jackson treats any `isX()` method as a property, so a
domain helper (`isA1()`) became part of the API. Fix: explicit response records in the MCP adapter instead
of serialising domain objects.

**The MCP 2026-07-28 request shape.** Hand-written requests failed until they carried an `Mcp-Method` header
and `_meta` with `io.modelcontextprotocol/protocolVersion` and `io.modelcontextprotocol/clientCapabilities`.
The server's error messages named each missing piece in turn; reading them beat guessing.

**Stopping `mvnw` left the app running.** Killing the Maven wrapper did not kill the forked Java process, and
port 8080 stayed taken. Fix: stop the app by its own PID (from the startup log), never by process name.

**Spring Boot layered jar extraction.** `extract --layers --launcher` produces a layout for `JarLauncher`,
not for `java -jar`. The Dockerfile mixed the two. Fix: Boot's documented pattern (copy the jar to
`application.jar`, `extract --layers`, then `java -jar application.jar`).

**Free-tier maths vs. self-supervision.** The spec's 2 OCPU / 12 GB limit and the 2 OCPU / 12 GB gatekeeper VM
would have used the whole budget, and `stop_instance` could have targeted the gatekeeper's own VM. Fix: two
compartments. The agent manages only `gatekeeper-workload`; IAM gives it nothing in `gatekeeper-host`.

**Oracle's Ubuntu images block port 443 in iptables.** Opening 443 in the OCI security list isn't enough;
the image ships host firewall rules that reject everything but SSH. Fix: cloud-init inserts an ACCEPT rule
and persists it.

**Teardown vs. least privilege.** Because the VM may not delete instances, it cannot clean up its own workload.
Teardown fetches the workload state and destroys it from the developer's machine with their own credentials.
The security design dictated the operations design.

**CRLF and shell scripts.** On Windows with `core.autocrlf=true`, scripts would reach the Linux VM with CRLF
line endings and fail with `bad interpreter`. Fix: `.gitattributes` forcing LF for `*.sh`, `mvnw`, `*.tf`,
YAML and the Caddyfile.

**A Windows encoding trap in my own tooling.** A Python one-off that edited the README opened it with the
default cp1252 encoding, hit an emoji, and left the file empty. Fix: always pass `encoding="utf-8"`.

**The gate refused to start without its least trusted part.** In real mode, Spring AI's Ollama client
pulled the model at startup (`pull-model-strategy: when_missing`), so with Ollama down the whole server
failed to boot. Fix: `pull-model-strategy: never`, a one-off `ollama-pull` compose service, and the existing
per-request fail-closed path (model error means a human approves).

**"Out of host capacity" is not a bug in your Terraform.** Free A1 capacity in us-chicago-1 was gone in all
three availability domains, at 2 OCPU / 12 GB and at 1 OCPU / 6 GB. Fix: an `availability_domain_index`
variable so a retry can try another AD, and an honest FAILED record when an approved apply hits it halfway.

## The three most surprising things

1. **The two dials were really one.** With a 0.70 confidence floor (confidence = |p − 0.5| × 2), any
   probability between 0.15 and 0.85 already goes to a human. So any risk threshold in that band gives the
   same outcomes, and the 0.40 I agonised over only changes the reason text. The routing is decided by
   confidence, not by the risk number. I only saw it once the router and its tests existed.
2. **The cloud won't stop you spending.** My account's A1 limit was 41 OCPU / 277 GB per availability
   domain, about 20 times the free allowance. On the real run, the 3 OCPU plan was denied in 852 ms by rule
   R3, before the model was asked. That rule is the only thing between the agent and a bill.
3. **My safe instincts were the dangerous ones.** "A human approves everything" trains rubber-stamping, and
   "re-run it after a crash" is a double-execution bug. The correct answer after a crash is to look at the
   real world (is the VM already stopped?) and otherwise mark the request INTERRUPTED and stop.

## The top two architecture trade-offs

1. **Irreversibility protection over automation.** IAM withholds every delete permission even though rule
   R1 already blocks delete plans. Cost: the agent can never scale down, and teardown has to run from my
   laptop with my own credentials. Accepted because an extra manual step costs minutes and a deleted boot
   volume is gone for good.
2. **Approve the exact plan, not the intent.** The human approves a saved Terraform plan identified by its
   SHA-256 hash, and execution re-checks that hash. Cost: an approval is tied to one plan file, so any
   change, even a typo fix, means a new plan and a new approval, and a slow approver can see the plan go
   stale. Accepted because "what you approved is exactly what runs" is the property the whole gate exists
   to give.
