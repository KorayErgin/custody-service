package studio.custody.core;

import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/** Call under the same tenant lock as reservation or dispatch. All values are atomic units. */
final class BehaviorRisk {
    private BehaviorRisk() {}
    private record Profile(long revision,int actorMax,int splitCount,int medianMultiple,
                           int madMultiple,int minSamples,boolean protectDestination) {
        String fingerprint(){
            if(revision==0)return "default-v1";
            return Ledger.hash("risk-v2|"+revision+"|"+actorMax+"|"+splitCount+"|"+medianMultiple+
                "|"+madMultiple+"|"+minSamples+"|"+protectDestination);
        }
    }
    private static final Profile DEFAULT=new Profile(0,5,3,5,0,9,false);
    private record Batch(long count,BigInteger sum) {}

    private static Profile profile(Ledger l,String firm,String network){
        var rows=l.db.query("""
            select revision,actor_max,split_count,median_multiple,mad_multiple,min_samples,protect_destination
            from risk_profile where firm=? and network=?
            """,(rs,i)->{
                var p=new Profile(rs.getLong(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),
                                  rs.getInt(6),rs.getBoolean(7));
                Ledger.require(!rs.wasNull() && p.revision()>0 && p.actorMax()>=1 && p.actorMax()<=1000
                    && p.splitCount()>=2 && p.splitCount()<=100 && p.medianMultiple()>=2 && p.medianMultiple()<=100
                    && p.madMultiple()>=1 && p.madMultiple()<=100 && p.minSamples()>=5 && p.minSamples()<=51,
                    409,"ANOMALY_CONFIG");
                return p;
            },firm,network);
        Ledger.require(!l.booksEnabled || !rows.isEmpty(),409,"ANOMALY_CONFIG");
        return rows.isEmpty()?DEFAULT:rows.getFirst();
    }

    static void check(Ledger l,String firm,String network,String wallet,String actor,BigInteger total,String exclude){
        check(l,firm,network,wallet,actor,total,exclude,null,0,exclude.isEmpty()?null:"default-v1");
    }

    static String check(Ledger l,String firm,String network,String wallet,String actor,BigInteger total,
                        String exclude,String address,long revision,String expected){
        return check(l,firm,network,wallet,actor,total,exclude,address,revision,expected,"cold");
    }
    static String check(Ledger l,String firm,String network,String wallet,String actor,BigInteger total,
                        String exclude,String address,long revision,String expected,String mode){
        var p=profile(l,firm,network);
        String token=p.fingerprint();
        Ledger.require(exclude.isEmpty() || token.equals(expected),409,"ANOMALY_PROFILE_CHANGED");
        long now=l.now();
        String time=exclude.isEmpty()?"created":"dispatched";
        String window=" from operation where firm=? and network=? and kind='transfer' and id<>? "
                +"and "+time+">? and "+time+"<=? ";
        long prior=l.db.queryForObject("select count(*)"+window+"and maker=?",
                Long.class,firm,network,exclude,now-300,now,actor);
        Ledger.require(prior<p.actorMax(),409,"ANOMALY_ACTOR_RATE");

        var batch=l.db.queryForObject("select count(*),coalesce(sum(amount+fee),0)"+window
                +"and wallet=? and state not in ('EXPIRED','REJECTED')",
                (rs,i)->new Batch(rs.getLong(1),rs.getBigDecimal(2).toBigIntegerExact()),
                firm,network,exclude,now-600,now,wallet);
        if(batch.count()+1>=p.splitCount()){
            Ledger.require(batch.sum().add(total).compareTo(l.policy(firm,network,mode).singleLimit().min(l.policy(firm,network).singleLimit()))<=0,
                    409,"ANOMALY_SPLIT");
        }

        if(p.protectDestination()){
            var ids=l.db.queryForList("""
                select id from operation where firm=? and network=? and wallet=? and kind='transfer'
                  and state='SETTLED' and dispatched<=? and id<>?
                order by dispatched desc,id desc limit 1
                """,String.class,firm,network,wallet,now,exclude);
            Ledger.require(!ids.isEmpty(),409,"ANOMALY_NO_DESTINATION_HISTORY");
            var previous=l.parse(l.get(firm,ids.getFirst(),"transfer").payload());
            var rev=previous.path("revision");
            Ledger.require(address!=null && Objects.equals(address,previous.path("address").textValue())
                && revision>0 && rev.isIntegralNumber() && rev.canConvertToLong() && rev.longValue()==revision,
                409,"ANOMALY_DESTINATION");
        }

        var history=l.db.query("""
            select amount+fee from operation
            where firm=? and network=? and wallet=? and kind='transfer' and state='SETTLED'
              and id<>? and dispatched>? and dispatched<=?
            order by dispatched desc,id desc limit 55
            """,(rs,i)->rs.getBigDecimal(1).toBigIntegerExact(),
            firm,network,wallet,exclude,now-30L*86400,now);
        var values=history.subList(0,Math.min(51,history.size()));
        if(values.size()<p.minSamples())return token;
        BigInteger m2=twiceMedian(values);
        BigInteger x2=total.shiftLeft(1);
        Ledger.require(x2.compareTo(m2.multiply(BigInteger.valueOf(p.medianMultiple())))<=0,409,"ANOMALY_AMOUNT");
        if(p.madMultiple()>0){
            // Distances are doubled. The median of these yields 4*MAD without rounding.
            BigInteger mad4=scale4(values,m2);
            Ledger.require(x2.subtract(m2).shiftLeft(1).compareTo(
                mad4.multiply(BigInteger.valueOf(p.madMultiple())))<=0,409,"ANOMALY_DEVIATION");
            drift(history,total,p.minSamples());
            smallSeries(l,firm,network,wallet,total,exclude,now,window,p);
        }
        return token;
    }

    private static BigInteger scale4(List<BigInteger> sample,BigInteger median2){
        var distances=sample.stream().map(v->v.shiftLeft(1).subtract(median2).abs()).toList();
        return twiceMedian(distances).max(BigInteger.valueOf(4));
    }

    // One-sided bounded CUSUM. The five observations under review are not in the baseline.
    private static void drift(List<BigInteger> history,BigInteger total,int minimum){
        if(history.size()<minimum+4)return;
        var reference=history.subList(4,history.size());
        BigInteger center4=twiceMedian(reference).shiftLeft(1);
        BigInteger scale=scale4(reference,center4.shiftRight(1));
        BigInteger cap=scale.multiply(BigInteger.TWO);
        BigInteger score=BigInteger.ZERO;
        for(int i=3;i>=-1;i--){
            BigInteger x=i<0?total:history.get(i);
            BigInteger increment=x.shiftLeft(2).subtract(center4).subtract(scale).min(cap);
            score=score.add(increment).max(BigInteger.ZERO);
            // A normal or lower candidate must remain possible even after prior elevated activity.
            if(i<0 && increment.signum()>0)
                Ledger.require(score.compareTo(scale.multiply(BigInteger.valueOf(5)))<=0,409,"ANOMALY_DRIFT");
        }
    }

    private static void smallSeries(Ledger l,String firm,String network,String wallet,BigInteger total,
                                    String exclude,long now,String window,Profile p){
        // Use a disjoint baseline so a burst cannot immediately lower its own threshold.
        var reference=l.db.query("""
            select amount+fee from operation
            where firm=? and network=? and wallet=? and kind='transfer' and state='SETTLED'
              and id<>? and dispatched>? and dispatched<=?
            order by dispatched desc,id desc limit 51
            """,(rs,i)->rs.getBigDecimal(1).toBigIntegerExact(),
            firm,network,wallet,exclude,now-30L*86400,now-3600);
        if(reference.size()<p.minSamples())return;
        BigInteger ceiling=twiceMedian(reference).shiftRight(2);
        if(total.compareTo(ceiling)>0)return;
        long prior=l.db.queryForObject("select count(*)"+window+
            "and wallet=? and state not in ('EXPIRED','REJECTED') and amount+fee<=?",
            Long.class,firm,network,exclude,now-3600,now,wallet,ceiling);
        Ledger.require(prior+1<Math.max(4,p.splitCount()),409,"ANOMALY_SMALL_SERIES");
    }

    private static BigInteger twiceMedian(List<BigInteger> sample){
        var sorted=sample.stream().sorted().toList();
        return sorted.get((sorted.size()-1)/2).add(sorted.get(sorted.size()/2));
    }
}
