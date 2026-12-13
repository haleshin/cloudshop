import { Injectable, computed, inject, signal } from '@angular/core';
import { Analytics } from '../analytics/analytics.service';
import { AuthService } from '../auth/auth.service';
import { OrdersStore } from '../orders/orders.store';
import { Cart, CartItemRequest, Product, ShopApi, errorMessage } from '../shop/shop-api';

const EMPTY: Cart = { items: [], total: 0 };

/**
 * The cart lives on the server (Cosmos DB). Each change sends the whole cart with
 * PUT /api/cart, and the page shows what the API answers, prices included.
 */
@Injectable({ providedIn: 'root' })
export class CartStore {
  private readonly api = inject(ShopApi);
  private readonly auth = inject(AuthService);
  private readonly analytics = inject(Analytics);
  private readonly orders = inject(OrdersStore);

  readonly cart = signal<Cart>(EMPTY);
  /** A request is running: the buttons wait, so two quick clicks can't race two PUTs. */
  readonly busy = signal(false);
  readonly error = signal('');
  /** "Add to cart" was clicked while signed out. */
  readonly signInNeeded = signal(false);
  /**
   * GET /api/cart has answered. Every change PUTs the whole cart built from `cart()`, so
   * until the saved cart is known (a cold API, or a failed GET) a change would replace
   * it with only the new line. Nothing is sent until then.
   */
  readonly loaded = signal(false);
  /** The cart buttons work: no request running and, once signed in, the saved cart is known. */
  readonly canEdit = computed(() => !this.busy() && (this.loaded() || !this.auth.signedIn()));

  load(): void {
    this.loaded.set(false);
    this.api.cart().subscribe({
      next: (cart) => {
        this.cart.set(cart);
        this.loaded.set(true);
        this.error.set('');
      },
      error: (err) => this.error.set(errorMessage(err)),
    });
  }

  add(product: Product): void {
    if (!this.auth.signedIn()) {
      this.signInNeeded.set(true);
      return;
    }
    const items = this.requestItems();
    const line = items.find((i) => i.productId === product.id);
    if (line) {
      line.quantity++;
    } else {
      items.push({ productId: product.id, quantity: 1 });
    }
    this.save(items, (cart) => {
      const priced = cart.items.find((l) => l.productId === product.id);
      this.analytics.addToCart({
        productId: product.id,
        title: priced?.title ?? product.title,
        price: priced?.price ?? product.price,
      });
    });
  }

  setQuantity(productId: number, quantity: number): void {
    if (quantity < 1) {
      this.remove(productId);
      return;
    }
    this.save(
      this.requestItems().map((i) => (i.productId === productId ? { productId, quantity } : i)),
    );
  }

  remove(productId: number): void {
    this.save(this.requestItems().filter((i) => i.productId !== productId));
  }

  /**
   * POST /api/orders. The API prices the cart, stores the order, writes it to S3 and
   * empties the cart. Then "My orders" reloads and polls until the receipt is ready.
   */
  checkout(): void {
    this.busy.set(true);
    this.error.set('');
    this.api.checkout().subscribe({
      next: (order) => {
        this.busy.set(false);
        this.analytics.purchase(order);
        this.load();
        this.orders.load();
      },
      error: (err) => {
        // A failed upload (502) keeps the cart and stores the order as FAILED.
        this.busy.set(false);
        this.error.set(errorMessage(err));
        this.orders.load();
      },
    });
  }

  /** The current lines as the API expects them: product and quantity, never a price. */
  private requestItems(): CartItemRequest[] {
    return this.cart().items.map((l) => ({ productId: l.productId, quantity: l.quantity }));
  }

  private save(items: CartItemRequest[], onSaved?: (cart: Cart) => void): void {
    if (!this.loaded()) {
      this.error.set('Your cart is still loading. Try again in a moment.');
      return;
    }
    this.busy.set(true);
    this.error.set('');
    this.api.putCart(items).subscribe({
      next: (cart) => {
        this.busy.set(false);
        this.cart.set(cart);
        onSaved?.(cart);
      },
      error: (err) => {
        this.busy.set(false);
        this.error.set(errorMessage(err));
      },
    });
  }
}
