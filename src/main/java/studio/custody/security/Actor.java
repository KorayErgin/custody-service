package studio.custody.security;

/** Person is an opaque, issuer-assigned identifier shared by the same human's accounts. */
public record Actor(String firm, String actor, String role, String person) {}
