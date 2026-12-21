package studio.custody;

import java.math.BigInteger;

/** Local policy defaults. Call inside the same tenant lock as reservation or dispatch. */
final class BehaviorRisk {
    private BehaviorRisk() {}
    private static final int MAX_ACTOR_COUNT = 5;
    private static final int MIN_BATCH_COUNT = 3;
    private static final int MIN_HISTORY = 9;
    private static final BigInteger MULTIPLIER = BigInteger.valueOf(5);

    static void check(Ledger l, String firm, String network, String wallet,
                      String actor, BigInteger total, String exclude) {
        long now = l.now();
        // Count requests at intake and actual attempts at dispatch. The latter avoids
        // blocking an entire queue of approved operations on one another.
        String time = exclude.isEmpty() ? "created" : "dispatched";
        String window = " from operation where firm=? and network=? and kind='transfer' and id<>? "
                + "and " + time + ">? and " + time + "<=? ";
        long prior = l.db.queryForObject("select count(*)" + window + "and maker=?",
                Long.class, firm, network, exclude, now - 300, now, actor);
        Ledger.require(prior < MAX_ACTOR_COUNT, 409, "ANOMALY_ACTOR_RATE");

        var batch = l.db.queryForObject("select count(*),coalesce(sum(amount+fee),0)" + window
                + "and wallet=? and state not in ('EXPIRED','REJECTED')",
                (rs,i) -> new Batch(rs.getLong(1),rs.getBigDecimal(2).toBigIntegerExact()),
                firm, network, exclude, now - 600, now, wallet);
        if (batch.count() + 1 >= MIN_BATCH_COUNT) {
            Ledger.require(batch.sum().add(total).compareTo(l.policy(firm,network).singleLimit()) <= 0,
                    409,"ANOMALY_SPLIT");
        }

        var values = l.db.query("""
            select amount+fee from operation
            where firm=? and network=? and wallet=? and kind='transfer' and state='SETTLED'
              and id<>? and dispatched>? and dispatched<=?
            order by dispatched desc,id desc limit 51
            """, (rs,i) -> rs.getBigDecimal(1).toBigIntegerExact(),
            firm,network,wallet,exclude,now-30L*86400,now);
        if (values.size() < MIN_HISTORY) return;
        values.sort(BigInteger::compareTo);
        // Compare doubled values to preserve half-unit medians without rounding.
        BigInteger twiceMedian = values.get((values.size()-1)/2).add(values.get(values.size()/2));
        Ledger.require(total.shiftLeft(1).compareTo(twiceMedian.multiply(MULTIPLIER)) <= 0,
                409,"ANOMALY_AMOUNT");
    }

    private record Batch(long count, BigInteger sum) {}
}
