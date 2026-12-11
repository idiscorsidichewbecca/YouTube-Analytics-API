package it.chewbecca.youtubeanalytics.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.chewbecca.youtubeanalytics.chatgpt.ChatGptBridgeAuthenticationFilter;
import it.chewbecca.youtubeanalytics.chatgpt.ChatGptBridgeProperties;
import it.chewbecca.youtubeanalytics.config.AppSecurityProperties;
import it.chewbecca.youtubeanalytics.config.SecurityConfig;
import it.chewbecca.youtubeanalytics.security.ApiKeyAuthenticationFilter;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Base64;
import javax.sql.DataSource;
import org.springframework.mock.web.MockHttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig({ChewbeccaMcpOAuthConfig.class, SecurityConfig.class, McpPublicRefreshFlowTest.WebTestConfig.class})
@TestPropertySource(properties = "app.mcp.enabled=true")
class McpPublicRefreshFlowTest {
    private static final String ISSUER = "https://example.test";
    private static final String REDIRECT = "https://chatgpt.com/connector_platform_oauth_redirect";
    private static final String ADMIN_USER = "owner";
    private static final String ADMIN_PASSWORD = "local-test-password";
    private static final String CLIENT = McpPublicRefresh.CLIENT_ID;
    private static final String VERIFIER = "integration-test-pkce-verifier-with-adequate-length-1234";

    @Autowired private WebApplicationContext context;
    @Autowired private JwtDecoder decoder;
    @Autowired private RegisteredClientRepository clients;
    @Autowired private OAuth2AuthorizationConsentService consents;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mvc;
    private final ObjectMapper json = new ObjectMapper();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        var keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(3072);
        var key = Base64.getEncoder().encodeToString(keys.generateKeyPair().getPrivate().getEncoded());
        registry.add("app.mcp.public-url", () -> ISSUER);
        registry.add("app.mcp.redirect-uri", () -> REDIRECT);
        registry.add("app.mcp.signing-private-key-pkcs8-b64", () -> key);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var client = clients.findByClientId(CLIENT);
        consents.save(OAuth2AuthorizationConsent.withId(client.getId(), ADMIN_USER)
                .authority(new SimpleGrantedAuthority("SCOPE_shorts:read")).build());
    }

    @Test
    void existingClientRefreshesWithoutLoginAndReplayInvalidatesTheLatestToken() throws Exception {
        mvc.perform(get("/.well-known/oauth-authorization-server"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token_endpoint_auth_methods_supported", hasItem("none")));
        var first = initialTokens();
        var refresh = first.path("refresh_token").asText();
        assertThat(refresh).isNotBlank();
        assertThat(decoder.decode(first.path("access_token").asText()).getAudience()).containsExactly(ISSUER + "/mcp");

        mvc.perform(refresh(refresh).param("scope", "shorts:write"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_scope"));
        var second = response(refresh(refresh));
        var third = response(refresh(second.path("refresh_token").asText()));
        assertThat(second.path("refresh_token").asText()).isNotBlank().isNotEqualTo(refresh);
        assertThat(third.path("refresh_token").asText()).isNotBlank().isNotEqualTo(second.path("refresh_token").asText());
        assertThat(jdbc.queryForObject("select count(*) from mcp_retired_refresh_token", Integer.class)).isEqualTo(2);
        assertThat(decoder.decode(third.path("access_token").asText()).getAudience()).containsExactly(ISSUER + "/mcp");

        mvc.perform(refresh(refresh))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_grant"));
        mvc.perform(refresh(third.path("refresh_token").asText()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_grant"));
        assertThat(jdbc.queryForObject("select count(*) from mcp_retired_refresh_token", Integer.class)).isZero();
    }

    @Test
    void adminLoginRejectsWrongPassword() throws Exception {
        mvc.perform(post("/login").param("username", ADMIN_USER).param("password", "wrong-password"))
                .andExpect(redirectedUrl("/login?error")).andExpect(unauthenticated());
    }

    private JsonNode initialTokens() throws Exception {
        var login = mvc.perform(post("/login").param("username", ADMIN_USER).param("password", ADMIN_PASSWORD))
                .andExpect(status().is3xxRedirection()).andExpect(authenticated().withUsername(ADMIN_USER)).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        var authorize = mvc.perform(get("/oauth2/authorize").session(session)
                .queryParam("response_type", "code").queryParam("client_id", CLIENT).queryParam("redirect_uri", REDIRECT)
                .queryParam("scope", "shorts:read").queryParam("state", "test-state")
                .queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        var code = UriComponentsBuilder.fromUriString(authorize).build().getQueryParams().getFirst("code");
        assertThat(code).isNotBlank();
        return response(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code").param("client_id", CLIENT)
                .param("redirect_uri", REDIRECT).param("code", code).param("code_verifier", VERIFIER));
    }

    private JsonNode response(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static MockHttpServletRequestBuilder refresh(String refreshToken) {
        return post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token").param("client_id", CLIENT).param("refresh_token", refreshToken);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    static class WebTestConfig {
        @Bean
        AppSecurityProperties securityProperties() {
            return new AppSecurityProperties(ADMIN_USER, ADMIN_PASSWORD, null, null, false);
        }

        @Bean
        ApiKeyAuthenticationFilter apiKeyFilter(AppSecurityProperties properties) {
            return new ApiKeyAuthenticationFilter(properties, new ObjectMapper());
        }

        @Bean
        ChatGptBridgeAuthenticationFilter bridgeFilter() {
            return new ChatGptBridgeAuthenticationFilter(new ChatGptBridgeProperties(false, null, null));
        }

        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase database() {
            return new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2)
                    .addScript("classpath:db/migration/V19__mcp_oauth_authorizations.sql")
                    .addScript("classpath:db/migration/V20__mcp_refresh_rotation.sql").build();
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource source) {
            return new JdbcTemplate(source);
        }
    }
}
