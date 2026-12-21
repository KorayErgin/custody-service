package studio.custody.vault;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class Vault143Test {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WALLET = "abcdefabcdefabcdefabcdefabcdefab";
    private static final String ORDER = "1234567890abcdef1234567890abcdef";
    private static final Vault143.Binding B = new Vault143.Binding("alpha","bitcoin",new UUID(0,1),
            "btc-test",new UUID(0,2),new UUID(0,3),WALLET,new UUID(0,4));
    private static final String TRANSFER = """
            "wallet":"%s","amount":"100","fee":"3","address":"fixture",
            "revision":1,"destination":"alias:alpha:bitcoin:treasury","created":1800000000
            """.formatted(WALLET);
    private static final String BALANCE = """
            {"accountReference":{"domainId":"%s","id":"%s"},"tickerId":"%s",
             "totalAmount":"9007199254740993","availableAmount":"-1","reservedAmount":"9007199254740994",
             "quarantinedAmount":"0","lastUpdatedAt":"2026-10-05T00:00:00Z"}
            """.formatted(B.domain(),B.account(),B.ticker());

    private VaultPort.Command command(String id,String fields) throws Exception {
        String raw = """
                {"id":"%s","firm":"alpha","network":"bitcoin","policy":"proxy-5",
                 "maker":"maker","person":"person1",%s}
                """.formatted(id,fields);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(raw.getBytes(StandardCharsets.UTF_8)));
        return new VaultPort.Command("alpha",id,"bitcoin",digest,raw);
    }

    @Test void explicitModeMustMatchTrustedBinding() throws Exception {
        var hot=new Vault143.Binding("alpha","bitcoin",new UUID(0,10),"btc-test",new UUID(0,11),
                B.ticker(),WALLET,new UUID(0,12),"hot");
        var wallet=command(WALLET,"\"mode\":\"hot\"");
        var transfer=command(ORDER,TRANSFER+",\"mode\":\"hot\"");
        var fee=Vault143.FeePriority.Medium;
        assertEquals(hot.account(),Vault143.order(transfer,hot,fee).accountId());
        assertEquals(hot.vaultId(),Vault143.account(wallet,hot,Vault143.KeyStrategy.VaultHard,
                Vault143.LockStatus.Locked).providerDetails().vaultId());
        assertThrows(IllegalArgumentException.class,()->Vault143.order(command(ORDER,TRANSFER),hot,fee));
        assertThrows(IllegalArgumentException.class,()->Vault143.account(wallet,B,Vault143.KeyStrategy.VaultHard,
                Vault143.LockStatus.Locked));
    }

    @Test void createsColdAccountWithExplicitKeyStrategyAndLedgerList() throws Exception {
        VaultPort.Command cmd=command(WALLET,"\"mode\":\"cold\"");
        JsonNode payload=JSON.valueToTree(Vault143.account(cmd,B,Vault143.KeyStrategy.VaultHard,Vault143.LockStatus.Locked));
        assertEquals("v0_CreateAccount",payload.path("type").textValue());
        assertEquals(B.account().toString(),payload.path("id").textValue());
        assertEquals("btc-test",payload.at("/ledgerIds/0").textValue());
        assertFalse(payload.has("ledgerId"));
        assertEquals(B.vaultId().toString(),payload.at("/providerDetails/vaultId").textValue());
        assertEquals("VaultHard",payload.at("/providerDetails/keyStrategy").textValue());
        assertEquals("Locked",payload.path("lock").textValue());
        assertTrue(payload.path("customProperties").isObject());
    }

    @Test void transferBindsAddressAndAtomicAmount() throws Exception {
        VaultPort.Command cmd=command(ORDER,TRANSFER);
        JsonNode payload=JSON.valueToTree(Vault143.order(cmd,B,Vault143.FeePriority.Medium));
        assertEquals("v0_CreateTransferOrder",payload.path("type").textValue());
        assertEquals("12345678-90ab-cdef-1234-567890abcdef",payload.path("id").textValue());
        assertEquals("100",payload.at("/outputs/0/amount").textValue());
        assertEquals("fixture",payload.at("/outputs/0/destination/address").textValue());
        assertEquals("Address",payload.at("/outputs/0/destination/type").textValue());
        assertEquals("3",payload.path("maximumFee").textValue());
        assertEquals("Medium",payload.path("feeStrategy").textValue());
        assertEquals(B.account().toString(),payload.path("accountId").textValue());
        assertEquals(B.ticker().toString(),payload.path("tickerId").textValue());
    }

    @Test void invalidAndAmbiguousCommandsFailClosed() throws Exception {
        var cmd=command(ORDER,TRANSFER);
        var priority=Vault143.FeePriority.Low;
        assertThrows(IllegalArgumentException.class,()->Vault143.order(
                new VaultPort.Command("beta",ORDER,"bitcoin",cmd.digest(),cmd.payload()),B,priority));
        assertThrows(IllegalArgumentException.class,()->Vault143.order(
                new VaultPort.Command("alpha",ORDER,"bitcoin",cmd.digest(),cmd.payload()+" "),B,priority));
        for(String fields : new String[]{TRANSFER.replace("100","0"),TRANSFER.replace(WALLET,ORDER),
                TRANSFER+",\"amount\":\"101\"",TRANSFER+",\"mode\":\"hot\""}) {
            assertThrows(IllegalArgumentException.class,()->Vault143.order(command(ORDER,fields),B,priority));
        }
    }

    @Test void amountPrecisionAndSeparateReservationFields() {
        var observed=Vault143.balanceItem(BALANCE,B);
        assertEquals(new BigInteger("9007199254740993"),observed.total());
        assertEquals(BigInteger.ONE.negate(),observed.available());
        assertEquals(new BigInteger("9007199254740994"),observed.reserved());
        assertEquals(BigInteger.ZERO,observed.quarantined());
        for (String bad : new String[]{BALANCE.replace(B.domain().toString(),B.account().toString()),
                BALANCE.replace(B.ticker().toString(),B.domain().toString()),
                BALANCE.replace("\"-1\"","-1"),BALANCE.replace("9007199254740994","-1"),
                BALANCE+"{}"}) {
            assertThrows(IllegalArgumentException.class,()->Vault143.balanceItem(bad,B));
        }
    }

    @Test void intentResponseRequiresMatchingHeaderAndBody() {
        String raw="{\"requestId\":\""+B.account()+"\"}";
        assertEquals(B.account(),Vault143.accepted(202,B.account(),raw).requestId());
        assertThrows(IllegalArgumentException.class,()->Vault143.accepted(200,B.account(),raw));
        assertThrows(IllegalArgumentException.class,()->Vault143.accepted(202,B.domain(),raw));
    }

    @Test void signedIntentEnvelopesAreBoundAndExpire() throws Exception {
        var mock=new Ripple143Intents.Institution(){
            public Ripple143PolicyReader.TrustedReads recoveryReads(){throw new AssertionError();}
            public Ripple143Intents.Route resolve(VaultPort.Command c){throw new AssertionError();}
            public String bearer(Ripple143Intents.Route r){throw new AssertionError();}
            public byte[] signProposal(Ripple143Intents.Route r,byte[] data){return new byte[]{1,2};}
            public boolean verifyResponse(Ripple143Intents.Route r,UUID id,java.net.http.HttpHeaders h,byte[] b){return false;}
        };
        var adapter=new Ripple143Intents(java.net.URI.create("https://example.invalid"),javax.net.ssl.SSLContext.getDefault(),
            mock,java.time.Clock.fixed(java.time.Instant.ofEpochSecond(1800000001),java.time.ZoneOffset.UTC));
        var order=command(ORDER,"\"approvalSource\":\"RIPPLE_POLICY\","+TRANSFER);
        for(var auth:Ripple143Intents.Authentication.values()){
            boolean user=auth==Ripple143Intents.Authentication.USER_SIGNED;
            var route=new Ripple143Intents.Route(B,Vault143.KeyStrategy.VaultHard,Vault143.LockStatus.Locked,
                Vault143.FeePriority.Medium,auth,user?new Ripple143Intents.Author(B.domain(),new UUID(0,22)):null);
            var wallet=command(WALLET,"\"approvalSource\":\"RIPPLE_POLICY\",\"mode\":\"cold\",\"created\":1800000000");
            for(var cmd:java.util.List.of(wallet,order)){
                var envelope=JSON.readTree(adapter.envelope(cmd,route));
                assertEquals(user,envelope.hasNonNull("signature"));
                assertEquals(user,envelope.at("/request/author").isObject());
                assertEquals(B.domain().toString(),envelope.at("/request/targetDomainId").textValue());
                assertEquals(Ripple143Intents.key(cmd).toString(),envelope.at("/request/id").textValue());
                assertEquals(user?"Propose":"SystemSigned",envelope.at("/request/type").textValue());
                assertEquals(cmd==wallet?"v0_CreateAccount":"v0_CreateTransferOrder",envelope.at("/request/payload/type").textValue());
            }
            var stale=command(WALLET,"\"approvalSource\":\"RIPPLE_POLICY\",\"mode\":\"cold\",\"created\":1700000000");
            assertThrows(IllegalArgumentException.class,()->adapter.envelope(stale,route));
        }
    }
    @Test void recoveryChecksDomainAndPayloadWithoutSigning() throws Exception {
        var order=command(ORDER,"\"approvalSource\":\"RIPPLE_POLICY\","+TRANSFER);
        var id=Ripple143Intents.key(order);
        var route=new Ripple143Intents.Route(B,Vault143.KeyStrategy.VaultHard,Vault143.LockStatus.Locked,
            Vault143.FeePriority.Medium,Ripple143Intents.Authentication.SYSTEM_SIGNED,null);
        var request=JSON.createObjectNode().put("id",id.toString()).put("status","Succeeded");
        request.putObject("intent").put("id",id.toString()).put("domainId",B.domain().toString());
        var intent=JSON.createObjectNode().put("signature","AQ==").put("signingKey","Ag==");
        var details=intent.putObject("data").put("id",id.toString()).putObject("details").put("targetDomainId",B.domain().toString());
        details.set("payload",JSON.readTree(JSON.writeValueAsBytes(Vault143.order(order,B,route.priority()))));
        var mock=new Ripple143Intents.Institution(){
            public Ripple143PolicyReader.TrustedReads recoveryReads(){
                return new Ripple143PolicyReader.TrustedReads(){
                    public Ripple143PolicyReader.Binding binding(VaultPort.Command c){throw new AssertionError();}
                    public JsonNode verifiedGet(Ripple143PolicyReader.Binding b,String path){
                        String base="/v1/domains/"+B.domain();
                        if(path.equals(base+"/requests/"+id))return request;
                        assertEquals(base+"/intents/"+id,path);
                        return intent;
                    }
                };
            }
            public Ripple143Intents.Route resolve(VaultPort.Command c){return route;}
            public String bearer(Ripple143Intents.Route r){throw new AssertionError();}
            public byte[] signProposal(Ripple143Intents.Route r,byte[] data){throw new AssertionError();}
            public boolean verifyResponse(Ripple143Intents.Route r,UUID key,java.net.http.HttpHeaders h,byte[] b){return true;}
        };
        var adapter=new Ripple143Intents(java.net.URI.create("https://example.invalid"),javax.net.ssl.SSLContext.getDefault(),
            mock,java.time.Clock.fixed(java.time.Instant.ofEpochSecond(1800100000),java.time.ZoneOffset.UTC));
        assertThrows(IllegalStateException.class,()->adapter.initiate(order,UUID.randomUUID()));
        assertThrows(PolicyIntentPort.Conflict.class,()->adapter.verifyAccepted(order,route,id,
            java.net.http.HttpHeaders.of(java.util.Map.of("requestId",java.util.List.of(UUID.randomUUID().toString())),(a,b)->true),new byte[0]));
        assertEquals(id,adapter.lookup(order,B.domain(),id).intentId());
        details.put("payload","wrong");
        assertThrows(PolicyIntentPort.Conflict.class,()->adapter.lookup(order,B.domain(),id));
    }
}
