# MCP OAuth refresh rollout

## Existing ChatGPT connection

The public `chewbecca-chatgpt` client uses authorization code with S256 PKCE and receives a rotating refresh token. Grants issued before this update need one reconnection to receive their first refresh token. Keep the existing app, client ID and redirect URI. Apply migrations V19 and V20. Verify a read-only `chewbecca_hub_status` call after the 30-minute access-token lifetime in the scheduled context. A replayed public refresh token invalidates that grant, requiring reconnection.

## Original confidential-mode rollout (historical)

The previous public PKCE client cannot obtain refresh tokens in Spring Authorization Server 1.5.8. The access token expires after 30 minutes. This patch adds a confidential client mode using standard Spring Authorization Server support and JDBC persistence.

## Isolated automation pilot

Use the separate client ID `chewbecca-chatgpt-automation` for the first scheduled read-only check. Its registration is enabled when Render has `MCP_AUTOMATION_CLIENT_SECRET_HASH`. Store the bcrypt hash on Render and enter the matching client secret in ChatGPT's secure MCP configuration. Select `client_secret_basic` for the OAuth token endpoint. Copy the exact callback shown for that connection into `MCP_AUTOMATION_REDIRECT_URI` when it differs from `MCP_REDIRECT_URI`.

The pilot and the existing `chewbecca-chatgpt` client have independent registration IDs and consents. Leave the existing client credentials and automations in place while authorizing the pilot. Verify a planned read-only `chewbecca_hub_status` call after the first access token expires, then verify renewal again before moving scheduled tasks to the new connection. Removing the pilot hash disables its registration.

## Rollout
- Review and run the complete Maven test suite, including a real PostgreSQL integration test of migration V19 and the authorization-code/refresh exchange. Do not deploy merely on the H2 unit test.
- Verify that ChatGPT's active Chewbecca Studio connection uses the Render MCP endpoint and supports a confidential OAuth client with PKCE and refresh. Do not change unrelated Google or Meta credentials.
- Configure a strong random client secret via a secure credential-management flow. Put only its Spring DelegatingPasswordEncoder bcrypt representation (including the {bcrypt} prefix) in the Render secret environment variable MCP_CLIENT_SECRET_HASH. Do not put either the secret or hash in Git, logs, screenshots or chat.
- Configure the matching plaintext secret in the ChatGPT OAuth client setup using its secure UI. One initial reauthorization is necessary because previous public-client grants have no refresh token. Keep the existing client ID and exact registered callback. If ChatGPT cannot support confidential mode, stop and investigate rather than bypass authentication.
- Absent MCP_CLIENT_SECRET_HASH, legacy public PKCE mode remains enabled (no refresh). The variable activates confidential mode only; it does not permit unauthenticated requests.
- Verify startup with MCP disabled and enabled; Flyway should create the two OAuth tables in the primary application database. Restrict database access, since token values and authorization metadata are sensitive.
- Confirm authorization_code with S256 PKCE, correct confidential client authentication, correct resource audience, and refresh_token returned. Verify wrong client secret, incorrect verifier, invalid audience, expired or reused refresh token are rejected.
- Verify a scheduled read-only hub_status call after 30 minutes, after a Render restart with unchanged signing key, and after at least two refresh rotations. Verify no real YouTube/Meta modification as part of testing.
- Refresh tokens expire 30 days after issuance and are rotated. Revocation of the active refresh grant should be tested. JWT access tokens are independently valid until expiry; this patch does not add immediate JWT revocation or refresh-token family replay detection.
- Do not print or store OAuth token payloads in operational logs. If activation fails, disable confidential mode by removing the new setting; previous refresh-capable grants then cannot refresh and the old public connection requires authorization. Do not drop the authorization tables as an automatic rollback.

No Growth Hub schedules, approvals, or YouTube/Meta credentials are changed by this patch.
