package studio.custody.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/**
 * On-prem configuration: custody.security.issuer, custody.security.audience and
 * custody.security.jwk-set-uri (HTTPS, Nimbus RS256). A trusted JwtDecoder bean
 * may replace Nimbus. Provide LiveAuthority and SignatureVerifier separately.
 * Tokens require iss, aud, sub, firm, person, role, jti, iat, exp. Decisions
 * also require digest = SHA256 of compact JSON ["custody-decision-v1",digest,
 * decision], lowercase hex, and mfa_at (Unix seconds). A transaction token
 * cannot authorize other routes. No signing material is stored here.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain custodySecurity(HttpSecurity http, ObjectProvider<JwtDecoder> decoders,
             ObjectProvider<LiveAuthority> authorities, ObjectProvider<SignatureVerifier> signatures,
             ApplicationEventPublisher events, org.springframework.core.env.Environment env,
             @Value("${custody.security.issuer:}") String issuer,
             @Value("${custody.security.audience:}") String audience,
             @Value("${custody.security.jwk-set-uri:}") String uri) throws Exception {
        JwtDecoder decoder = decoders.getIfAvailable();
        if (decoder == null && uri.startsWith("https://")) {
            decoder = NimbusJwtDecoder.withJwkSetUri(uri).build();
        }
        var guard = new PlatformGuard(decoder, issuer, audience, authorities.getIfAvailable(),
                signatures.getIfAvailable(), events,env.matchesProfiles("prod") ||
                    env.getProperty("custody.security.certificate-binding",Boolean.class,false));
        return http
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(a -> a.anyRequest().authenticated())
                .addFilterBefore(guard, AnonymousAuthenticationFilter.class)
                .build();
    }
}
