package studio.custody.security;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import studio.custody.core.DispatchAuthority;
import studio.custody.vault.VaultPort;

/** Fail before normal singleton initialization, including Flyway and listeners.
 * This configuration gate cannot attest remote endpoints or custom bean behavior.
 */
@Component
@Profile({"prod","production"})
final class ProductionGuard implements BeanFactoryPostProcessor, EnvironmentAware {
    private Environment env;

    @Override public void setEnvironment(Environment environment) { env=environment; }

    @Override public void postProcessBeanFactory(ConfigurableListableBeanFactory factory) {
        // Only prod activates every runtime boundary and archival requirement.
        require(!env.matchesProfiles("production"), "use prod, not production");
        require(env.getProperty("server.ssl.enabled",Boolean.class,false)
                && "need".equalsIgnoreCase(env.getProperty("server.ssl.client-auth")), "server mTLS");
        postgres("spring.datasource.url");
        for (String key : Set.of("spring.datasource.hikari.jdbc-url","spring.flyway.url")) {
            if (env.containsProperty(key)) postgres(key);
        }
        https("custody.security.issuer");
        https("custody.security.jwk-set-uri");
        require(!env.getProperty("custody.security.audience","").isBlank(),"audience");
        require(!env.getProperty("spring.flyway.enabled",Boolean.class,true),"separate schema migration");
        require(env.getProperty("custody.books.enabled",Boolean.class,false), "daily books");
        unique(factory, LiveAuthority.class);
        unique(factory, SignatureVerifier.class);
        if (env.getProperty("custody.dispatch.enabled",Boolean.class,false)) {
            require(env.getProperty("custody.siem.enabled",Boolean.class,false), "SIEM");
            unique(factory, DispatchAuthority.class);
            unique(factory, VaultPort.class);
        }
        if (env.getProperty("custody.reconcile.enabled",Boolean.class,false)) unique(factory,VaultPort.class);
        if (env.getProperty("custody.bridge.enabled",Boolean.class,false)) brokers();
    }

    private void brokers() {
        require(env.getProperty("custody.bridge.isolated",Boolean.class,true),"platform topic isolation");
        Binder binder=Binder.get(env);
        var rabbit=binder.bindOrCreate("spring.rabbitmq", RabbitProperties.class);
        var ssl=rabbit.getSsl();
        require(ssl.determineEnabled() && ssl.isValidateServerCertificate()
                && ssl.isVerifyHostname(), "RabbitMQ TLS and hostname verification");
        var kafka=binder.bindOrCreate("spring.kafka", KafkaProperties.class);
        kafkaTls(kafka.buildProducerProperties(null));
        kafkaTls(kafka.buildAdminProperties(null));
    }

    private static void kafkaTls(Map<String,Object> properties) {
        require(Set.of("SSL","SASL_SSL").contains(properties.getOrDefault("security.protocol",""))
                && "https".equalsIgnoreCase(String.valueOf(properties.getOrDefault(
                        "ssl.endpoint.identification.algorithm","https"))), "Kafka TLS and hostname verification");
    }

    private void https(String key) {
        String value=env.getProperty(key,"");
        URI uri;
        try { uri=URI.create(value); }
        catch (IllegalArgumentException ignored) { throw new IllegalStateException("Invalid "+key); }
        require(value.startsWith("https://") && uri.getHost()!=null && uri.getUserInfo()==null
                && uri.getFragment()==null && uri.getRawQuery()==null,key);
    }

    private void postgres(String key) {
        String url=env.getProperty(key,"");
        // Allow a single explicit sslmode and optional root certificate path.
        require(url.matches("jdbc:postgresql://[^/?#@]+/[^/?#]+[?](sslrootcert=[^&#?]+&)?sslmode=verify-full")
                || url.matches("jdbc:postgresql://[^/?#@]+/[^/?#]+[?]sslmode=verify-full&sslrootcert=[^&#?]+"),
                key+" must use sslmode=verify-full");
    }

    private static void unique(ConfigurableListableBeanFactory factory,Class<?> type) {
        require(factory.getBeanNamesForType(type,true,false).length==1,type.getSimpleName());
    }

    private static void require(boolean valid,String control) {
        if (!valid) throw new IllegalStateException("Production control required: "+control);
    }
}
