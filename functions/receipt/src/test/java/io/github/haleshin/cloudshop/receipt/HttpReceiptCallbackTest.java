package io.github.haleshin.cloudshop.receipt;

import static io.github.haleshin.cloudshop.receipt.CallbackSignerTest.SECRET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.amazonaws.services.lambda.runtime.logging.LogLevel;
import com.sun.net.httpserver.HttpServer;

/** The callback against a fake API: a JDK HttpServer that checks what it gets, as the real API does. */
class HttpReceiptCallbackTest {

    private static final String ID = "3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b";
    private static final String KEY = "receipts/" + ID + ".pdf";
    private static final String LINE = " order=" + ID + " receipt=" + KEY;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

    private HttpServer server;
    private volatile int status = 204;
    private volatile long delayMillis;
    private volatile Received received;

    record Received(String method, String path, String contentType, String timestamp, String signature, byte[] body) {
    }

    @BeforeEach
    void startFakeApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            try (exchange) {
                received = new Received(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("X-Cloudshop-Timestamp"),
                        exchange.getRequestHeaders().getFirst("X-Cloudshop-Signature"),
                        exchange.getRequestBody().readAllBytes());
                if (delayMillis > 0) {
                    Thread.sleep(delayMillis);
                }
                exchange.sendResponseHeaders(status, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    @AfterEach
    void stopFakeApi() {
        server.stop(0);
    }

    private HttpReceiptCallback callback(Duration timeout) {
        // A trailing slash on the base URL must not give "//internal".
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        return new HttpReceiptCallback(HttpReceiptCallback.defaultClient(), base, () -> SECRET, CLOCK, timeout);
    }

    @Test
    void sendsTheSignedCallbackTheApiExpects() throws Exception {
        TestContext context = new TestContext();

        int answer = callback(HttpReceiptCallback.TIMEOUT).send(ID, "user-1", KEY, context.getLogger());

        assertEquals(204, answer);
        Received r = received;
        assertEquals("POST", r.method());
        assertEquals("/internal/orders/" + ID + "/receipt-ready", r.path());
        assertEquals("application/json", r.contentType());
        assertEquals("1700000000", r.timestamp());
        assertEquals("{\"userId\":\"user-1\",\"receiptKey\":\"" + KEY + "\"}", new String(r.body(), StandardCharsets.UTF_8));
        // The fake API checks the signature itself, over the exact bytes that arrived.
        assertEquals(expectedSignature(r.timestamp(), r.body()), r.signature());
        assertEquals(List.of(new TestContext.Line(LogLevel.INFO, "callback=204" + LINE)), context.lines);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404})
    void aClientErrorIsLoggedButNotRetried(int code) {
        status = code;
        TestContext context = new TestContext();

        int answer = callback(HttpReceiptCallback.TIMEOUT).send(ID, "user-1", KEY, context.getLogger());

        assertEquals(code, answer);
        assertEquals(List.of(new TestContext.Line(LogLevel.ERROR, "callback=" + code + LINE)), context.lines);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void aServerErrorThrowsSoLambdaRetries(int code) {
        status = code;
        TestContext context = new TestContext();

        assertThrows(CallbackFailedException.class,
                () -> callback(HttpReceiptCallback.TIMEOUT).send(ID, "user-1", KEY, context.getLogger()));
        assertEquals(List.of(new TestContext.Line(LogLevel.ERROR, "callback=" + code + LINE)), context.lines);
    }

    @Test
    void aTimeoutThrowsSoLambdaRetries() {
        delayMillis = 2_000;
        TestContext context = new TestContext();

        assertThrows(CallbackFailedException.class,
                () -> callback(Duration.ofMillis(200)).send(ID, "user-1", KEY, context.getLogger()));
        assertEquals(List.of(new TestContext.Line(LogLevel.ERROR,
                "callback=error" + LINE + " cause=HttpTimeoutException")), context.lines);
    }

    @Test
    void noApiAtAllThrows() {
        server.stop(0);
        TestContext context = new TestContext();

        assertThrows(CallbackFailedException.class,
                () -> callback(HttpReceiptCallback.TIMEOUT).send(ID, "user-1", KEY, context.getLogger()));
        assertEquals(1, context.lines.size());
        assertEquals(LogLevel.ERROR, context.lines.get(0).level());
        assertEquals(true, context.lines.get(0).text().startsWith("callback=error" + LINE + " cause="));
    }

    /** Written separately from CallbackSigner, so the test doesn't trust the code it tests. */
    private static String expectedSignature(String timestamp, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }
}
