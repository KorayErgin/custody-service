package studio.custody.core;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import studio.custody.security.Actor;
import static studio.custody.core.Ledger.require;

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
        require(covered(l,wallet,c),409,"BOOK_HOLD");
    }
    private static boolean covered(Ledger l,String wallet,Cut c){
        if(l.fourWay && l.db.queryForObject("select count(*) from custody_close_required where wallet=? and start_day<=?",
            Integer.class,wallet,c.next)!=1)return false;
        return !splitHistory(l,wallet);
    }

    // Pre-upgrade single-wallet closes may have sealed just one leg. Never
    // release that wallet merely because its own last MATCH is up to date.
    private static boolean splitHistory(Ledger l,String wallet){
        return l.db.queryForObject("""
            select exists(
              select 1 from rebalance_credit x
              join operation o on o.id=x.operation_id
              left join book_result src on src.wallet=o.wallet and src.business_day=x.business_day and src.reason='MATCH'
              left join book_result dst on dst.wallet=x.target_wallet and dst.business_day=x.business_day and dst.reason='MATCH'
              where (o.wallet=? or x.target_wallet=?) and
                ((src.wallet is null and dst.wallet is not null) or (dst.wallet is null and src.wallet is not null))
            )
            """,Boolean.class,wallet,wallet);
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
                    run(new Actor(firm,"books","risk","system"),id);
                }catch(RuntimeException failure){
                    org.slf4j.LoggerFactory.getLogger(DailyBooks.class).error("Daily reconciliation failed for wallet {}",id);
                }
            }
        }
    }
    // One day per transaction, sequential across replicas under tenant lock.
    com.fasterxml.jackson.databind.JsonNode run(Actor a,String wallet){
        require(l.booksEnabled,409,"BOOKS_DISABLED");
        require("risk".equals(a.role()),403,"ROLE");
        return l.tx.execute(tx->{
            l.lock(a.firm());
            var start=l.wallet(a.firm(),wallet,l.get(a.firm(),wallet,"wallet").network());
            Cut c=cut(l,wallet);
            LocalDate now=today(l);
            if(c==null || c.next.isAfter(now)){
                save(a,wallet,now.minusDays(1),new Outcome("SCOPE_REQUIRED"));
            }else if(c.next.isBefore(now)){
                closeGroup(a,start,c.next);
            }
            return status(wallet);
        });
    }

    // Validate the full connected component before sealing anything. A chain
    // A -> B -> C or a cycle is one close, with no recursive transactions.
    private void closeGroup(Actor a,Ledger.Op start,LocalDate day){
        var pending=new TreeSet<String>();
        var ready=new TreeMap<String,Outcome>();
        pending.add(start.id());
        while(!pending.isEmpty()){
            String wallet=pending.pollFirst();
            if(ready.containsKey(wallet))continue;
            l.wallet(a.firm(),wallet,start.network());
            Cut c=cut(l,wallet);
            Outcome o=c!=null && day.equals(c.next) && !splitHistory(l,wallet)
                ?compare(wallet,c,pending):new Outcome("REBALANCE_UNMATCHED");
            if(!"MATCH".equals(o.reason)){
                save(a,start.id(),day,wallet.equals(start.id())?o:new Outcome("REBALANCE_UNMATCHED"));
                return;
            }
            ready.put(wallet,o);
        }
        ready.forEach((wallet,outcome)->save(a,wallet,day,outcome));
    }
    private void save(Actor a,String wallet,LocalDate day,Outcome o){
        var before=l.db.queryForList("select reason from book_result where wallet=? and business_day=?",String.class,wallet,day);
        if(before.contains(o.reason) && o.reason.equals("SCOPE_REQUIRED"))return;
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
    }
    com.fasterxml.jackson.databind.JsonNode status(String wallet){
        Cut c=cut(l,wallet);
        var node=l.json.createObjectNode().put("wallet",wallet).put("enabled",l.booksEnabled)
            .put("current",l.booksEnabled && c!=null && c.next.equals(today(l)) && covered(l,wallet,c));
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

    private Outcome compare(String wallet,Cut c,Set<String> peers){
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
        if(!matchedTransfers(wallet,c.next,boundary,peers))return new Outcome("REBALANCE_UNMATCHED");
        BigInteger expected=c.opening.add(p.credits).subtract(totals.spent);
        boolean ok=expected.equals(p.closing) && expected.equals(p.units)
            && (p.version>c.version || p.credits.signum()==0);
        String evidence=p.book+p.provider;
        boolean mandatory=l.db.queryForObject("select count(*) from custody_close_required where wallet=? and start_day<=?",
            Integer.class,wallet,c.next)>0;
        if(l.fourWay || mandatory || l.db.queryForObject("select count(*) from custody_close where wallet=? and business_day=?",
                Integer.class,wallet,c.next)>0){
            var sources=l.db.query("""
                select source_name,units,cut_version,evidence_digest from custody_close
                where wallet=? and business_day=? order by source_name
                """,(r,i)->new External(r.getString(1),r.getBigDecimal(2).toBigIntegerExact(),r.getLong(3),r.getString(4)),wallet,c.next);
            if(sources.size()!=2)return new Outcome("SOURCE_MISSING",expected,p.units,p.version,null);
            var digests=new java.util.HashSet<>(java.util.List.of(p.book,p.provider));
            // The v2 preimage also forms a database constraint. Preserve V15 for two-source cuts.
            evidence="v2|"+wallet+"|"+c.next+"|"+p.version+"|BOOK="+p.book+"|PROVIDER="+p.provider;
            sources.sort(java.util.Comparator.comparing(External::source));
            for(var row:sources){
                if(row.version!=p.version || !row.digest.matches("[a-f0-9]{64}") || !digests.add(row.digest))
                    return new Outcome("BAD_EVIDENCE",expected,p.units,p.version,null);
                if(!expected.equals(row.units))ok=false;
                evidence+="|"+row.source+"="+row.digest;
            }
        }
        return new Outcome(ok?"MATCH":"BALANCE_MISMATCH",expected,p.units,p.version,Ledger.hash(evidence));
    }
    // The collector supplies one immutable receipt per move. Both sides must agree on
    // the UTC cut. A delayed leg remains a visible exception instead of an inferred credit.
    private boolean matchedTransfers(String wallet,LocalDate day,long boundary,Set<String> peers){
        if(l.db.queryForObject("""
            select count(*) from rebalance_order r
              join operation o on o.firm=r.firm and o.id=r.operation_id
              left join settlement_record s on s.operation_id=o.id
              left join book_debit d on d.operation_id=o.id
            where r.target_wallet=? and (
                (o.state='UNKNOWN' and coalesce(o.dispatched,o.created)<?)
                or (o.state='SETTLED' and s.recorded_at<? and (d.operation_id is null or d.business_day>?)))
            """,Long.class,wallet,boundary,boundary,day)>0)return false;
        var legs=l.db.query("""
            select o.payload,r.target_wallet,d.wallet,
              case when x.evidence_digest not in (b.evidence_digest,p.evidence_digest)
                  and b.credits>=(select sum(z.amount) from rebalance_credit z
                                 where z.target_wallet=r.target_wallet and z.business_day=d.business_day)
                then x.evidence_digest end as proof
            from book_debit d join operation o on o.id=d.operation_id
              join rebalance_order r on r.firm=o.firm and r.operation_id=d.operation_id
              left join rebalance_credit x on x.operation_id=d.operation_id and x.target_wallet=r.target_wallet
                and x.business_day=d.business_day and o.wallet=d.wallet and o.kind='transfer' and o.state='SETTLED'
                and x.digest=o.digest and d.digest=o.digest and x.amount=o.amount and d.amount=o.amount
                and x.evidence_digest<>o.digest
              left join book_close b on b.wallet=r.target_wallet and b.business_day=d.business_day
              left join provider_close p on p.wallet=b.wallet and p.business_day=b.business_day
                and p.units=b.closing and p.provider_version=b.provider_version
            where d.business_day=? and (d.wallet=? or r.target_wallet=?)
            """,(rs,i)->{
                String proof=rs.getString("proof");
                String target=rs.getString("target_wallet");
                if(proof==null || !proof.matches("[a-f0-9]{64}") ||
                    !target.equals(l.parse(rs.getString("payload")).path("targetWallet").asText()))return null;
                return wallet.equals(target)?rs.getString("wallet"):target;
            },day,wallet,wallet);
        for(String peer:legs){
            if(peer==null || peer.equals(wallet))return false;
            peers.add(peer);
        }
        return l.db.queryForObject("""
            select count(*) from rebalance_credit x
              left join rebalance_order r on r.operation_id=x.operation_id and r.target_wallet=x.target_wallet
              left join book_debit d on d.operation_id=r.operation_id and d.business_day=x.business_day
            where x.target_wallet=? and x.business_day=? and d.operation_id is null
            """,Long.class,wallet,day)==0;
    }
    private record External(String source,BigInteger units,long version,String digest){}
    private record Totals(long count,BigInteger spent,long valid) {}
}
