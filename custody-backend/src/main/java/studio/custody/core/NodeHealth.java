package studio.custody.core;

import java.util.*;
import studio.custody.security.Actor;
import static studio.custody.core.Ledger.*;

@org.springframework.stereotype.Service
public class NodeHealth {
    private final Ledger l;
    NodeHealth(Ledger l){this.l=l;}
    public record Sync(String network,Long height,Long tip,Long lag,Long observed_at,String status,boolean blocking){}
    static Sync read(Ledger l,String f,String n){
        return l.db.query("select * from node_snapshot where firm=? and network=?",(rs,i)->{
            long h=rs.getLong("height"),tip=rs.getLong("tip"),at=rs.getLong("observed_at"),now=l.now();
            boolean invalid=h<=0 || tip<h || at>now || at<=0;
            long lag=invalid?0:tip-h;
            String code=invalid?"NODE_INVALID":at<now-rs.getInt("max_age")?"NODE_STALE":
                rs.getBoolean("syncing") || lag>rs.getLong("max_lag")?"NODE_UNSYNCED":
                lag>0?"NODE_LAG_WARNING":"SYNCED";
            return new Sync(n,h,tip,invalid?null:lag,at,code,
                !"SYNCED".equals(code) && CustodyError.of(code).blocking());
        },f,n).stream().findFirst().orElse(new Sync(n,null,null,null,null,"NODE_MISSING",true));
    }
    static void guard(Ledger l,String f,String n,boolean intent){
        var sync=read(l,f,n);
        if(!intent && !l.nodesRequired && "NODE_MISSING".equals(sync.status()))return;
        require(!sync.blocking(),503,sync.status());
    }
    public List<CustodyError.Body> errors(Actor a){
        require("risk".equals(a.role()),403,"ROLE");
        return Arrays.stream(CustodyError.values()).map(CustodyError::body).toList();
    }
    public List<Sync> nodes(Actor a){
        require("risk".equals(a.role()),403,"ROLE");
        return l.db.queryForList("""
            select network from policy where firm=? union select network from asset_control where firm=?
            order by network
            """,String.class,a.firm(),a.firm()).stream().map(n->read(l,a.firm(),n)).toList();
    }
}
