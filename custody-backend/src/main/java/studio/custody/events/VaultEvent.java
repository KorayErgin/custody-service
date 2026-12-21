package studio.custody.events;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Trusted Rabbit queue carries exactly one Vault 1.43.11 envelope per message. */
record VaultEvent(String domain, String id, long sequence, String type, String action, String reference) {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> TYPES = loadTypes();

    private static Set<String> loadTypes() {
        try (var in = new ClassPathResource("vault-1.43.11.json").getInputStream()) {
            var root = JSON.readTree(in);
            var types = new HashSet<String>();
            root.path("events").forEach(kind -> types.add(kind.asText()));
            if (!"1.43.11".equals(root.path("patch").asText()) || types.size() != 39) {
                throw new IllegalStateException("Invalid Vault event schema");
            }
            return Set.copyOf(types);
        } catch (IOException e) {
            throw new IllegalStateException("Missing Vault event schema", e);
        }
    }

    static final class Invalid extends RuntimeException {
        Invalid(String reason) { super(reason); }
    }

    static VaultEvent decode(byte[] raw, Set<String> allowedDomains) {
        if (raw.length == 0 || raw.length > 900_000) throw new Invalid("SIZE");
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            JsonNode root = JSON.readTree(text);
            String domain = uuid(root.path("domainId"));
            if (!allowedDomains.contains(domain)) throw new Invalid("DOMAIN");
            String id = uuid(root.path("id"));
            long seq = number(root.path("sequenceNumber"));
            if (seq < 0) throw new Invalid("SEQUENCE");
            OffsetDateTime.parse(string(root.path("savedAt")));
            JsonNode p = root.path("payload");
            String type = string(p.path("type"));
            if (!TYPES.contains(type)) throw new Invalid("UNKNOWN_TYPE");
            String ref = null;
            // Projections record follow-up work only. No event authorizes a transfer or releases funds.
            String action = switch (type) {
                case "BalancesUpdated" -> {
                    ref = account(p.path("accountReference"), domain);
                    array(p.path("tickerIds")).forEach(VaultEvent::uuid);
                    yield "REFRESH_BALANCE";
                }
                case "TransactionCreated", "TransactionDetected", "TransactionUpdated" -> {
                    ref = uuid(p.path("id"));
                    String refs = type.equals("TransactionCreated") ? "senderReferences" : "accountReferences";
                    array(p.path(refs)).forEach(a -> account(a, domain));
                    yield "RECONCILE_TRANSACTION";
                }
                case "IntentCreated", "IntentClosed", "IntentExecuted", "IntentUpdated" -> {
                    ref = uuid(p.path("id"));
                    yield "RECONCILE_INTENT";
                }
                case "TransferUpdated" -> {
                    ref = uuid(p.path("id"));
                    yield "RECONCILE_TRANSFER";
                }
                case "QuarantineApplied", "QuarantineSkipped" -> {
                    ref = uuid(p.path("transferId"));
                    yield "REVIEW_QUARANTINE";
                }
                case "AccountCreated", "AccountUpdated", "AddressCreated" -> {
                    ref = uuid(p.path("id"));
                    if (type.equals("AddressCreated")) ref = account(p.path("accountReference"), domain);
                    yield "REFRESH_ACCOUNT";
                }
                case "ComplianceConfigurationUpdated" -> {
                    ref = account(p.path("accountReference"), domain);
                    number(p.path("revision"));
                    oneOf(p.path("skipQuarantineFrom"), Set.of("None", "Domain", "Instance"));
                    yield "REVIEW_COMPLIANCE";
                }
                case "GenesisSucceeded" -> {
                    base64(p.path("apiPublicKey"));
                    base64(p.path("messagingPublicKey"));
                    yield "REVIEW_TRUST";
                }
                case "TrustedPublicKeyAdded", "TrustedPublicKeyUpdated" -> {
                    base64(p.path("publicKey"));
                    oneOf(p.path("signingPurpose"), Set.of("ApiSignatures", "TrustedCollectionSignatures",
                            "MessagingSignatures", "SystemSignatures"));
                    yield "REVIEW_TRUST";
                }
                case "LedgerCreated", "LedgerUpdated" -> {
                    if (string(p.path("id")).length() > 100) throw new Invalid("LEDGER_ID");
                    yield "REVIEW_LEDGER";
                }
                case "SystemPropertySet" -> {
                    oneOf(p.path("id"), Set.of("NOTARY_COMMUNICATION_KEY", "NOTARY_COLLECTIONS_KEY",
                            "NOTARY_API_KEY", "STATE_REVIEW_AUTHORITY", "NOTARY_SYSTEM_SIGNING_KEY",
                            "NOTARY_SYSTEM_SIGNED_INTENTS_ENABLED", "ANTI_REWIND_MODE"));
                    yield "REVIEW_POLICY";
                }
                default -> {
                    ref = uuid(p.path("id"));
                    if (type.equals("DomainCreated")) uuid(p.path("parentId"));
                    yield "AUDIT_CONFIGURATION";
                }
            };
            return new VaultEvent(domain, id, seq, type, action, ref);
        } catch (IOException | DateTimeParseException | IllegalArgumentException e) {
            throw new Invalid("MALFORMED_EVENT");
        }
    }

    static String uuid(String value) {
        UUID parsed = UUID.fromString(value);
        if (!parsed.toString().equalsIgnoreCase(value)) throw new Invalid("UUID");
        return parsed.toString();
    }

    private static String uuid(JsonNode value) { return uuid(string(value)); }

    private static JsonNode array(JsonNode value) {
        if (!value.isArray()) throw new Invalid("ARRAY");
        return value;
    }

    private static void base64(JsonNode value) { Base64.getDecoder().decode(string(value)); }

    private static void oneOf(JsonNode value, Set<String> types) {
        if (!types.contains(string(value))) throw new Invalid("ENUM");
    }

    private static String account(JsonNode ref, String domain) {
        if (!domain.equals(uuid(ref.path("domainId")))) throw new Invalid("CROSS_DOMAIN");
        return uuid(ref.path("id"));
    }

    private static String string(JsonNode value) {
        if (!value.isTextual() || value.textValue().isBlank()) throw new Invalid("TEXT");
        return value.textValue();
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new Invalid("NUMBER");
        return value.longValue();
    }
}
