package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry;

/** Append-only. There is deliberately no update or delete method. */
public interface AuditLog {

    void append(AuditEntry entry);
}
