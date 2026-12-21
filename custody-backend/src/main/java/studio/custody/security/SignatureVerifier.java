package studio.custody.security;

/**
 * Use PlatformJws or supply the agreed platform verifier. Bind the entire SignedRequest
 * to a trusted platform and actor. Check key status, expiry, freshness and
 * replay policy. Return null on invalid proof, throw on transport failure.
 */
@FunctionalInterface
public interface SignatureVerifier {
    Signer verify(SignedRequest request);
}
