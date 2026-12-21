package studio.custody.vault;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Offline conversion for the Vault 1.43.11 schema, not an HTTP client.
 * The adapter must obtain bindings from trusted configuration and authenticate
 * the original response before calling this class. No signing or HSM access.
 */
public final class Vault143 {
    private Vault143() {}

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public record Binding(String firm, String network, UUID domain, String ledger,
                          UUID vaultId, UUID ticker, String wallet, UUID account, String mode) {
        public Binding(String firm,String network,UUID domain,String ledger,UUID vault,UUID ticker,String wallet,UUID account){
            this(firm,network,domain,ledger,vault,ticker,wallet,account,"cold");
        }
        @Deprecated public UUID coldVault(){return vaultId;}
        public Binding {
            require(("cold".equals(mode) || "hot".equals(mode)) && present(firm) && present(network) && present(ledger) && ledger.length() <= 100
                    && domain != null && vaultId != null && ticker != null && account != null
                    && wallet != null && wallet.matches("[0-9a-f]{32}"));
        }
    }

    public enum KeyStrategy { VaultHard, VaultSoft, Random }
    public enum LockStatus { Locked, Unlocked }
    public enum FeePriority { High, Medium, Low }

    public record ProviderDetails(String type, UUID vaultId, KeyStrategy keyStrategy) {}
    public record AccountPayload(String type, UUID id, String alias, ProviderDetails providerDetails,
                                 List<String> ledgerIds, LockStatus lock, Map<String,String> customProperties) {}
    public record Destination(String type, String address) {}
    public record Output(Destination destination, String amount, boolean paysFee) {}
    public record OrderPayload(String type, UUID id, UUID accountId, UUID tickerId,
                               List<Output> outputs, FeePriority feeStrategy, String maximumFee,
                               Map<String,String> customProperties) {}

    /** Raw observation only. lastUpdatedAt is not a settlement version. */
    public record ObservedBalance(BigInteger total, BigInteger available, BigInteger reserved,
                                  BigInteger quarantined, Instant updatedAt) {}

    /** A 202 receipt is never proof of execution or settlement. */
    public record Accepted(UUID requestId) {}

    public static AccountPayload account(VaultPort.Command command, Binding binding,
                                         KeyStrategy strategy, LockStatus lock) {
        JsonNode data = verifiedPayload(command, binding);
        require(binding.mode().equals(text(data,"mode")) && binding.wallet().equals(command.id())
                && !data.has("amount") && !data.has("address") && strategy != null && lock != null);
        return new AccountPayload("v0_CreateAccount",binding.account(),binding.wallet(),
                new ProviderDetails("Vault",binding.vaultId(),strategy),
                List.of(binding.ledger()),lock,Map.of());
    }

    /**
     * The provider must independently confirm the approved fee and destination.
     * maximumFee is only a ceiling. The signer must not resolve the alias again.
     */
    public static OrderPayload order(VaultPort.Command command, Binding binding, FeePriority priority) {
        JsonNode data = verifiedPayload(command, binding);
        require((data.has("mode") ? binding.mode().equals(text(data,"mode")) : "cold".equals(binding.mode()))
                && binding.wallet().equals(text(data,"wallet")) && priority != null);
        require(data.path("revision").isIntegralNumber() && data.path("revision").canConvertToLong()
                && data.path("revision").longValue() > 0);
        text(data,"destination");
        String address = text(data,"address");
        require(address.matches("[!-~]{1,512}"));
        String amount = text(data,"amount");
        String fee = text(data,"fee");
        require(amount.matches("[1-9][0-9]{0,34}") && fee.matches("[1-9][0-9]{0,34}"));
        UUID orderId = UUID.fromString(command.id().replaceFirst(
                "(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5"));
        return new OrderPayload("v0_CreateTransferOrder",orderId,binding.account(),binding.ticker(),
                List.of(new Output(new Destination("Address",address),amount,false)),priority,fee,Map.of());
    }

    public static Accepted accepted(int status, UUID requestHeader, String response) {
        require(status == 202 && requestHeader != null);
        UUID id = uuid(parse(response),"requestId");
        require(id.equals(requestHeader));
        return new Accepted(id);
    }

    /** Decodes one item from a verified and paginated Core_BalancesCollection. */
    public static ObservedBalance balanceItem(String rawItem, Binding binding) {
        require(binding != null);
        JsonNode item = parse(rawItem);
        JsonNode account = item.path("accountReference");
        require(binding.domain().equals(uuid(account,"domainId"))
                && binding.account().equals(uuid(account,"id"))
                && binding.ticker().equals(uuid(item,"tickerId")));
        try {
            return new ObservedBalance(number(item,"totalAmount",true),number(item,"availableAmount",true),
                    number(item,"reservedAmount",false),number(item,"quarantinedAmount",false),
                    OffsetDateTime.parse(text(item,"lastUpdatedAt")).toInstant());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid Vault timestamp");
        }
    }

    private static JsonNode verifiedPayload(VaultPort.Command command, Binding binding) {
        require(command != null && binding != null && binding.firm().equals(command.firm())
                && binding.network().equals(command.network()) && command.id() != null
                && command.id().matches("[0-9a-f]{32}") && present(command.payload()));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(command.payload().getBytes(StandardCharsets.UTF_8));
            require(HexFormat.of().formatHex(hash).equals(command.digest()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        JsonNode data = parse(command.payload());
        require(command.id().equals(text(data,"id")) && binding.firm().equals(text(data,"firm"))
                && binding.network().equals(text(data,"network")) && "proxy-5".equals(text(data,"policy")));
        text(data,"maker");
        text(data,"person");
        return data;
    }

    private static JsonNode parse(String raw) {
        require(present(raw) && raw.length() <= 262144);
        try {
            JsonNode node = JSON.readTree(raw);
            require(node != null && node.isObject());
            return node;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid Vault JSON");
        }
    }

    private static BigInteger number(JsonNode node, String key, boolean signed) {
        String value = text(node,key);
        require(value.matches(signed ? "-?[0-9]{1,36}" : "[0-9]{1,36}"));
        return new BigInteger(value);
    }

    private static UUID uuid(JsonNode node, String key) {
        String id = text(node,key);
        require(id.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"));
        return UUID.fromString(id);
    }

    private static String text(JsonNode node, String key) {
        String value = node.path(key).textValue();
        require(present(value));
        return value;
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid Vault binding or contract");
    }
}
