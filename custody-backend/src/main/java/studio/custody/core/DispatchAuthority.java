package studio.custody.core;
import studio.custody.security.Actor;

/** TODO: revalidate current person and role bindings against the on-prem identity service. */
public interface DispatchAuthority {
    boolean active(Actor actor);
}
