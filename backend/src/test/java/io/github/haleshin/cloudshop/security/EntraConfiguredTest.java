package io.github.haleshin.cloudshop.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** As in the cloud: Entra settings present. Still no call to Entra (the keys load on the first token). */
@SpringBootTest(properties = {
        "app.entra.tenant-id=" + JwtDecoderConfigTest.TENANT,
        "app.entra.api-client-id=" + JwtDecoderConfigTest.API_CLIENT_ID})
@AutoConfigureMockMvc
class EntraConfiguredTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void theTokenMetadataNamesTheTenantAndTheScope() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorization_servers[0]")
                        .value("https://login.microsoftonline.com/" + JwtDecoderConfigTest.TENANT + "/v2.0"))
                .andExpect(jsonPath("$.scopes_supported[0]")
                        .value("api://" + JwtDecoderConfigTest.API_CLIENT_ID + "/access_as_user"))
                .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
