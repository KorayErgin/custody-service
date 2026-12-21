package studio.custody.core;

import java.math.BigInteger;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.Actor;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.dispatch.enabled=false","custody.bridge.enabled=false"})
@Import(ReservationIT.Setup.class)
@org.springframework.transaction.annotation.Transactional
class AssetBalanceIT {
    @Autowired Ledger ledger;
    @Autowired BalanceQuery api;

    private Actor tenant(String firm){
        ledger.db.update("insert into tenant(firm) values(?)",firm);
        return new Actor(firm,"risk","risk","operator");
    }

    private String wallet(Actor actor,String mode,String network,String amount,Long observed){
        String id=UUID.randomUUID().toString().replace("-","");
        ledger.db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,
                created,wallet_mode,balance_version,units,balance_observed)
            values(?,?,'wallet',?,?,'maker','owner','ACTIVE',0,0,?,'{}',?,?,1,?,?)
            """,id,actor.firm(),network,id,Ledger.hash("{}"),ledger.now()-60,mode,
            amount==null?null:new BigInteger(amount),observed);
        return id;
    }

    private void transfer(String wallet,String state,int amount){
        ledger.db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,
                created,wallet_mode)
            select ?,firm,'transfer',network,id,maker,person,?,?,1,digest,payload,created,wallet_mode
            from operation where id=?
            """,UUID.randomUUID().toString().replace("-",""),state,amount,wallet);
    }

    @Test void groupsByPlatformNetworkAndModeWithoutCountingWalletTwice(){
        var a=tenant("asset-balance-a");
        var b=tenant("asset-balance-b");
        long now=ledger.now();
        assertTrue(api.balances(a).isEmpty());
        assertEquals(403,assertThrows(ResponseStatusException.class,
                ()->api.balances(new Actor(a.firm(),"maker","maker","owner"))).getStatusCode().value());
        var w=wallet(a,"hot","bitcoin","9007199254740993",now);
        wallet(a,"hot","bitcoin","8",now-30);
        wallet(a,"cold","bitcoin","0",now);
        wallet(a,"hot","ethereum","99",now);
        wallet(b,"hot","bitcoin","123",now);
        transfer(w,"PENDING",5);
        transfer(w,"UNKNOWN",8);
        transfer(w,"READY",1);
        for(String state:new String[]{"EXPIRED","REJECTED","SETTLED"})transfer(w,state,99);
        var rows=api.balances(a);
        assertEquals(3,rows.size());
        assertEquals("0",rows.getFirst().available_atomic());
        assertEquals(new BalanceQuery.Summary("bitcoin","BTC","hot",2,0,"9007199254741001",
                "17","9007199254740984",now-30,null),rows.get(1));
        assertEquals("ETH",rows.getLast().asset());
        assertEquals("123",api.balances(b).getFirst().available_atomic());
    }

    @Test void staleMissingFutureAndOutdatedVersionsCannotInflateAvailableFunds(){
        var a=tenant("asset-balance-stale");
        long now=ledger.now();
        wallet(a,"cold","bitcoin","20",now);
        wallet(a,"cold","bitcoin",null,null);
        wallet(a,"cold","bitcoin","5",now-31);
        wallet(a,"cold","bitcoin","4",now+1);
        var old=wallet(a,"cold","bitcoin","10",now);
        ledger.db.update("update operation set required_version=2 where id=?",old);
        var low=wallet(a,"cold","bitcoin","3",now);
        transfer(low,"UNKNOWN",5);
        var summary=api.balances(a).getFirst();
        assertEquals(new BalanceQuery.Summary("bitcoin","BTC","cold",6,5,null,"6",null,null,
                "BALANCE_STALE"),summary);
        var json=ledger.json.valueToTree(summary);
        assertTrue(json.path("available_atomic").isNull());
        assertTrue(json.path("oldest_observed_at").isNull());
    }
}
