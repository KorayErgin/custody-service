package studio.custody.security;

public record SignedRequest(String method, String rawPath, String query, String contentType,
                            String idempotencyKey, byte[] body, String signature) {
    public SignedRequest { body = body.clone(); }
    @Override public byte[] body() { return body.clone(); }
    @Override public String toString() { return "SignedRequest[redacted]"; }
}
