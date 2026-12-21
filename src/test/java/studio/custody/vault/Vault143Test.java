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

    @Test void createsColdAccountWithExplicitKeyStrategyAndLedgerList() throws Exception {
        VaultPort.Command cmd=command(WALLET,"\"mode\":\"cold\"");
        JsonNode payload=JSON.valueToTree(Vault143.account(cmd,B,Vault143.KeyStrategy.VaultHard,Vault143.LockStatus.Locked));
        assertEquals("v0_CreateAccount",payload.path("type").textValue());
        assertEquals(B.account().toString(),payload.path("id").textValue());
        assertEquals("btc-test",payload.at("/ledgerIds/0").textValue());
        assertFalse(payload.has("ledgerId"));
        assertEquals(B.coldVault().toString(),payload.at("/providerDetails/vaultId").textValue());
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
                TRANSFER+",\"amount\":\"101\"",TRANSFER+",\"mode\":\"cold\""}) {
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
}
