# ADR 0003 — Stateless MCP protocol (2026-07-28, "modern")

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

Earlier MCP revisions over Streamable HTTP start with an `initialize` handshake and keep a
session (`Mcp-Session-Id`). That session lives in server memory, so a restart or a second
replica behind a load balancer breaks the client, and sticky sessions are needed.

The MCP 2026-07-28 revision removes the handshake and the session: every request carries the
protocol version and client capabilities. Spring AI 2.1 supports it with
`spring.ai.mcp.server.protocol=MODERN` (built on MCP Java SDK 2.2).

This system is designed to survive restarts (pending approvals, exactly-once execution). A
transport that loses state on restart works against that goal.

## Decision

Serve MCP with `spring.ai.mcp.server.protocol=MODERN`. Tools are stateless request/response;
all durable state (plans, approvals, executions) lives in Postgres, referenced by IDs the agent
passes back (`planHash`, `approvalId`).

## Consequences

- An app restart is invisible to Claude Code: the next tool call just works.
- Horizontal scaling needs no sticky sessions.
- Long-running work (approval, apply) is modelled as "return an id, poll `approval_status`"
  rather than a server-held stream, which fits a human-in-the-loop flow anyway.
- Clients must support the 2026-07-28 revision. If a client does not, we fall back to the
  `STATELESS` Streamable HTTP server type, which is still sessionless; this is a config change.

## Alternatives considered

- **Streamable HTTP with sessions:** rejected. In-memory session state conflicts with restart safety.
- **STDIO:** rejected. Would run the server on the developer's laptop with cloud credentials,
  and the approver UI would need a separate process.
