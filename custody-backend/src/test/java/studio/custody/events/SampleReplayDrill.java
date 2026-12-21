package studio.custody.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in only. No network and no printing of customer samples. */
class SampleReplayDrill {
    private static final String DOMAIN="89b7a138-b12c-4db0-b099-d16529accc03";

    private void verify(Path dir,Map<String,String> expected) throws Exception {
        assertTrue(dir.isAbsolute() && Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS));
        var fixture=new EventBridgeTest();
        fixture.setup();
        var bridge=fixture.at(1000);
        for(var entry:expected.entrySet()){
            String type=entry.getKey();
            Path file=dir.resolve(type+".json");
            assertTrue(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS),type);
            byte[] raw;
            try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
                raw=input.readNBytes(900001);
            }
            assertTrue(raw.length>0 && raw.length<=900000,type);
            var event=VaultEvent.decode(raw,Set.of(DOMAIN));
            assertEquals(type,event.type());
            assertEquals(entry.getValue(),event.action());
            assertEquals(EventBridge.Result.STORED,bridge.ingest(raw),type);
            assertEquals(EventBridge.Result.DUPLICATE,bridge.ingest(raw),type);
            assertEquals(1,bridge.publish((topic,key,bytes)->{
                assertEquals("platform.all",topic);
                assertEquals(DOMAIN,key);
                assertTrue(Arrays.equals(raw,bytes),type);
            }));
        }
        assertEquals(expected.size(),fixture.count("bridge_effect"));
        assertEquals(0,fixture.count("bridge_quarantine"));
    }
    @Test void offlineSamples(@TempDir Path dir) throws Exception {
        String selected=System.getenv("CUSTODY_REPLAY_DIRECTORY");
        try(var in=getClass().getResourceAsStream("/event-actions.json")){
            Map<String,String> actions=new ObjectMapper().readValue(in,new com.fasterxml.jackson.core.type.TypeReference<>(){});
            assertEquals(39,actions.size());
            if(selected==null){
                var fixture=new EventBridgeTest();
                fixture.setup();
                fixture.referenceEvents(dir);
                verify(dir,actions);
                assertThrows(AssertionError.class,()->verify(dir,Map.of("AccountCreated","REVIEW_POLICY")));
                System.out.println("PASS 39 synthetic offline samples and wrong routing rejection");
            } else {
                verify(Path.of(selected),actions);
                System.out.println("PASS 39 supplied offline samples, routing and byte preservation");
            }
        }
    }
}
