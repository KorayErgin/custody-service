package studio.custody.bff;

/**
 * Implement in the institution's deployment. Validate the opaque, server-issued
 * session, authorize the role, platform and command, then issue a short-lived
 * backend credential bound to the BFF client certificate. Null denies access.
 * No bearer, signing key or identity is provided by the browser.
 */
public interface SessionSigner {
    /** firm is the authorized firm claim of this exact token, from the trusted session. */
    record Proof(String token, String signature, String firm) {
        @Override public String toString(){return "Proof[redacted]";}
    }
    /** Override for single-role sessions. Resolve only from the trusted session, recheck in authorize. */
    default String readRole(String session){return "risk";}
    Proof authorize(String session, String role, String method, String path, String key, byte[] body);
}
