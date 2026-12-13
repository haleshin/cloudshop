package io.github.haleshin.cloudshop.aws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.services.sts.model.AssumeRoleWithWebIdentityResponse;

/**
 * Logs each successful credentials refresh: which role was assumed and when the session expires.
 * Sits on the STS client that does the swap. Logs nothing from the request (the Entra token)
 * and nothing from the credentials except their expiry.
 */
class CredentialsRefreshLogger implements ExecutionInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CredentialsRefreshLogger.class);

    @Override
    public void afterUnmarshalling(Context.AfterUnmarshalling context, ExecutionAttributes executionAttributes) {
        if (context.response() instanceof AssumeRoleWithWebIdentityResponse response) {
            log.info("AWS credentials refreshed: assumed {}, expire at {}",
                    response.assumedRoleUser().arn(), response.credentials().expiration());
        }
    }
}
