package studio.custody.vault;

import java.util.UUID;

/** Initiation and authenticated read-only recovery. Domain comes from trusted routing, never from a platform parameter. */
public interface PolicyIntentPort {
    record Receipt(VaultPort.Command command, UUID domain, int status, UUID requestHeader, String body) {
        public UUID verifiedRequest(){
            return Vault143.accepted(status,requestHeader,body).requestId();
        }
        @Override public String toString(){return "Receipt[redacted]";}
    }
    final class Conflict extends RuntimeException {}
    record Recovery(VaultPort.Command command,UUID domain,UUID requestId,UUID intentId){}
    UUID domain(VaultPort.Command command);
    Receipt initiate(VaultPort.Command command,UUID expectedDomain);
    Recovery lookup(VaultPort.Command command,UUID expectedDomain,UUID requestId);
}
