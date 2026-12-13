package io.github.haleshin.cloudshop.aws;

import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;

import software.amazon.awssdk.services.sts.model.AssumeRoleWithWebIdentityRequest;

/**
 * Builds the STS AssumeRoleWithWebIdentity request, with a fresh Entra token each time.
 * The AWS SDK calls this on every credentials refresh (about every hour), so the token
 * inside is never older than a few seconds.
 */
public class WebIdentityRequestSupplier implements Supplier<AssumeRoleWithWebIdentityRequest> {

    static final String SESSION_NAME = "cloudshop-api";
    static final int SESSION_SECONDS = 3600;

    private static final Logger log = LoggerFactory.getLogger(WebIdentityRequestSupplier.class);

    private final TokenCredential credential;
    private final String roleArn;
    private final TokenRequestContext tokenRequest;

    public WebIdentityRequestSupplier(TokenCredential credential, String roleArn, String tokenAudience) {
        this.credential = credential;
        this.roleArn = roleArn;
        // "<audience>/.default" makes Entra issue a token whose aud is exactly the audience
        // (api://<client ID>), which is what the AWS OIDC provider and the role's trust policy expect.
        this.tokenRequest = new TokenRequestContext().addScopes(tokenAudience + "/.default");
    }

    @Override
    public AssumeRoleWithWebIdentityRequest get() {
        log.debug("Requesting an Entra token for scope {}", tokenRequest.getScopes());
        AccessToken token = credential.getTokenSync(tokenRequest);
        // The token itself is never logged.
        return AssumeRoleWithWebIdentityRequest.builder()
                .roleArn(roleArn)
                .roleSessionName(SESSION_NAME)
                .durationSeconds(SESSION_SECONDS)
                .webIdentityToken(token.getToken())
                .build();
    }
}
