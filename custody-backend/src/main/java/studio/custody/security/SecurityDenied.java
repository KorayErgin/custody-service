package studio.custody.security;

/** Published locally via ApplicationEventPublisher. No token, signature, URI or body. */
public record SecurityDenied(String firm, String actor, String reason, int status) {}
