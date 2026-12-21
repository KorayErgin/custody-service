package studio.custody.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="custody.siem.enabled",havingValue="true")
class SiemConfiguration {
    private static final ObjectMapper JSON=new ObjectMapper();

    static URI endpoint(String value) {
        URI target=URI.create(value);
        if(!"https".equals(target.getScheme()) || target.getHost()==null ||
            target.getRawUserInfo()!=null || target.getRawQuery()!=null ||
            target.getRawFragment()!=null || target.getPort()==0 || target.getPort()>65535)
            throw new IllegalArgumentException("Invalid SIEM endpoint");
        return target;
    }

    private KeyStore load(Environment env,String name,char[] password) throws Exception {
        Path path=Path.of(env.getRequiredProperty("custody.siem."+name));
        if(password.length==0 || !path.isAbsolute() || !Files.isRegularFile(path))
            throw new IllegalArgumentException("Invalid SIEM store");
        KeyStore store=KeyStore.getInstance("PKCS12");
        try(var in=Files.newInputStream(path)){
            store.load(in,password);
        }
        if(store.size()==0)throw new IllegalArgumentException("Empty SIEM store");
        return store;
    }

    @Bean(destroyMethod="close")
    HttpClient siemHttpClient(Environment env) throws Exception {
        char[] keyPassword=env.getRequiredProperty("custody.siem.key-store-password").toCharArray();
        char[] trustPassword=env.getRequiredProperty("custody.siem.trust-store-password").toCharArray();
        try{
            var identity=load(env,"key-store",keyPassword);
            var trust=load(env,"trust-store",trustPassword);
            int keys=0;
            for(var alias:Collections.list(identity.aliases())){
                if(identity.entryInstanceOf(alias,KeyStore.PrivateKeyEntry.class)){
                    ((X509Certificate)identity.getCertificate(alias)).checkValidity();
                    keys++;
                }
            }
            if(keys!=1)throw new IllegalArgumentException("One SIEM client key required");
            for(var alias:Collections.list(trust.aliases()))
                if(!trust.isCertificateEntry(alias))throw new IllegalArgumentException("Trust certificates only");
            var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            km.init(identity,keyPassword);
            var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tm.init(trust);
            var context=SSLContext.getInstance("TLS");
            context.init(km.getKeyManagers(),tm.getTrustManagers(),null);
            var params=context.getDefaultSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            params.setProtocols(new String[]{"TLSv1.3","TLSv1.2"});
            return HttpClient.newBuilder().sslContext(context).sslParameters(params)
                .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
        } finally {
            Arrays.fill(keyPassword,'\0');
            Arrays.fill(trustPassword,'\0');
        }
    }

    static HttpRequest request(URI target, SiemDelivery.Alert alert) throws IOException {
        if(!alert.id().matches("[a-f0-9]{32}") || !alert.code().matches("[A-Z_]{1,64}"))
            throw new IOException("Invalid alert");
        return HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(5))
            .header("Content-Type","application/json")
            .header("Idempotency-Key",alert.id())
            .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(alert))).build();
    }

    static boolean confirmed(int status,List<String> ids,String expected,boolean clientCertificate){
        return clientCertificate && (status==200 || status==204) && ids.equals(List.of(expected));
    }

    @Bean
    SiemDelivery siemDelivery(Ledger ledger,Environment env,
            @org.springframework.beans.factory.annotation.Qualifier("siemHttpClient") HttpClient client){
        URI target=endpoint(env.getRequiredProperty("custody.siem.endpoint"));
        return new SiemDelivery(ledger,alert->{
            var call=client.sendAsync(request(target,alert),HttpResponse.BodyHandlers.discarding());
            try {
                var response=call.get(6,TimeUnit.SECONDS);
                boolean local=response.sslSession().map(SSLSession::getLocalCertificates)
                    .filter(chain->chain.length>0).isPresent();
                return confirmed(response.statusCode(),response.headers().allValues("X-Alert-Id"),alert.id(),local);
            } catch(TimeoutException e){
                throw new HttpTimeoutException("SIEM timeout");
            } catch(ExecutionException e){
                if(e.getCause() instanceof HttpTimeoutException timeout) throw timeout;
                throw new IOException("SIEM send failed");
            } finally {
                if(!call.isDone())call.cancel(true);
            }
        });
    }
}
