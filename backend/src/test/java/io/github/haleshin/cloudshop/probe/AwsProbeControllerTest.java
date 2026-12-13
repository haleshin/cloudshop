package io.github.haleshin.cloudshop.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import io.github.haleshin.cloudshop.aws.AwsProperties;
import io.github.haleshin.cloudshop.files.S3FileStore;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

@WebMvcTest(properties = {
        "app.probe.enabled=true",
        "app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api",
        "app.aws.bucket=" + AwsProbeControllerTest.BUCKET})
@Import({S3FileStore.class, AwsProbeControllerTest.TestClock.class})
class AwsProbeControllerTest {

    static final String BUCKET = "cloudshop-app-files-123456789012";
    static final String ROLE = "arn:aws:sts::123456789012:assumed-role/cloudshop-app-api/cloudshop-api";
    static final Instant START = Instant.parse("2026-12-13T10:00:00Z");

    /**
     * A clock the tests move by hand, so the 5 s rate limit is deterministic. Also registers
     * AwsProperties, because @WebMvcTest doesn't run the application's @ConfigurationPropertiesScan.
     */
    @TestConfiguration
    @EnableConfigurationProperties(AwsProperties.class)
    static class TestClock {
        @Bean
        MutableClock clock() {
            return new MutableClock(START);
        }
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private MutableClock clock;

    @MockitoBean
    private StsClient sts;

    @MockitoBean
    private S3Client s3;

    @BeforeEach
    void leaveTheRateLimitWindow() {
        clock.advance(Duration.ofSeconds(10));
    }

    private static S3Exception s3Error(int status) {
        return (S3Exception) S3Exception.builder().statusCode(status).message("Access Denied").build();
    }

    private void stsAnswers() {
        when(sts.getCallerIdentity()).thenReturn(GetCallerIdentityResponse.builder().arn(ROLE).build());
    }

    private void putAnswers() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().eTag("\"abc123\"").build());
    }

    private void readBackAnswers(Object outcome) {
        var stub = when(s3.getObjectAsBytes(any(GetObjectRequest.class)));
        if (outcome instanceof RuntimeException e) {
            stub.thenThrow(e);
        } else {
            stub.thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), new byte[0]));
        }
    }

    @Test
    void writesTheProbeAndProvesTheReadIsDenied() throws Exception {
        stsAnswers();
        putAnswers();
        readBackAnswers(s3Error(403));

        mvc.perform(post("/internal/probe/aws"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.assumedRole").value(ROLE))
                .andExpect(jsonPath("$.bucket").value(BUCKET))
                .andExpect(jsonPath("$.key").value("orders/federation-probe.json"))
                .andExpect(jsonPath("$.etag").value("\"abc123\""))
                .andExpect(jsonPath("$.readBackDenied").value(true));

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(request.capture(), body.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo("orders/federation-probe.json");
        assertThat(request.getValue().contentType()).isEqualTo("application/json");
        try (var in = body.getValue().contentStreamProvider().newStream()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("{\"probe\":\"federation\",\"at\":\"" + clock.instant() + "\"}");
        }
    }

    @Test
    void stsFailureIsABadGatewayWithTheCause() throws Exception {
        when(sts.getCallerIdentity()).thenThrow(SdkClientException.create(
                "Unable to load credentials", new IllegalStateException("no managed identity endpoint")));

        mvc.perform(post("/internal/probe/aws"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value("error"))
                .andExpect(jsonPath("$.error").value("SdkClientException"))
                .andExpect(jsonPath("$.message").value("Unable to load credentials"))
                .andExpect(jsonPath("$.cause").value("IllegalStateException: no managed identity endpoint"));
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void deniedWriteIsABadGateway() throws Exception {
        stsAnswers();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenThrow(s3Error(403));

        mvc.perform(post("/internal/probe/aws"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("S3Exception"))
                .andExpect(jsonPath("$.message").value("Access Denied"))
                .andExpect(jsonPath("$.cause").doesNotExist());
    }

    @Test
    void readableOrdersAreALeastPrivilegeViolation() throws Exception {
        stsAnswers();
        putAnswers();
        readBackAnswers("the read works");

        mvc.perform(post("/internal/probe/aws"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("LeastPrivilegeViolation"));
    }

    @Test
    void secondCallWithinFiveSecondsIsRateLimited() throws Exception {
        stsAnswers();
        putAnswers();
        readBackAnswers(s3Error(403));

        mvc.perform(post("/internal/probe/aws")).andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(4));
        mvc.perform(post("/internal/probe/aws"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("TooManyRequests"));
        clock.advance(Duration.ofSeconds(1));
        mvc.perform(post("/internal/probe/aws")).andExpect(status().isOk());
    }
}
