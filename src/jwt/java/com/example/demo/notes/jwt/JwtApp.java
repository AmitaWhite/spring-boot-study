package com.example.demo.notes.jwt;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 실험용 앱 — 레포 앱(DemoApplication)과 따로 127.0.0.1:18320 에 뜬다.
 *   POST /api/login?user=   토큰 발급 (role 은 ROLES 에서, 15분, jti 는 UUID)
 *   GET  /api/me            로그인한 사람과 권한
 *   GET  /api/admin         ROLE_ADMIN 만
 *   POST /api/logout        jwt.deny=true 면 jti 를 막을 목록에 넣는다. 아니면 아무것도 안 한다
 *   POST /api/demote?user=  그 사람의 권한을 USER 로 내린다 (저장소만 바뀐다)
 *   POST /api/transfer      돈을 옮기는 척 (CSRF 실험)
 * 설정: jwt.deny=true(막을 목록) · jwt.cookie=true(토큰을 쿠키 AT 에서 읽는다) · jwt.short=true(검증 키 16바이트)
 */
@SpringBootApplication
public class JwtApp {

    /** HS256 비밀 키. 실험이라 코드에 둔다 — 실제로는 이렇게 하지 않는다(노트 2절). 34바이트. */
    static final byte[] SECRET = "jwt-lab-secret-0123456789abcdefghij".getBytes(StandardCharsets.UTF_8);

    static final Set<String> DENY = ConcurrentHashMap.newKeySet();
    static final Map<String, String> ROLES = new ConcurrentHashMap<>();

    static NimbusJwtDecoder decoder(byte[] secret) {
        return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret, "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    static String issue(JwtEncoder enc, String user, String role, Instant now) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(user)
                .claim("role", role)
                .issuedAt(now)
                .expiresAt(now.plus(15, ChronoUnit.MINUTES))
                .id(UUID.randomUUID().toString())
                .build();
        return enc.encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${jwt.deny:false}") boolean deny, @Value("${jwt.short:false}") boolean shortKey) {
        // jwt.short=true 면 검증 키를 앞 16바이트로 잘라 "짧은 키로 설정한 서버"를 흉내 낸다
        NimbusJwtDecoder d = decoder(shortKey ? java.util.Arrays.copyOf(SECRET, 16) : SECRET);
        OAuth2TokenValidator<Jwt> v = JwtValidators.createDefault();
        if (deny) {
            OAuth2TokenValidator<Jwt> denyList = jwt -> DENY.contains(jwt.getId())
                    ? OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "logged out jti", null))
                    : OAuth2TokenValidatorResult.success();
            v = new DelegatingOAuth2TokenValidator<>(v, denyList);
        }
        d.setJwtValidator(v);
        return d;
    }

    @Bean
    JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(SECRET));
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, @Value("${jwt.cookie:false}") boolean cookie) throws Exception {
        JwtGrantedAuthoritiesConverter g = new JwtGrantedAuthoritiesConverter();
        g.setAuthoritiesClaimName("role");
        g.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(g);
        http.authorizeHttpRequests(a -> a.requestMatchers("/api/login")
                        .permitAll()
                        .requestMatchers("/api/admin")
                        .hasRole("ADMIN")
                        .anyRequest()
                        .authenticated())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(cs -> cs.ignoringRequestMatchers("/api/login"))
                .oauth2ResourceServer(o -> {
                    o.jwt(j -> j.jwtAuthenticationConverter(c));
                    if (cookie) {
                        o.bearerTokenResolver(req -> {
                            if (req.getCookies() == null) return null;
                            for (Cookie k : req.getCookies()) if (k.getName().equals("AT")) return k.getValue();
                            return null;
                        });
                    }
                });
        return http.build();
    }

    @RestController
    static class Api {
        private final JwtEncoder enc;

        Api(JwtEncoder enc) {
            this.enc = enc;
        }

        @PostMapping("/api/login")
        String login(@RequestParam String user) {
            return issue(enc, user, ROLES.getOrDefault(user, "USER"), Instant.now());
        }

        @GetMapping("/api/me")
        String me(Authentication a) {
            return a.getName() + " " + a.getAuthorities();
        }

        @GetMapping("/api/admin")
        String admin(Authentication a) {
            return "admin page for " + a.getName();
        }

        @PostMapping("/api/logout")
        String logout(Authentication a) {
            Jwt jwt = (Jwt) a.getPrincipal();
            DENY.add(jwt.getId()); // jwt.deny=false 면 아무도 이 목록을 보지 않는다
            return "bye " + a.getName();
        }

        @PostMapping("/api/demote")
        String demote(@RequestParam String user) {
            ROLES.put(user, "USER");
            return user + " -> USER";
        }

        @PostMapping("/api/transfer")
        String transfer(Authentication a) {
            return "transferred by " + a.getName();
        }
    }
}
