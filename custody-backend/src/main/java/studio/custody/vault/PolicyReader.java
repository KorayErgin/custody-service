package studio.custody.vault;

import java.util.List;

/** Read through the institution's authenticated Policy API. No credentials or votes from the browser.
 * Adapter must verify domain, command binding, revision and source timestamp. No cached fallback. */
public interface PolicyReader {
    record Approver(String name,String type,String state,Long updated_at){}
    record Step(String name,Integer required,List<Approver> approvers,String state){
        public Step(String name,int required,List<Approver> approvers){
            this(name,required,approvers,"PENDING");
        }
    }
    record Snapshot(VaultPort.Command command,String policy,String state,long observedAt,List<Step> steps,List<Approver> remaining){
        public Snapshot(VaultPort.Command command,String policy,String state,long observedAt,List<Step> steps){
            this(command,policy,state,observedAt,steps,List.of());
        }
    }
    Snapshot current(VaultPort.Command command);
}
