package studio.custody.vault;

import java.math.BigInteger;

/**
 * Trusted on-prem connector boundary, intentionally not auto-configured.
 * TODO(integration owner): authenticate Vault, bind cold domains/accounts,
 * sign allowed intents and reconcile ledger evidence with local reservations.
 * Epoch timestamps are seconds. All amounts are in atomic units.
 */
public interface VaultPort {
    record Balance(String firm, String wallet, String network, BigInteger units,
                   long version, long observedAt) {}
    record Quote(String firm, String wallet, String network, String alias,
                 BigInteger amount, String address, long revision,
                 BigInteger fee, long expiresAt) {}
    record Command(String firm, String id, String network, String digest, String payload) {
        @Override public String toString() { return "Command[redacted]"; }
    }
    /**
     * Only status() may supply this. The adapter must verify immutable, command-specific
     * evidence that no funds or fees moved and no later execution is possible.
     * For a wallet, verify no account was created and use balanceVersion zero.
     * evidenceDigest is the SHA-256 of independently retained evidence, not a signature.
     */
    record FinalRejection(String commandDigest, String evidenceDigest, long balanceVersion) {}
    record Result(Command command, String status, Long settlementVersion, FinalRejection rejection) {
        public Result(Command command,String status,Long settlementVersion){
            this(command,status,settlementVersion,null);
        }
    }

    /** Resolve an independently configured hot connector. Never infer a key strategy from mode. */
    default VaultPort hot(String firm,String network){ return null; }

    default PolicyIntentPort policyIntents(){return null;}

    default AssetIntentPort assetIntents(){ return null; }

    Balance balance(String firm, String wallet, String network);
    Quote quote(String firm, String wallet, String network, String alias, BigInteger amount);
    Result createWallet(Command command);
    Result submit(Command command);
    Result status(Command command);
}
