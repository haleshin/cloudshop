package io.github.haleshin.cloudshop.receipt;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3EventNotificationRecord;
import com.amazonaws.services.lambda.runtime.logging.LogLevel;

import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

/**
 * Started by S3 for each new {@code orders/*.json}. For every real order ({@code orders/<UUID>.json}):
 * read the order, draw {@code receipts/<id>.pdf}, write it, and tell the API with a signed callback.
 * Other keys (the old probe, for one) are logged as {@code skipped key=…} and left alone.
 *
 * <p>The AWS clients are built on the first real order, not at class load, so an empty test
 * invoke ({@code {}}) needs neither AWS nor the environment variables.
 */
public class ReceiptHandler implements RequestHandler<S3Event, Map<String, String>> {

    /** What the handler talks to: S3 and the API. */
    record Parts(ReceiptStore store, ReceiptCallback callback) {
    }

    private final Supplier<Parts> parts;
    private Parts built;

    /** The one Lambda calls. Real clients, built once per container on first use. */
    public ReceiptHandler() {
        this.parts = ReceiptHandler::fromEnvironment;
    }

    /** For tests: fakes instead of AWS and the API. */
    ReceiptHandler(ReceiptStore store, ReceiptCallback callback) {
        Parts fixed = new Parts(store, callback);
        this.parts = () -> fixed;
    }

    @Override
    public Map<String, String> handleRequest(S3Event event, Context context) {
        LambdaLogger log = context.getLogger();

        // An empty payload ({}), as in the deploy's "aws lambda invoke", has no Records.
        List<S3EventNotificationRecord> records =
                event == null || event.getRecords() == null ? List.of() : event.getRecords();

        int processed = 0;
        int skipped = 0;
        for (S3EventNotificationRecord record : records) {
            String bucket = record.getS3().getBucket().getName();
            // S3 URL-encodes keys in events ("order 1.json" arrives as "order+1.json").
            String key = record.getS3().getObject().getUrlDecodedKey();

            Optional<String> orderId = OrderKey.orderId(key);
            if (orderId.isEmpty()) {
                log.log("skipped key=" + printable(key));
                skipped++;
            } else if (handleOrder(bucket, key, orderId.get(), log)) {
                processed++;
            } else {
                skipped++;
            }
        }
        return Map.of("status", "ok", "processed", Integer.toString(processed), "skipped", Integer.toString(skipped));
    }

    /** True if the receipt was written and the callback answered 2xx or 4xx. */
    private boolean handleOrder(String bucket, String key, String orderId, LambdaLogger log) {
        Parts p = parts();
        Order order = Order.parse(p.store().getOrder(bucket, key));
        if (!orderId.equals(order.orderId())) {
            // Only the API writes orders, so this is a bug, and a retry gives the same file.
            log.log("skipped key=" + key + " cause=orderId " + printable(order.orderId()) + " does not match the key",
                    LogLevel.ERROR);
            return false;
        }
        String receiptKey = OrderKey.receiptKey(orderId);
        p.store().putReceipt(bucket, receiptKey, ReceiptPdf.render(order));
        p.callback().send(orderId, order.userId(), receiptKey, log);
        return true;
    }

    // Lambda runs one event at a time per container; synchronized only keeps this obviously safe.
    private synchronized Parts parts() {
        if (built == null) {
            built = parts.get();
        }
        return built;
    }

    private static Parts fromEnvironment() {
        String apiBaseUrl = requiredEnv("API_BASE_URL");
        String secretArn = requiredEnv("RECEIPT_CALLBACK_SECRET_ARN");

        // The SDK's small JDK-based HTTP client (the Apache and Netty clients are left out of the jar).
        // Region and credentials come from the variables Lambda sets (AWS_REGION, AWS_ACCESS_KEY_ID, …).
        SdkHttpClient awsHttp = UrlConnectionHttpClient.create();
        S3Client s3 = S3Client.builder().httpClient(awsHttp).build();
        SecretsManagerClient secrets = SecretsManagerClient.builder().httpClient(awsHttp).build();

        ReceiptCallback callback = new HttpReceiptCallback(HttpReceiptCallback.defaultClient(), apiBaseUrl,
                new SecretsManagerSecret(secrets, secretArn), Clock.systemUTC(), HttpReceiptCallback.TIMEOUT);
        return new Parts(new S3ReceiptStore(s3), callback);
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("environment variable " + name + " is not set");
        }
        return value;
    }

    /** Keys and IDs go into the log as one line: control characters become '?'. */
    private static String printable(String s) {
        return s == null ? "null" : s.replaceAll("\\p{Cntrl}", "?");
    }
}
