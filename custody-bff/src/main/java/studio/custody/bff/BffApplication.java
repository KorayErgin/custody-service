package studio.custody.bff;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@SpringBootApplication
public class BffApplication {
    public static void main(String[] args){ SpringApplication.run(BffApplication.class,args); }

    @Bean
    Gateway gateway(Environment env, ObjectProvider<SessionSigner> signer,
                    @Value("${custody.demo:false}") boolean demo,
                    @Value("${custody.backend:}") String backend,
                    @Value("${custody.origin:}") String origin) {
        if(demo){
            if(env.matchesProfiles("prod","production") ||
                !"127.0.0.1".equals(env.getProperty("server.address")) ||
                !"18180".equals(env.getProperty("server.port")) || !backend.isEmpty() || !origin.isEmpty())
                throw new IllegalStateException("Demo requires isolated loopback settings");
            var secret=env.getProperty("custody.demo.secret","");
            return new Gateway(URI.create("http://127.0.0.1:18181"),"",true,demoSigner(secret));
        }
        var trusted=signer.getIfAvailable();
        if(trusted==null)return new Gateway(null,"",false,null);
        return new Gateway(httpsOrigin(backend),httpsOrigin(origin).toString(),false,trusted);
    }

    static URI httpsOrigin(String raw){
        var uri=URI.create(raw);
        if(!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null ||
            uri.getQuery()!=null || uri.getFragment()!=null || !uri.getPath().isEmpty())
            throw new IllegalArgumentException("HTTPS origin required");
        return uri;
    }

    static SessionSigner demoSigner(String secret){
        if(!secret.matches("[A-Fa-f0-9]{64}"))throw new IllegalStateException("Missing demo credential");
        return (session,role,method,path,key,body)->{
            String signature=null;
            var parts=session.split("[.]");
            String identity=parts[0]+"."+role+("checker".equals(role)?parts[1]:"");
            String token=secret+"."+identity;
            if("POST".equals(method)){
                try{
                    var mac=Mac.getInstance("HmacSHA256");
                    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
                    mac.update((identity+"\n"+method+"\n"+path+"\n"+key+"\n").getBytes(StandardCharsets.UTF_8));
                    signature=identity+"."+HexFormat.of().formatHex(mac.doFinal(body));
                    if("checker".equals(role)){
                        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
                        var data=mapper.readTree(body);
                        byte[] msg=mapper.writeValueAsBytes(java.util.List.of("custody-decision-v1",data.get("digest").asText(),data.get("decision").asText()));
                        token+="."+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(msg));
                    }
                }catch(java.security.GeneralSecurityException | java.io.IOException e){throw new IllegalStateException("Signing unavailable");}
            }
            return new SessionSigner.Proof(token,signature,parts[0]);
        };
    }
}
