package studio.custody;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Stop before starting pollers if the application identity can also attest its own data. */
@Component
@Profile("prod")
final class RuntimeBoundary implements SmartInitializingSingleton {
    private final JdbcTemplate db;
    RuntimeBoundary(JdbcTemplate db){this.db=db;}
    @Override public void afterSingletonsInstantiated(){verify();}
    void verify(){
        if(!Boolean.TRUE.equals(db.queryForObject("""
            select current_schema()='public' and not pg_is_in_recovery()
              and not has_schema_privilege(current_user,'public','CREATE')
              and not exists (select 1 from pg_roles where rolname=current_user
                  and (rolsuper or rolcreaterole or rolreplication or rolbypassrls))
              and not exists (select 1 from unnest(array['retention_proof','retention_signature','policy','risk_profile',
                  'platform_identity','token_revocation','book_close','book_debit','book_scope','provider_close',
                  'vault_domain']) as t(name)
                  where has_any_column_privilege(current_user,t.name,'INSERT,UPDATE')
                     or has_table_privilege(current_user,t.name,'DELETE,TRUNCATE,TRIGGER'))
              and not has_column_privilege(current_user,'operation','amount','UPDATE')
              and not exists (select 1 from unnest(array['audit_event','audit_receipt','settlement_record',
                   'final_rejection','approval']) as t(name)
                   where has_any_column_privilege(current_user,t.name,'UPDATE')
                      or has_table_privilege(current_user,t.name,'DELETE,TRUNCATE,TRIGGER'))
              and not exists(select 1 from unnest(array['operation','retention_proof','retention_signature','book_result',
                    'audit_event','audit_receipt','settlement_record','book_scope','book_close','provider_close',
                    'book_debit','policy','risk_profile','approval','tenant','platform_identity','token_revocation',
                    'vault_domain','final_rejection']) t(name)
                    where not has_table_privilege(current_user,t.name,'SELECT')
                       or has_table_privilege(current_user,t.name,'DELETE,TRUNCATE,TRIGGER'))
              and not exists(
                  select 1 from (values
                    ('book_result','verify_close'),('book_result','seal_day'),('book_close','seal_day'),
                    ('provider_close','seal_day'),('book_debit','seal_day'),('book_scope','prevent_change'),
                    ('retention_signature','prevent_change'),('retention_proof','prevent_change'),('audit_event','prevent_change'),
                    ('audit_receipt','prevent_change'),('settlement_record','prevent_change'),
                    ('final_rejection','prevent_change')) as required(rel,trig)
                  where not exists(select 1 from pg_trigger g
                    where g.tgrelid=to_regclass('public.'||required.rel) and g.tgname=required.trig
                      and g.tgenabled in ('O','A')))
            """,Boolean.class)))throw new IllegalStateException("Database runtime boundary not met");
    }
}
