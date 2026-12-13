package io.github.haleshin.cloudshop.aws;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;

import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.sts.model.AssumeRoleWithWebIdentityRequest;

class WebIdentityRequestSupplierTest {

    private static final String AUDIENCE = "api://11111111-2222-3333-4444-555555555555";
    private static final String ROLE = "arn:aws:iam::123456789012:role/cloudshop-app-api";

    /** Records the scopes it was asked for and hands out numbered fake tokens. */
    private static final class FakeCredential implements TokenCredential {
        final List<List<String>> scopes = new ArrayList<>();

        @Override
        public Mono<AccessToken> getToken(TokenRequestContext request) {
            return Mono.fromSupplier(() -> getTokenSync(request));
        }

        @Override
        public AccessToken getTokenSync(TokenRequestContext request) {
            scopes.add(List.copyOf(request.getScopes()));
            return new AccessToken("token-" + scopes.size(), OffsetDateTime.now().plusHours(1));
        }
    }

    @Test
    void asksEntraForTheAudienceScopeAndBuildsTheRequest() {
        FakeCredential credential = new FakeCredential();

        AssumeRoleWithWebIdentityRequest request =
                new WebIdentityRequestSupplier(credential, ROLE, AUDIENCE).get();

        // F1: the scope must be "<identifier URI>/.default", so the token's aud is the URI the role trusts.
        assertThat(credential.scopes).containsExactly(List.of(AUDIENCE + "/.default"));
        assertThat(request.webIdentityToken()).isEqualTo("token-1");
        assertThat(request.roleArn()).isEqualTo(ROLE);
        assertThat(request.roleSessionName()).isEqualTo("cloudshop-api");
        assertThat(request.durationSeconds()).isEqualTo(3600);
    }

    @Test
    void fetchesAFreshTokenOnEveryRefresh() {
        FakeCredential credential = new FakeCredential();
        WebIdentityRequestSupplier supplier = new WebIdentityRequestSupplier(credential, ROLE, AUDIENCE);

        assertThat(supplier.get().webIdentityToken()).isEqualTo("token-1");
        assertThat(supplier.get().webIdentityToken()).isEqualTo("token-2");
    }
}
