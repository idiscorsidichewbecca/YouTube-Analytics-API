package it.chewbecca.youtubeanalytics.mcp;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.keygen.Base64StringKeyGenerator;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenContext;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Refresh rotation for the existing PKCE client. Spring still validates the grant, scopes and JWT claims. */
final class McpPublicRefresh implements AuthenticationProvider {
    static final String CLIENT_ID = "chewbecca-chatgpt";
    private static final String REFRESH_GRANT = AuthorizationGrantType.REFRESH_TOKEN.getValue();
    private final RegisteredClientRepository clients;
    private final OAuth2AuthorizationService authorizations;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Base64StringKeyGenerator tokenKeys = new Base64StringKeyGenerator(
            Base64.getUrlEncoder().withoutPadding(), 96);

    McpPublicRefresh(RegisteredClientRepository clients, OAuth2AuthorizationService authorizations, JdbcTemplate jdbc) {
        this.clients = clients;
        this.authorizations = authorizations;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    static Authentication convert(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())
                || !request.getRequestURI().equals(request.getContextPath() + "/oauth2/token")
                || !REFRESH_GRANT.equals(request.getParameter("grant_type"))
                || !CLIENT_ID.equals(request.getParameter("client_id"))
                || request.getHeader("Authorization") != null
                || request.getParameter("client_secret") != null || request.getParameter("client_assertion") != null) {
            return null;
        }
        String[] tokens = request.getParameterValues("refresh_token");
        if (request.getParameterValues("client_id").length != 1
                || request.getParameterValues("grant_type").length != 1
                || tokens == null || tokens.length != 1 || tokens[0].isBlank() || tokens[0].length() > 512) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return new OAuth2ClientAuthenticationToken(CLIENT_ID, ClientAuthenticationMethod.NONE, null,
                Map.of("grant_type", REFRESH_GRANT));
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        var client = (OAuth2ClientAuthenticationToken) authentication;
        if (!ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())
                || !CLIENT_ID.equals(client.getName())
                || !REFRESH_GRANT.equals(client.getAdditionalParameters().get("grant_type"))) {
            return null;
        }
        var registration = clients.findByClientId(CLIENT_ID);
        if (!isExistingPublicClient(registration)
                || !registration.getAuthorizationGrantTypes().contains(AuthorizationGrantType.REFRESH_TOKEN)) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
        }
        // This only identifies the public client. The next provider must authenticate the refresh token itself.
        return new OAuth2ClientAuthenticationToken(registration, ClientAuthenticationMethod.NONE, null);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2ClientAuthenticationToken.class.isAssignableFrom(authentication);
    }

    OAuth2RefreshToken initialToken(OAuth2TokenContext context) {
        if (!OAuth2TokenType.REFRESH_TOKEN.equals(context.getTokenType())
                || !AuthorizationGrantType.AUTHORIZATION_CODE.equals(context.getAuthorizationGrantType())
                || !isExistingPublicClient(context.getRegisteredClient())
                || !(context.getAuthorizationGrant().getPrincipal() instanceof OAuth2ClientAuthenticationToken client)
                || !ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())) {
            return null;
        }
        Instant now = Instant.now();
        return new OAuth2RefreshToken(tokenKeys.generateKey(), now,
                now.plus(context.getRegisteredClient().getTokenSettings().getRefreshTokenTimeToLive()));
    }

    Authentication rotate(AuthenticationProvider springRefresh, Authentication request) {
        var refresh = (OAuth2RefreshTokenAuthenticationToken) request;
        if (!(refresh.getPrincipal() instanceof OAuth2ClientAuthenticationToken client)
                || !client.isAuthenticated() || !isExistingPublicClient(client.getRegisteredClient())) {
            return springRefresh.authenticate(request);
        }

        String value = refresh.getRefreshToken();
        String hash = fingerprint(value);
        String clientId = client.getRegisteredClient().getId();
        Authentication result = transaction.execute(status -> {
            var current = authorizations.findByToken(value, OAuth2TokenType.REFRESH_TOKEN);
            String family = current != null ? current.getId()
                    : retiredFamilies(hash).stream().findFirst().orElse(null);
            if (family == null || jdbc.queryForList("""
                    select id from oauth2_authorization where id=? and registered_client_id=? for update
                    """, String.class, family, clientId).isEmpty()) {
                return null;
            }
            // Re-read under the row lock: a concurrent refresh may already have consumed this token.
            var locked = authorizations.findById(family);
            var currentRefresh = locked.getRefreshToken();
            if (currentRefresh != null && value.equals(currentRefresh.getToken().getTokenValue())) {
                Authentication refreshed = springRefresh.authenticate(request);
                jdbc.update("insert into mcp_retired_refresh_token (token_hash, authorization_id) values (?,?)",
                        hash, family);
                return refreshed;
            }
            if (retiredFamilies(hash).contains(family)) {
                authorizations.remove(locked);
            }
            return null;
        });
        if (result == null) {
            // On replay, the revocation must commit before Spring sends invalid_grant to the client.
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        }
        return result;
    }

    private List<String> retiredFamilies(String hash) {
        return jdbc.queryForList("select authorization_id from mcp_retired_refresh_token where token_hash=?",
                String.class, hash);
    }

    private static boolean isExistingPublicClient(RegisteredClient registration) {
        return registration != null && CLIENT_ID.equals(registration.getClientId())
                && registration.getClientAuthenticationMethods().contains(ClientAuthenticationMethod.NONE);
    }

    private static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
