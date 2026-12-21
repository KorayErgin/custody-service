package studio.custody;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import studio.custody.security.Actor;
import static studio.custody.Ledger.require;

@Component
final class DailyBooks {
    private final Ledger l;
    DailyBooks(Ledger ledger){l=ledger;}

    private record WalletKey(String id,String firm) {}
    private record Cut(LocalDate next,BigInteger opening,long version) {}
    private record Pair(BigInteger closing,BigInteger credits,long version,String book,
                        BigInteger units,long observed,String provider) {}
    private record Outcome(String reason,BigInteger expected,BigInteger actual,Long version,String evidence) {
        Outcome(String reason){this(reason,null,null,null,null);}
    }
    private static LocalDate today(Ledger l){return LocalDate.now(l.clock.withZone(ZoneOffset.UTC));}

    // An opening cut is provisioned once, after resolving pre-migration commands.
    private static Cut cut(Ledger l,String wallet){
        return l.db.query("""
            select s.start_day,s.opening,s.start_version,r.business_day,r.actual,r.provider_version
            from book_scope s left join book_result r on r.wallet=s.wallet and r.reason='MATCH'
            where s.wallet=? order by r.business_day desc limit 1
            """,(rs,i)->rs.getDate(4)==null
                ?new Cut(rs.getObject(1,LocalDate.class),rs.getBigDecimal(2).toBigIntegerExact(),rs.getLong(3))
                :new Cut(rs.getObject(4,LocalDate.class).plusDays(1),rs.getBigDecimal(5).toBigIntegerExact(),rs.getLong(6)),
            wallet).stream().findFirst().orElse(null);
    }
    static void verifyBalance(Ledger l,String wallet,long version,BigInteger units){
        if(!l.booksEnabled)return;
        Cut c=cut(l,wallet);
        require(c!=null && (version>c.version || (version==c.version && units.equals(c.opening))),
            503,"BALANCE_UNVERIFIED");
    }
    static void verifySettlement(Ledger l,String wallet,long version){
        if(!l.booksEnabled)return;
        Cut c=cut(l,wallet);
        require(c!=null && version>c.version,409,"BOOK_VERSION_CONFLICT");
    }
    static void guard(Ledger l,String wallet){
        if(!l.booksEnabled)return;
        Cut c=cut(l,wallet);
        require(c!=null && c.next.equals(today(l)),409,"BOOK_HOLD");
    }

    @Scheduled(initialDelay=30000,fixedDelay=60000)
    public void scan(){
        if(!l.booksEnabled)return;
        String cursor="";
        while(true){
            var ids=l.db.query("""
                select id,firm from operation where kind='wallet' and state='ACTIVE' and id>?
                order by id limit 100
                """,(rs,i)->new WalletKey(rs.getString(1),rs.getString(2)),cursor);
            if(ids.isEmpty())return;
            for(var key:ids){
                String id=key.id,firm=key.firm;
                cursor=id;
                try {
                    l.tx.executeWithoutResult(t->{l.lock(firm); run(new Actor(firm,"books","risk","system"),id);});
                }catch(RuntimeException failure){
                    org.slf4j.LoggerFactory.getLogger(DailyBooks.class).error("Daily reconciliation failed for wallet {}",id);
                }
            }
        }
    }
    // One day per transaction, sequential across replicas under tenant lock.
    com.fasterxml.jackson.databind.JsonNode run(Actor a,String wallet){
        require(l.booksEnabled,409,"BOOKS_DISABLED");
        l.wallet(a.firm(),wallet,l.get(a.firm(),wallet,"wallet").network());
        Cut c=cut(l,wallet);
        LocalDate now=today(l);
        if(c!=null && c.next.equals(now))return status(wallet);
        LocalDate day=c==null || c.next.isAfter(now)?now.minusDays(1):c.next;
        Outcome o=c==null || c.next.isAfter(now)?new Outcome("SCOPE_REQUIRED"):compare(wallet,c);
        var before=l.db.queryForList("select reason from book_result where wallet=? and business_day=?",String.class,wallet,day);
        if(before.contains(o.reason) && o.reason.equals("SCOPE_REQUIRED"))return status(wallet);
        if(before.isEmpty()){
            l.db.update("insert into book_result values(?,?,?,?,?,?,?,?)",wallet,day,o.reason,o.expected,o.actual,o.version,l.now(),o.evidence);
        }else{
            require(!before.contains("MATCH"),409,"CUT_CONFLICT");
            l.db.update("""
                update book_result set reason=?,expected=?,actual=?,provider_version=?,checked_at=?,evidence=?
                where wallet=? and business_day=?
                """,o.reason,o.expected,o.actual,o.version,l.now(),o.evidence,wallet,day);
        }
        if(!before.contains(o.reason))l.audit(a,o.reason.equals("MATCH")?"BOOK_MATCH":"BOOK_BREAK",wallet,day+"/"+o.reason);
        return status(wallet);
    }
    com.fasterxml.jackson.databind.JsonNode status(String wallet){
        Cut c=cut(l,wallet);
        var node=l.json.createObjectNode().put("wallet",wallet).put("enabled",l.booksEnabled)
            .put("current",l.booksEnabled && c!=null && c.next.equals(today(l)));
        if(c!=null)node.put("next_day",c.next.toString());
        l.db.query("""
            select business_day,reason,expected,actual,checked_at from book_result
            where wallet=? order by business_day desc limit 1
            """,rs->{
                node.put("day",rs.getDate(1).toString()).put("reason",rs.getString(2))
                    .put("expected_atomic",rs.getString(3)).put("provider_atomic",rs.getString(4))
                    .put("checked_at",rs.getLong(5));
            },wallet);
        return node;
    }

    private Outcome compare(String wallet,Cut c){
        var pairs=l.db.query("""
            select b.closing,b.credits,b.provider_version,b.evidence_digest,p.units,p.provider_version,p.evidence_digest
            from book_close b join provider_close p on p.wallet=b.wallet and p.business_day=b.business_day
            where b.wallet=? and b.business_day=?
            """,(r,i)->new Pair(r.getBigDecimal(1).toBigIntegerExact(),r.getBigDecimal(2).toBigIntegerExact(),
                r.getLong(3),r.getString(4),r.getBigDecimal(5).toBigIntegerExact(),r.getLong(6),r.getString(7)),wallet,c.next);
        if(pairs.isEmpty())return new Outcome("CLOSE_MISSING");
        var p=pairs.getFirst();
        if(p.observed!=p.version || p.version<c.version || !p.book.matches("[0-9a-f]{64}")
            || !p.provider.matches("[0-9a-f]{64}") || p.book.equals(p.provider))
            return new Outcome("BAD_EVIDENCE");
        long boundary=c.next.plusDays(1).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        if(l.db.queryForObject("""
            select count(*) from operation where wallet=? and kind='transfer' and state='UNKNOWN'
            and coalesce(dispatched,created)<?
            """,Long.class,wallet,boundary)>0)return new Outcome("UNRESOLVED");
        if(l.db.queryForObject("""
            select count(*) from settlement_record s join operation o on o.id=s.operation_id
            where o.wallet=? and s.recorded_at<? and s.settlement_version>?
            """,Long.class,wallet,boundary,p.version)>0)return new Outcome("STALE_CLOSE");
        var totals=l.db.queryForObject("""
            select count(*),coalesce(sum(o.amount+d.actual_fee),0),
                count(case when d.digest=o.digest and d.amount=o.amount and d.actual_fee<=o.fee then 1 end)
            from operation o join settlement_record s on s.operation_id=o.id
            left join book_debit d on d.operation_id=o.id and d.wallet=o.wallet and d.business_day=?
            where o.wallet=? and o.kind='transfer' and o.state='SETTLED'
              and s.settlement_version>? and s.settlement_version<=?
            """,(r,i)->new Totals(r.getLong(1),r.getBigDecimal(2).toBigIntegerExact(),r.getLong(3)),
            c.next,wallet,c.version,p.version);
        long debits=l.db.queryForObject("select count(*) from book_debit where wallet=? and business_day=?",
            Long.class,wallet,c.next);
        if(totals.valid!=totals.count || totals.count!=debits)return new Outcome("DEBIT_MISMATCH");
        BigInteger expected=c.opening.add(p.credits).subtract(totals.spent);
        boolean ok=expected.equals(p.closing) && expected.equals(p.units)
            && (p.version>c.version || p.credits.signum()==0);
        return new Outcome(ok?"MATCH":"BALANCE_MISMATCH",expected,p.units,p.version,Ledger.hash(p.book+p.provider));
    }
    private record Totals(long count,BigInteger spent,long valid) {}
}
