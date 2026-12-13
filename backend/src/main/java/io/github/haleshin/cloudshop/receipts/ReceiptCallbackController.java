package io.github.haleshin.cloudshop.receipts;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.cosmos.Timestamps;
import io.github.haleshin.cloudshop.orders.OrderDocument;
import io.github.haleshin.cloudshop.orders.OrderRepository;
import io.github.haleshin.cloudshop.orders.OrderService;
import io.github.haleshin.cloudshop.orders.OrderStatus;
import io.github.haleshin.cloudshop.web.ApiException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/orders/{id}/receipt-ready}: the receipt Lambda says the PDF is in S3.
 * <p>
 * No user token here (its own Security chain): the HMAC signature is the only proof, and it is
 * checked first, before the body is even parsed. So a bad signature is always 401, and any other
 * answer (even 404) means the signature was accepted; the deploy's synthetic order relies on that.
 */
@RestController
@ConditionalOnCosmos
public class ReceiptCallbackController {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Callback(String userId, String receiptKey) {
    }

    private static final Logger log = LoggerFactory.getLogger(ReceiptCallbackController.class);

    private final CallbackSignature signature;
    private final OrderRepository orders;
    private final JsonMapper json;
    private final Clock clock;

    public ReceiptCallbackController(CallbackSignature signature, OrderRepository orders, JsonMapper json,
            Clock clock) {
        this.signature = signature;
        this.orders = orders;
        this.json = json;
        this.clock = clock;
    }

    @PostMapping("/internal/orders/{id}/receipt-ready")
    public ResponseEntity<Void> receiptReady(
            @PathVariable String id,
            @RequestHeader(name = CallbackSignature.TIMESTAMP_HEADER, required = false) String timestamp,
            @RequestHeader(name = CallbackSignature.SIGNATURE_HEADER, required = false) String sig,
            @RequestBody(required = false) byte[] body) {
        // 1. The signature, before anything else. Same answer whatever was wrong with it.
        if (!signature.verify(timestamp, sig, body)) {
            log.warn("Receipt callback refused: bad signature (order path {})", safe(id));
            throw new ApiException(HttpStatus.UNAUTHORIZED, "InvalidSignature",
                    "missing, stale or invalid X-Cloudshop-Signature");
        }

        // 2. The body: {userId, receiptKey}, and the key must be this order's receipt.
        if (!isUuid(id)) {
            throw ApiException.badRequest("BadCallback", "the order id is not a UUID");
        }
        Callback callback = parse(body);
        if (callback.userId() == null || callback.userId().isBlank()
                || !OrderService.receiptKey(id).equals(callback.receiptKey())) {
            throw ApiException.badRequest("BadCallback", "userId and receiptKey receipts/<id>.pdf are required");
        }

        // 3. The order: a point read in the user's partition.
        OrderDocument order = orders.find(id, callback.userId())
                .orElseThrow(() -> ApiException.notFound("OrderNotFound", "no such order"));

        // 4. Idempotent: S3 can deliver the same event twice, so the Lambda may call twice.
        if (order.status() != OrderStatus.RECEIPT_READY) {
            orders.save(order.receiptReady(callback.receiptKey(), Timestamps.format(clock.instant())));
            log.info("Receipt ready: order={}", id);
        }
        return ResponseEntity.noContent().build();
    }

    private Callback parse(byte[] body) {
        try {
            Callback callback = body == null ? null : json.readValue(body, Callback.class);
            if (callback == null) {
                throw ApiException.badRequest("BadCallback", "a JSON body is required");
            }
            return callback;
        } catch (JacksonException e) {
            throw ApiException.badRequest("BadCallback", "the body is not valid JSON");
        }
    }

    private static boolean isUuid(String id) {
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The path is attacker-controlled before the signature passes: log only a UUID, never raw text. */
    private static String safe(String id) {
        return isUuid(id) ? id : "<not a UUID>";
    }
}
