package studio.custody.core;

import java.time.Instant;
import java.util.List;
import studio.custody.vault.*;

final class DemoPolicyReader implements PolicyReader {
    public Snapshot current(VaultPort.Command c){
        long now=Instant.now().getEpochSecond();
        boolean hot=c.payload().contains("\"mode\":\"hot\"");
        var desk=new Step("Operasyon",1,List.of(new Approver("Vardiya A","GROUP","APPROVED",now-15)),"APPROVED");
        var risk=new Step("Risk",hot?1:2,List.of(new Approver("Risk 01","USER","PENDING",null),
            new Approver("Risk 02","USER","PENDING",null)));
        return new Snapshot(c,"Demo · "+(hot?"Sıcak":"Soğuk"),"OPEN",now,
            List.of(desk,new Step("Risk",risk.required(),List.of(),"OPEN")),risk.approvers());
    }
}
