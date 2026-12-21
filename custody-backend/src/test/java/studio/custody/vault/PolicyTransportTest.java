package studio.custody.vault;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class PolicyTransportTest {
    @Test void bindsRoutesToServerManagedIdentifiers(){
        UUID d=UUID.randomUUID(),r=UUID.randomUUID(),p=UUID.randomUUID();
        var b=new Ripple143PolicyReader.Binding(d,r,Set.of(d,p));
        String root="/v1/domains/"+d;
        assertTrue(PolicyTransport.permitted(b,root+"/requests/"+r));
        assertTrue(PolicyTransport.permitted(b,root+"/intents/"+r+"/remaining-users"));
        assertTrue(PolicyTransport.permitted(b,"/v1/domains/"+p+"/policies/"+r));
        assertFalse(PolicyTransport.permitted(b,root+"/requests/"+p));
        assertFalse(PolicyTransport.permitted(b,"/v1/domains/"+p+"/intents/"+r));
        assertFalse(PolicyTransport.permitted(b,"/v1/domains/"+UUID.randomUUID()+"/policies/"+r));
        assertFalse(PolicyTransport.permitted(b,root+"/intents/"+r+"?query"));
        assertFalse(PolicyTransport.permitted(b,root+"/intents/"+r+"/approve"));
        assertFalse(PolicyTransport.permitted(b,"//other.invalid/api"));
    }
    @Test void originMustBeBareHttps(){
        for(String uri:List.of("http://service","https://u@service","https://service/path","https://service?a"))
            assertThrows(IllegalArgumentException.class,()->new PolicyTransport(URI.create(uri),null,null));
    }
}
