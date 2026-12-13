import { Injectable, inject, signal } from '@angular/core';
import { Analytics } from '../analytics/analytics.service';
import { BrowserLocation } from '../shop/browser-location';
import { OrderSummary, ShopApi, errorMessage } from '../shop/shop-api';

/** How often "My orders" is reloaded while a receipt is being made. */
export const POLL_INTERVAL_MS = 5_000;
/**
 * 24 × 5 s = 2 minutes. A cold Lambda, a cold API and one S3 retry of the Lambda
 * can together pass 60 s, so one minute would be too short.
 */
export const MAX_POLLS = 24;

/** "My orders": the list, the receipt polling and the download. */
@Injectable({ providedIn: 'root' })
export class OrdersStore {
  private readonly api = inject(ShopApi);
  private readonly analytics = inject(Analytics);
  private readonly location = inject(BrowserLocation);

  readonly orders = signal<OrderSummary[]>([]);
  /** Still pending after 2 minutes of polling: the page stops asking. */
  readonly timedOut = signal(false);
  readonly error = signal('');
  /** The order whose receipt link is being fetched. */
  readonly downloading = signal<string | null>(null);

  private timer: ReturnType<typeof setTimeout> | null = null;
  private pollsLeft = 0;

  /** Loads the list, and starts a fresh 2-minute polling window (also after a checkout). */
  load(): void {
    this.pollsLeft = MAX_POLLS;
    this.timedOut.set(false);
    this.fetch();
  }

  private fetch(): void {
    this.api.orders().subscribe({
      next: (orders) => {
        this.orders.set(orders);
        this.error.set('');
        this.schedule();
      },
      error: (err) => {
        this.error.set(errorMessage(err));
        this.schedule();
      },
    });
  }

  /** Asks again in 5 s while any order is still RECEIPT_PENDING, at most 24 times. */
  private schedule(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    if (!this.orders().some((o) => o.status === 'RECEIPT_PENDING')) {
      return;
    }
    if (this.pollsLeft <= 0) {
      this.timedOut.set(true);
      return;
    }
    this.pollsLeft--;
    this.timer = setTimeout(() => {
      this.timer = null;
      this.fetch();
    }, POLL_INTERVAL_MS);
  }

  /**
   * Gets a fresh 5-minute link from the API, then goes to it. S3 serves the PDF as an
   * attachment, so the browser downloads it and the shop stays on screen.
   */
  download(orderId: string): void {
    this.downloading.set(orderId);
    this.api.receipt(orderId).subscribe({
      next: (link) => {
        this.downloading.set(null);
        this.analytics.downloadReceipt(orderId);
        this.location.assign(link.url);
      },
      error: (err) => {
        this.downloading.set(null);
        this.error.set(errorMessage(err));
      },
    });
  }
}
