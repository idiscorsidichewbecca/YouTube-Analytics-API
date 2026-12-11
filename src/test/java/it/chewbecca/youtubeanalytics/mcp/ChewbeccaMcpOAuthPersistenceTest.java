package it.chewbecca.youtubeanalytics.mcp;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChewbeccaMcpOAuthPersistenceTest {
    private static final String REDIRECT = "https://chatgpt.com/connector_platform_oauth_redirect";
    private static final String TEST_SECRET = "test-only-client-secret-not-for-production";
    private final ChewbeccaMcpOAuthConfig config = new ChewbeccaMcpOAuthConfig();

    private String secretHash() {
        return "{bcrypt}" + new BCryptPasswordEncoder().encode(TEST_SECRET);
    }

    @Test
    void clientSecretProviderRecognizesTheConfiguredBcryptFormat() {
        var clientId = "chewbecca-chatgpt-automation";
        var clients = config.registeredClientRepository(REDIRECT, "", REDIRECT, secretHash());
        var provider = new ClientSecretAuthenticationProvider(clients, new InMemoryOAuth2AuthorizationService());
        provider.setPasswordEncoder(new BCryptPasswordEncoder());

        ChewbeccaMcpOAuthConfig.configureClientSecretEncoder(List.of(provider));

        var token = new OAuth2ClientAuthenticationToken(clientId, ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
            TEST_SECRET, Map.of());
        assertThat(provider.authenticate(token).isAuthenticated()).isTrue();
        var incorrect = new OAuth2ClientAuthenticationToken(clientId, ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
            "incorrect-secret", Map.of());
        assertThatThrownBy(() -> provider.authenticate(incorrect)).isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void publicModeRequiresPkceAndRotatesRefreshTokens() {
        var clients = config.registeredClientRepository(REDIRECT, "", REDIRECT, "");
        var client = clients.findByClientId("chewbecca-chatgpt");
        assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.NONE);
        assertThat(client.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(
            AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(client.getTokenSettings().isReuseRefreshTokens()).isFalse();
        assertThat(clients.findByClientId("chewbecca-chatgpt-automation")).isNull();
    }

    @Test
    void confidentialModeRequiresPkceAndRotatesRefreshTokens() {
        var client = config.registeredClientRepository(REDIRECT, secretHash(), REDIRECT, "")
            .findByClientId("chewbecca-chatgpt");
        assertThat(client.getClientAuthenticationMethods()).containsExactlyInAnyOrder(
            ClientAuthenticationMethod.CLIENT_SECRET_BASIC, ClientAuthenticationMethod.CLIENT_SECRET_POST);
        assertThat(client.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(
            AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(client.getClientSettings().isRequireAuthorizationConsent()).isTrue();
        assertThat(client.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(Duration.ofMinutes(30));
        assertThat(client.getTokenSettings().getRefreshTokenTimeToLive()).isEqualTo(Duration.ofDays(30));
        assertThat(client.getTokenSettings().isReuseRefreshTokens()).isFalse();
        assertThatThrownBy(() -> config.registeredClientRepository(REDIRECT, "plaintext", REDIRECT, ""))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void automationClientHasItsOwnIdAndCallbackWithoutChangingTheExistingClient() {
        var callback = "https://chatgpt.com/oauth/preview-callback";
        var automationHash = secretHash();
        var original = config.registeredClientRepository(REDIRECT, "", REDIRECT, "")
            .findByClientId("chewbecca-chatgpt");
        var clients = config.registeredClientRepository(REDIRECT, "", callback, automationHash);
        assertThat(clients.findByClientId("chewbecca-chatgpt")).usingRecursiveComparison().isEqualTo(original);

        var automation = clients.findByClientId("chewbecca-chatgpt-automation");
        assertThat(automation.getId()).isNotEqualTo(original.getId());
        assertThat(automation.getRedirectUris()).containsExactly(callback);
        assertThat(automation.getClientSecret()).isEqualTo(automationHash);
        assertThat(automation.getScopes()).containsExactlyInAnyOrder("shorts:read", "shorts:write");
        assertThat(automation.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(automation.getClientAuthenticationMethods()).containsExactlyInAnyOrder(
            ClientAuthenticationMethod.CLIENT_SECRET_BASIC, ClientAuthenticationMethod.CLIENT_SECRET_POST);
        assertThat(automation.getAuthorizationGrantTypes()).contains(AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(automation.getTokenSettings().isReuseRefreshTokens()).isFalse();
    }

    @Test
    void authorizationAndConsentSurviveServiceRecreation() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
            .setType(EmbeddedDatabaseType.H2)
            .addScript("classpath:db/migration/V19__mcp_oauth_authorizations.sql")
            .build();
        try {
            var jdbc = new JdbcTemplate(database);
            var automationHash = secretHash();
            var clients = config.registeredClientRepository(REDIRECT, "", REDIRECT, automationHash);
            var client = clients.findByClientId("chewbecca-chatgpt-automation");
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
            var reopenedClients = config.registeredClientRepository(REDIRECT, "", REDIRECT, automationHash);
            var recreated = config.mcpAuthorizationService(jdbc, reopenedClients);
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
