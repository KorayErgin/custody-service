package studio.custody.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public final class Access {
    record Proof(String digest, long mfaAt, Instant expires) {}
    private final ApplicationEventPublisher events;

    public Access(ApplicationEventPublisher events) { this.events = events; }

    public void checkDecision(String digest, String decision) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        long now = Instant.now().getEpochSecond();
        Actor actor = auth != null && auth.getPrincipal() instanceof Actor a ? a : null;
        if (actor != null && auth.isAuthenticated() && "checker".equals(actor.role())
                && auth.getDetails() instanceof Proof p && now < p.expires().getEpochSecond()
                && p.mfaAt() <= now && p.mfaAt() >= now - 120
                && digest != null && digest.matches("[0-9a-f]{64}")
                && ("approve".equals(decision) || "reject".equals(decision))
                && challenge(digest, decision).equals(p.digest())) return;
        events.publishEvent(new SecurityDenied(actor == null ? "" : actor.firm(),
                actor == null ? "" : actor.actor(), "MFA_REQUIRED", 403));
        throw new AccessDeniedException("MFA_REQUIRED");
    }

    static String challenge(String digest, String decision) {
        String content = "[\"custody-decision-v1\",\"" + digest + "\",\"" + decision + "\"]";
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
