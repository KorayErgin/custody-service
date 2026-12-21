package studio.custody.security;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import studio.custody.core.DispatchAuthority;

/** Optional local directory. Its administration is deliberately outside this API. */
@Component
@ConditionalOnProperty(name="custody.identity.registry",havingValue="true")
public final class RegistryAuthority implements LiveAuthority, DispatchAuthority {
    private final JdbcTemplate db;
    private final Clock clock;
    public RegistryAuthority(JdbcTemplate db, Clock clock){this.db=db;this.clock=clock;}
    @Override public boolean active(Actor a,String tokenId){
        if(tokenId==null || tokenId.isBlank()) return false;
        return matches(a,tokenId);
    }
    @Override public boolean active(Actor a){return matches(a,"");}
    private boolean matches(Actor a,String tokenId){
        return db.queryForObject("""
            select count(*) from platform_identity i where i.firm=? and i.actor=? and i.person=?
              and i.role_name=? and i.active_until>?
              and not exists(select 1 from token_revocation r where r.firm=i.firm and r.token_id=?)
            """,Integer.class,a.firm(),a.actor(),a.person(),a.role(),clock.instant().getEpochSecond(),tokenId)==1;
    }
}
