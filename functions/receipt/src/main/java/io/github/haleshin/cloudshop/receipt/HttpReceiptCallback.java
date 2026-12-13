package io.github.haleshin.cloudshop.receipt;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;

import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.logging.LogLevel;

import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST <API_BASE_URL>/internal/orders/<orderId>/receipt-ready} with {@code {"userId","receiptKey"}},
 * signed over the exact bytes it sends. One log line per order, which the deploy's smoke test reads:
 * {@code callback=<status> order=<id> receipt=receipts/<id>.pdf}, or
 * {@code callback=error order=<id> receipt=… cause=<class>} on a timeout or I/O error.
 *
 * <ul>
 *   <li>2xx: done.</li>
 *   <li>4xx: logged as an error and not retried: a retry can't fix a bad signature or an unknown order.</li>
 *   <li>5xx, a timeout or an I/O error: throws, so S3's asynchronous invoke retries (twice).</li>
 * </ul>
 */
final class HttpReceiptCallback implements ReceiptCallback {

    static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The callback body. The record's component order is the JSON's field order. */
    record Body(String userId, String receiptKey) {
    }

    private final HttpClient http;
    private final String baseUrl;
    private final SecretSource secret;
    private final Clock clock;
    private final Duration timeout;

    HttpReceiptCallback(HttpClient http, String baseUrl, SecretSource secret, Clock clock, Duration timeout) {
        this.http = http;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.secret = secret;
        this.clock = clock;
        this.timeout = timeout;
    }

    /** The JDK client the Lambda uses: HTTP/1.1, 20 s to connect. */
    static HttpClient defaultClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .build();
    }

    static byte[] body(String userId, String receiptKey) {
        return JSON.writeValueAsBytes(new Body(userId, receiptKey));
    }

    @Override
    public int send(String orderId, String userId, String receiptKey, LambdaLogger log) {
        byte[] body = body(userId, receiptKey);
        String timestamp = Long.toString(clock.instant().getEpochSecond());
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/internal/orders/" + orderId + "/receipt-ready"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header(CallbackSigner.TIMESTAMP_HEADER, timestamp)
                .header(CallbackSigner.SIGNATURE_HEADER, CallbackSigner.sign(secret.get(), timestamp, body))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        String what = " order=" + orderId + " receipt=" + receiptKey;

        HttpResponse<Void> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            log.log("callback=error" + what + " cause=" + e.getClass().getSimpleName(), LogLevel.ERROR);
            throw new CallbackFailedException("callback failed for order " + orderId, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.log("callback=error" + what + " cause=" + e.getClass().getSimpleName(), LogLevel.ERROR);
            throw new CallbackFailedException("callback interrupted for order " + orderId, e);
        }

        int status = response.statusCode();
        String line = "callback=" + status + what;
        if (status >= 200 && status < 300) {
            log.log(line, LogLevel.INFO);
            return status;
        }
        log.log(line, LogLevel.ERROR);
        if (status >= 500) {
            throw new CallbackFailedException("callback got HTTP " + status + " for order " + orderId, null);
        }
        return status;
    }
}
