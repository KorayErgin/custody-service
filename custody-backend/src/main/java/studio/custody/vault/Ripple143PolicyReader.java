package studio.custody.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Ripple 1.43 read-only projection. The institution explicitly registers this adapter. */
public final class Ripple143PolicyReader implements PolicyReader {
    public record Binding(UUID domain,UUID request,Set<UUID> permittedDomains){
        public Binding{
            permittedDomains=Set.copyOf(permittedDomains);
            check(domain!=null && request!=null && permittedDomains.contains(domain));
        }
    }

    public interface TrustedReads {
        /** Look up the immutable command (including firm, digest, payload) in the trusted receipt store.
         * Never derive IDs or the permitted domain list from browser fields. */
        Binding binding(VaultPort.Command command);
        /** Use authenticated, uncached, bounded GETs on the fixed Vault origin only.
         * Reject redirects, non-200 replies, ambiguous JSON, stale sources and invalid signatures.
         * Validate trusted envelopes against the pinned domain signer before returning the whole JSON.
         * Apply institution timeouts and body limits before decoding. */
        JsonNode verifiedGet(Binding binding,String path);
    }

    private final TrustedReads reads;
    private final Clock clock;

    public Ripple143PolicyReader(TrustedReads reads,Clock clock){
        this.reads=Objects.requireNonNull(reads);
        this.clock=Objects.requireNonNull(clock);
    }

    private static IllegalStateException invalid(){return new IllegalStateException("POLICY_UNAVAILABLE");}
    private static void check(boolean ok){if(!ok)throw invalid();}
    private static String string(JsonNode n,String field,int max){
        JsonNode v=n.path(field);
        check(v.isTextual() && !v.textValue().isBlank() && v.textValue().length()<=max);
        return v.textValue();
    }
    static UUID id(JsonNode node){
        check(node.isTextual() && node.textValue().length()==36);
        var uuid=UUID.fromString(node.textValue());
        check(uuid.toString().equalsIgnoreCase(node.textValue()));
        return uuid;
    }
    private static UUID domain(JsonNode node,Binding b){
        UUID d=id(node.path("domainId"));
        check(b.permittedDomains().contains(d));
        return d;
    }
    private static long number(JsonNode node,long max){
        check(node.isIntegralNumber() && node.canConvertToLong() && node.longValue()>0 && node.longValue()<=max);
        return node.longValue();
    }
    private static JsonNode array(JsonNode n,int max){
        check(n.isArray() && n.size()<=max);
        return n;
    }
    private static String path(UUID d){return "/v1/domains/"+d;}
    private static String condition(JsonNode n,int depth){
        check(depth<=5);
        String type=string(n,"type",16);
        return switch(type){
            case "RoleQuorum" -> {
                String role=string(n,"role",50);
                check(role.matches("[a-z0-9-]+"));
                yield role+"×"+number(n.path("quorum"),Integer.MAX_VALUE);
            }
            case "And","Or" -> "("+condition(n.path("left"),depth+1)+
                ("And".equals(type)?" VE ":" VEYA ")+condition(n.path("right"),depth+1)+")";
            default -> throw invalid();
        };
    }
    static JsonNode trusted(JsonNode envelope,UUID expected){
        string(envelope,"signature",4096);
        string(envelope,"signingKey",4096);
        JsonNode data=envelope.path("data");
        check(expected.equals(id(data.path("id"))));
        return data;
    }

    private void verifyFresh(VaultPort.Command command, Binding b,long now){
        check(b.equals(reads.binding(command)));
        long end=clock.instant().getEpochSecond();
        check(end>=now && end-now<=15);
    }

    @Override public Snapshot current(VaultPort.Command command){
        try{return read(Objects.requireNonNull(command));}
        catch(RuntimeException bad){throw invalid();}
    }

    private Snapshot read(VaultPort.Command command){
        long now=clock.instant().getEpochSecond();
        Binding b=reads.binding(command);
        String base=path(b.domain());
        JsonNode request=reads.verifiedGet(b,base+"/requests/"+b.request());
        check(b.request().equals(id(request.path("id"))));
        String status=string(request,"status",16);
        if(!"Succeeded".equals(status)){
            check(Set.of("Processing","Failed").contains(status) && !request.hasNonNull("intent"));
            verifyFresh(command,b,now);
            return new Snapshot(command,"-",status.toUpperCase(Locale.ROOT),now,List.of());
        }
        JsonNode ref=request.path("intent");
        check(domain(ref,b).equals(b.domain()));
        UUID intent=id(ref.path("id"));
        String intentPath=base+"/intents/"+intent;
        JsonNode data=trusted(reads.verifiedGet(b,intentPath),intent).deepCopy();
        check(b.domain().equals(id(data.path("details").path("targetDomainId"))));
        JsonNode state=data.path("state");
        String phase=string(state,"status",16);
        check(Set.of("Open","Approved","Executed","Failed","Expired","Rejected","Executing").contains(phase));

        var steps=new ArrayList<Step>();
        var policies=new LinkedHashSet<String>();
        int total=0;
        if(state.has("progressPerPolicy")){
            JsonNode progress=array(state.get("progressPerPolicy"),8);
            check(!progress.isEmpty());
            for(JsonNode p:progress){
                JsonNode pr=p.path("policyReference");
                UUID policyDomain=domain(pr,b), policyId=id(pr.path("id"));
                long revision=number(pr.path("revision"),Long.MAX_VALUE);
                check(policies.add(policyId+"@"+revision));
                var policy=trusted(reads.verifiedGet(b,path(policyDomain)+"/policies/"+policyId),policyId);
                check(domain(policy,b).equals(policyDomain) &&
                    number(policy.path("metadata").path("revision"),Long.MAX_VALUE)==revision);
                JsonNode stages=array(p.path("stepProgress"),32);
                if(!policy.has("workflow")){
                    check(stages.isEmpty());
                    continue;
                }
                JsonNode rules=array(policy.path("workflow"),32);
                check(stages.size()<=rules.size() && steps.size()+rules.size()<=64);
                for(int j=0;j<rules.size();j++){
                    JsonNode rule=rules.get(j);
                    String name=policies.size()+"."+(j+1)+" "+condition(rule,0);
                    check(name.length()<=512);
                    Integer required="RoleQuorum".equals(rule.path("type").textValue())?rule.get("quorum").intValue():null;
                    String stepState="PENDING";
                    var votes=new ArrayList<Approver>();
                    if(j<stages.size()){
                        JsonNode stage=stages.get(j);
                        String step=string(stage,"state",16);
                        check(Set.of("Open","Approved","Failed","Rejected").contains(step));
                        stepState=step.toUpperCase(Locale.ROOT);
                        for(JsonNode vote:array(stage.path("decisions"),100)){
                            check(++total<=256);
                            JsonNode author=vote.path("author");
                            String user=domain(author,b)+"/"+id(author.path("id"));
                            String decision=switch(string(vote,"decision",8)){
                                case "Approve" -> "APPROVED";
                                case "Reject" -> "REJECTED";
                                default -> throw invalid();
                            };
                            long time=Instant.parse(string(vote,"seenBySystemAt",64)).getEpochSecond();
                            check(time>0 && time<=now+5);
                            votes.add(new Approver(user,"USER",decision,time));
                        }
                    }
                    steps.add(new Step(name,required,List.copyOf(votes),stepState));
                }
            }
        }
        var remaining=new LinkedHashSet<Approver>();
        if("Open".equals(phase)){
            for(JsonNode group:array(reads.verifiedGet(b,intentPath+"/remaining-users"),32)){
                UUID d=domain(group,b);
                for(JsonNode user:array(group.path("users"),256)){
                    remaining.add(new Approver(d+"/"+id(user),"USER","PENDING",null));
                    check(remaining.size()<=256);
                }
            }
        }
        check(data.equals(trusted(reads.verifiedGet(b,intentPath),intent)));
        verifyFresh(command,b,now);
        return new Snapshot(command,policies.isEmpty()?"-":String.join(",",policies),
            phase.toUpperCase(Locale.ROOT),now,List.copyOf(steps),List.copyOf(remaining));
    }
}
