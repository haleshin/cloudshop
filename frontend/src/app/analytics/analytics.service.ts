import { DOCUMENT, Injectable, inject } from '@angular/core';
import type { Order } from '../shop/shop-api';

type Gtag = (...args: unknown[]) => void;

declare global {
  interface Window {
    dataLayer?: unknown[];
    gtag?: Gtag;
  }
}

/** A GA4 ecommerce item. Product data only. */
interface Ga4Item {
  item_id: string;
  item_name: string;
  price: number;
  quantity: number;
}

/** What add_to_cart needs to know about the line. */
export interface AddedLine {
  productId: number;
  title: string;
  price: number;
}

/** Rounds to cents, so 3 × 9.99 is 29.97 and not 29.970000000000002. */
function money(value: number): number {
  return Math.round(value * 100) / 100;
}

function item(productId: number, title: string, price: number, quantity: number): Ga4Item {
  return { item_id: String(productId), item_name: title, price, quantity };
}

/**
 * GA4 through gtag.js, loaded at run time (no npm package). With no measurement ID in
 * config.json (the laptop, tests) it does nothing at all: no script, no events.
 *
 * Only typed methods, no free-form event call: no event can carry a name, an email or
 * the user's oid. GA4 sees products, amounts and order IDs.
 */
@Injectable({ providedIn: 'root' })
export class Analytics {
  private readonly document = inject(DOCUMENT);
  private gtag: Gtag | null = null;

  init(measurementId: string): void {
    const win = this.document.defaultView;
    if (!measurementId || this.gtag || !win) {
      return;
    }
    const dataLayer = (win.dataLayer = win.dataLayer ?? []);
    // Google's snippet, as a function: gtag.js reads the arguments object itself.
    win.gtag = function gtag() {
      dataLayer.push(arguments);
    };
    this.gtag = win.gtag;
    const script = this.document.createElement('script');
    script.async = true;
    script.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(measurementId)}`;
    this.document.head.appendChild(script);
    this.gtag('js', new Date());
    this.gtag('config', measurementId);
  }

  /** One unit of a product went into the cart. */
  addToCart(line: AddedLine): void {
    this.gtag?.('event', 'add_to_cart', {
      currency: 'USD',
      value: money(line.price),
      items: [item(line.productId, line.title, line.price, 1)],
    });
  }

  /** A checkout succeeded. transaction_id is our order ID, so GA4 counts it once. */
  purchase(order: Order): void {
    this.gtag?.('event', 'purchase', {
      transaction_id: order.id,
      currency: order.currency,
      value: order.total,
      items: order.items.map((l) => item(l.productId, l.title, l.price, l.quantity)),
    });
  }

  /** Our own event: "Download receipt" was clicked and the API gave a link. */
  downloadReceipt(orderId: string): void {
    this.gtag?.('event', 'download_receipt', { order_id: orderId });
  }
}
