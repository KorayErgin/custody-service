package studio.custody.bff;

import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"custody.demo=false","custody.backend=","custody.origin="})
class StaticBoundaryTest {
    @LocalServerPort int port;

    @Test void uiAndDisabledApiShareTheSameOrigin() throws Exception {
        try(var client=HttpClient.newHttpClient()){
            var base=URI.create("http://127.0.0.1:"+port+"/");
            var page=client.send(HttpRequest.newBuilder(base).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,page.statusCode());
            assertTrue(page.body().contains("<html"));
            assertTrue(page.headers().firstValue("Content-Security-Policy").orElseThrow().contains("connect-src 'self'"));
            for(String asset:new String[]{"console.js","console.css"}){
                assertTrue(page.body().contains("/"+asset));
                var response=client.send(HttpRequest.newBuilder(base.resolve(asset)).build(),HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200,response.statusCode());
                assertTrue(response.body().length>100);
            }
            for(String path:new String[]{"app.js","node_modules/react/index.js","src/browser.jsx","v1/operations/overview","bff/operations/overview","README.md"}){
                var response=client.send(HttpRequest.newBuilder(base.resolve(path)).build(),HttpResponse.BodyHandlers.ofString());
                assertEquals(path.startsWith("bff")?503:404,response.statusCode());
            }
        }
    }
}
