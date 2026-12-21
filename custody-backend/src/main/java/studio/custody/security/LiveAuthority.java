package studio.custody.security;

/** Trusted integration checks jti revocation and current person, role and membership. */
@FunctionalInterface
public interface LiveAuthority {
    boolean active(Actor actor, String tokenId);
}
