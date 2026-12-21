package studio.custody.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ProductionGuardTest {
    private ApplicationContextRunner base() {
        return new ApplicationContextRunner().withUserConfiguration(ProductionGuard.class)
            .withInitializer(c->c.getEnvironment().setActiveProfiles("prod"))
            .withPropertyValues("custody.books.enabled=true","spring.flyway.enabled=false","server.ssl.enabled=true","server.ssl.client-auth=need",
                "spring.datasource.url=jdbc:postgresql://db/proxy?sslmode=verify-full",
                "custody.security.issuer=https://id.invalid","custody.security.audience=proxy",
                "custody.security.jwk-set-uri=https://id.invalid/keys",
                "spring.rabbitmq.ssl.enabled=true","spring.kafka.properties.security.protocol=SSL");
    }

    private ApplicationContextRunner configured() {
        return base().withBean(LiveAuthority.class,()->(a,id)->false)
                .withBean(SignatureVerifier.class,()->r->null);
    }

    @Test void productionOnly() {
        new ApplicationContextRunner().withUserConfiguration(ProductionGuard.class)
            .run(c->assertThat(c).doesNotHaveBean(ProductionGuard.class));
        configured().withPropertyValues("custody.bridge.enabled=true")
            .run(c->assertThat(c).hasSingleBean(ProductionGuard.class));
    }

    @Test void ambiguousProductionAliasAlwaysStopsStartup(){
        configured().withInitializer(c->c.getEnvironment().setActiveProfiles("production"))
            .run(c->assertThat(c.getStartupFailure()).hasMessageContaining("use prod"));
        configured().withInitializer(c->c.getEnvironment().setActiveProfiles("prod","production"))
            .run(c->assertThat(c.getStartupFailure()).hasMessageContaining("use prod"));
    }

    @Test void missingPlatformBeansBlockStartup() {
        base().run(c->assertThat(c.getStartupFailure()).hasMessageContaining("LiveAuthority"));
        base().withBean(LiveAuthority.class,()->(a,id)->false)
            .run(c->assertThat(c.getStartupFailure()).hasMessageContaining("SignatureVerifier"));
    }

    @ParameterizedTest @ValueSource(strings={
        "custody.bridge.isolated=false","custody.books.enabled=false","spring.flyway.enabled=true","server.ssl.enabled=false","server.ssl.client-auth=want",
        "spring.datasource.url=jdbc:postgresql://db/proxy?sslmode=require",
        "spring.datasource.url=jdbc:postgresql://db/proxy?sslmode=verify-full&sslmode=disable",
        "spring.flyway.url=jdbc:postgresql://db/proxy",
        "spring.datasource.hikari.jdbc-url=jdbc:postgresql://db/proxy",
        "custody.security.issuer=http://id.invalid","custody.security.audience=",
        "custody.security.jwk-set-uri=https://user@id.invalid/keys",
        "custody.dispatch.enabled=true","spring.rabbitmq.ssl.enabled=false",
        "spring.rabbitmq.ssl.verify-hostname=false","spring.rabbitmq.ssl.validate-server-certificate=false",
        "spring.kafka.properties.security.protocol=PLAINTEXT",
        "spring.kafka.producer.properties.security.protocol=PLAINTEXT",
        "spring.kafka.producer.properties.ssl.endpoint.identification.algorithm=",
        "spring.kafka.admin.properties.ssl.endpoint.identification.algorithm=none"
    })
    void refusesIncompleteProduction(String change) {
        configured().withPropertyValues("custody.bridge.enabled=true",change)
            .run(c->assertThat(c.getStartupFailure()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production control required"));
    }
}
