package studio.custody.vault;

import java.util.UUID;

/** Trusted adapter for a domain-scoped FIRST intent only. Never execute a global ticker deletion.
 * Map the approved payload to an institution-approved template. Enforce remote zero exposure
 * atomically on removal. Only return a verified request receipt matching this command UUID.
 * lookup is read-only and must never recreate an intent. */
public interface AssetIntentPort {
    record Receipt(VaultPort.Command command, UUID requestId, int httpStatus){}
    Receipt create(VaultPort.Command command);
    Receipt lookup(VaultPort.Command command);
}
