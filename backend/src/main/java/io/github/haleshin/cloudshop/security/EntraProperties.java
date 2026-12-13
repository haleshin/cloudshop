package io.github.haleshin.cloudshop.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which Entra tokens the API accepts. Set in the cloud by {@code APP_ENTRA_TENANT_ID} and
 * {@code APP_ENTRA_API_CLIENT_ID} ({@code infra/azure/api.tf}). Both empty (laptop, tests): sign-in is
 * off and every bearer token gets 401.
 *
 * @param tenantId    the directory (tenant) ID; tokens must come from this tenant
 * @param apiClientId client ID of the Entra app {@code cloudshop-api}: the {@code aud} of its v2 access tokens
 */
@ConfigurationProperties("app.entra")
public record EntraProperties(String tenantId, String apiClientId) {

    boolean configured() {
        boolean tenant = !isBlank(tenantId);
        boolean client = !isBlank(apiClientId);
        if (tenant != client) {
            throw new IllegalStateException(tenant
                    ? "app.entra.api-client-id (APP_ENTRA_API_CLIENT_ID) must be set when the tenant ID is"
                    : "app.entra.tenant-id (APP_ENTRA_TENANT_ID) must be set when the API client ID is");
        }
        return tenant;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
