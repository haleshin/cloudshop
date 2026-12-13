package io.github.haleshin.cloudshop.orders;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import io.github.haleshin.cloudshop.cart.CartService;
import io.github.haleshin.cloudshop.cart.PricedCart;
import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.cosmos.Timestamps;
import io.github.haleshin.cloudshop.files.PresignedLink;
import io.github.haleshin.cloudshop.files.S3FileStore;
import io.github.haleshin.cloudshop.security.CurrentUser;
import io.github.haleshin.cloudshop.web.ApiException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checkout, the order list and receipt links.
 * <p>
 * Checkout hands the order to AWS by writing {@code orders/<id>.json} to S3 (with the API's federated
 * AWS credentials). That upload starts the receipt Lambda, which later calls
 * {@code POST /internal/orders/{id}/receipt-ready}.
 */
@Service
@ConditionalOnCosmos
public class OrderService {

    static final int LIST_LIMIT = 20;
    static final Duration LINK_VALIDITY = Duration.ofMinutes(5);
    static final String CURRENCY = "USD";

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final CartService carts;
    private final OrderRepository orders;
    private final S3FileStore files;
    private final JsonMapper json;
    private final Clock clock;

    public OrderService(CartService carts, OrderRepository orders, S3FileStore files, JsonMapper json, Clock clock) {
        this.carts = carts;
        this.orders = orders;
        this.files = files;
        this.json = json;
        this.clock = clock;
    }

    public static String orderKey(String orderId) {
        return "orders/" + orderId + ".json";
    }

    public static String receiptKey(String orderId) {
        return "receipts/" + orderId + ".pdf";
    }

    /**
     * Saves the order, then writes its file to S3. If the upload fails, the order is kept as FAILED
     * (so it shows up as such), the cart is left alone so the user can try again, and the answer is 502.
     * Once the upload worked, the order is placed: a failure to empty the cart is only logged, because an
     * error answer would make the user check out the same cart twice.
     */
    public OrderViews.Order checkout(CurrentUser user) {
        PricedCart cart = carts.get(user.id());
        if (cart.items().isEmpty()) {
            throw ApiException.badRequest("EmptyCart", "the cart is empty");
        }
        List<OrderLine> lines = cart.items().stream()
                .map(l -> new OrderLine(l.productId(), l.title(), l.price(), l.quantity(), l.lineTotal()))
                .toList();
        OrderDocument order = new OrderDocument(UUID.randomUUID().toString(), user.id(),
                Objects.requireNonNullElse(user.name(), ""), Timestamps.format(clock.instant()), CURRENCY,
                lines, cart.total(), OrderStatus.RECEIPT_PENDING, null, null);
        orders.save(order);

        try {
            files.putJson(orderKey(order.id()), json.writeValueAsBytes(OrderFile.of(order)));
        } catch (RuntimeException e) {
            log.warn("Order upload failed: order={} cause={}", order.id(), e.getClass().getSimpleName());
            orders.save(order.withStatus(OrderStatus.FAILED));
            throw new ApiException(HttpStatus.BAD_GATEWAY, "OrderUploadFailed",
                    "the order could not be handed to the receipt service; the cart was kept");
        }

        try {
            carts.clear(user.id());
        } catch (RuntimeException e) {
            log.warn("Order placed but the cart was not emptied: order={} cause={}",
                    order.id(), e.getClass().getSimpleName());
        }
        log.info("Order placed: order={}", order.id());
        return OrderViews.Order.of(order);
    }

    public List<OrderViews.Summary> list(CurrentUser user) {
        return orders.latest(user.id(), LIST_LIMIT).stream().map(OrderViews.Summary::of).toList();
    }

    /** A 5-minute link to the receipt PDF. 404 if the order isn't the user's; 409 until it is ready. */
    public PresignedLink receipt(CurrentUser user, String orderId) {
        OrderDocument order = orders.find(orderId, user.id())
                .orElseThrow(() -> ApiException.notFound("OrderNotFound", "no such order"));
        if (order.status() != OrderStatus.RECEIPT_READY || order.receiptKey() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "ReceiptNotReady", "the receipt is not ready yet");
        }
        return files.presignGet(order.receiptKey(), LINK_VALIDITY, "receipt-" + order.id() + ".pdf");
    }
}
