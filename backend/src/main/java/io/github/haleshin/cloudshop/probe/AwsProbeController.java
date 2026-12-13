package io.github.haleshin.cloudshop.probe;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.haleshin.cloudshop.files.S3FileStore;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.sts.StsClient;

/**
 * Step 3 smoke test, called by the deploy pipeline: proves Entra token -> STS -> S3 end to end.
 * On only when {@code app.probe.enabled=true}; Step 4 removes it.
 * It sits on the public ingress, so it is rate-limited and always overwrites the same key.
 */
@RestController
@ConditionalOnProperty(name = "app.probe.enabled", havingValue = "true")
public class AwsProbeController {

    static final String KEY = "orders/federation-probe.json";
    static final Duration MIN_INTERVAL = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(AwsProbeController.class);

    private final StsClient sts;
    private final S3Client s3;
    private final S3FileStore files;
    private final Clock clock;
    private final AtomicReference<Instant> lastCall = new AtomicReference<>(Instant.MIN);

    public AwsProbeController(StsClient sts, S3Client s3, S3FileStore files, ObjectProvider<Clock> clock) {
        this.sts = sts;
        this.s3 = s3;
        this.files = files;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    @PostMapping("/internal/probe/aws")
    public ResponseEntity<Map<String, Object>> probe() {
        Instant now = clock.instant();
        Instant previous = lastCall.get();
        if (now.isBefore(previous.plus(MIN_INTERVAL)) || !lastCall.compareAndSet(previous, now)) {
            return error(HttpStatus.TOO_MANY_REQUESTS, "TooManyRequests",
                    "at most one probe every " + MIN_INTERVAL.toSeconds() + " s");
        }
        try {
            // 1. Who are we in AWS? Proves the Entra token -> STS swap.
            String assumedRole = sts.getCallerIdentity().arn();

            // 2. Write the probe order. Proves the role may write orders/*.
            String body = "{\"probe\":\"federation\",\"at\":\"" + now + "\"}";
            String etag = files.putJson(KEY, body.getBytes(StandardCharsets.UTF_8));

            // 3. Read it back: this must be denied, the role may only write orders/*.
            if (canRead(KEY)) {
                log.error("Least privilege broken: {} can read {}", assumedRole, KEY);
                return error(HttpStatus.INTERNAL_SERVER_ERROR, "LeastPrivilegeViolation",
                        "the role can read " + KEY + ", it should only write orders/*");
            }

            log.info("AWS probe ok: {} wrote s3://{}/{} (etag {})", assumedRole, files.bucket(), KEY, etag);
            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("status", "ok");
            ok.put("assumedRole", assumedRole);
            ok.put("bucket", files.bucket());
            ok.put("key", KEY);
            ok.put("etag", etag);
            ok.put("readBackDenied", true);
            return ResponseEntity.ok(ok);
        } catch (RuntimeException e) {
            // Azure (token) or AWS (STS, S3) failure. The class and message go to the caller, so the
            // pipeline log shows the cause. They hold identifiers (account ID, role ARN), never tokens.
            log.warn("AWS probe failed", e);
            return failure(e);
        }
    }

    /** True if GetObject works, false if S3 answers 403. Anything else is a real failure and is thrown. */
    private boolean canRead(String key) {
        try {
            s3.getObjectAsBytes(GetObjectRequest.builder().bucket(files.bucket()).key(key).build());
            return true;
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.FORBIDDEN.value()) {
                return false;
            }
            throw e;
        }
    }

    private static ResponseEntity<Map<String, Object>> failure(RuntimeException e) {
        ResponseEntity<Map<String, Object>> response =
                error(HttpStatus.BAD_GATEWAY, e.getClass().getSimpleName(), e.getMessage());
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root != e) {
            response.getBody().put("cause", root.getClass().getSimpleName() + ": " + root.getMessage());
        }
        return response;
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "error");
        body.put("error", error);
        body.put("message", String.valueOf(message));
        return ResponseEntity.status(status).body(body);
    }
}
