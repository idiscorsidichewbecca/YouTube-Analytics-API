package it.chewbecca.youtubeanalytics.mcp;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChewbeccaMcpOAuthPersistenceTest {
    private static final String REDIRECT = "https://chatgpt.com/connector_platform_oauth_redirect";
    private final ChewbeccaMcpOAuthConfig config = new ChewbeccaMcpOAuthConfig();

    private String secretHash() {
        return "{bcrypt}" + new BCryptPasswordEncoder().encode("test-only-client-secret-not-for-production");
    }

    @Test
    void publicModeRemainsPkceOnlyAndCannotRefresh() {
        var client = config.registeredClientRepository(REDIRECT, "").findByClientId("chewbecca-chatgpt");
        assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.NONE);
        assertThat(client.getAuthorizationGrantTypes()).containsExactly(AuthorizationGrantType.AUTHORIZATION_CODE);
        assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
    }

    @Test
    void confidentialModeRequiresPkceAndRotatesRefreshTokens() {
        var client = config.registeredClientRepository(REDIRECT, secretHash()).findByClientId("chewbecca-chatgpt");
        assertThat(client.getClientAuthenticationMethods()).containsExactlyInAnyOrder(
            ClientAuthenticationMethod.CLIENT_SECRET_BASIC, ClientAuthenticationMethod.CLIENT_SECRET_POST);
        assertThat(client.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(
            AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(client.getClientSettings().isRequireAuthorizationConsent()).isTrue();
        assertThat(client.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(Duration.ofMinutes(30));
        assertThat(client.getTokenSettings().getRefreshTokenTimeToLive()).isEqualTo(Duration.ofDays(30));
        assertThat(client.getTokenSettings().isReuseRefreshTokens()).isFalse();
        assertThatThrownBy(() -> config.registeredClientRepository(REDIRECT, "plaintext"))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void authorizationAndConsentSurviveServiceRecreation() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
            .setType(EmbeddedDatabaseType.H2)
            .addScript("classpath:db/migration/V19__mcp_oauth_authorizations.sql")
            .build();
        try {
            var jdbc = new JdbcTemplate(database);
            var clients = config.registeredClientRepository(REDIRECT, secretHash());
            var client = clients.findByClientId("chewbecca-chatgpt");
            Instant now = Instant.now();
            var token = new OAuth2RefreshToken("test-refresh-value", now, now.plus(Duration.ofDays(30)));
            var authorization = OAuth2Authorization.withRegisteredClient(client)
                .principalName("owner")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .refreshToken(token)
                .build();
            config.mcpAuthorizationService(jdbc, clients).save(authorization);
            var consent = OAuth2AuthorizationConsent.withId(client.getId(), "owner")
                .authority(new SimpleGrantedAuthority("SCOPE_shorts:read")).build();
            config.mcpAuthorizationConsentService(jdbc, clients).save(consent);
            var recreated = config.mcpAuthorizationService(jdbc, clients);
            assertThat(recreated.findByToken(token.getTokenValue(), OAuth2TokenType.REFRESH_TOKEN))
                .isNotNull().extracting(OAuth2Authorization::getId).isEqualTo(authorization.getId());
            assertThat(config.mcpAuthorizationConsentService(jdbc, clients).findById(client.getId(), "owner"))
                .isEqualTo(consent);
            recreated.remove(authorization);
            assertThat(recreated.findByToken(token.getTokenValue(), OAuth2TokenType.REFRESH_TOKEN)).isNull();
        } finally {
            database.shutdown();
        }
    }
}
