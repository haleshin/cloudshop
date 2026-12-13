import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, inject } from '@angular/core';
import { OrdersStore } from './orders.store';

/** "My orders": the user's last 20 orders and their receipts. */
@Component({
  selector: 'app-order-list',
  imports: [CurrencyPipe, DatePipe],
  template: `
    <section aria-labelledby="orders-heading">
      <h2 id="orders-heading">My orders</h2>
      @if (store.orders().length === 0) {
        <p class="muted">No orders yet.</p>
      }
      <ul class="orders">
        @for (o of store.orders(); track o.id) {
          <li class="order">
            <span class="date">{{ o.createdAt | date: 'medium' }}</span>
            <span>{{ o.itemCount }} {{ o.itemCount === 1 ? 'item' : 'items' }}</span>
            <span class="amount">{{ o.total | currency: 'USD' }}</span>
            <span class="receipt">
              @switch (o.status) {
                @case ('RECEIPT_PENDING') {
                  <span class="muted">{{
                    store.timedOut() ? 'Receipt not ready yet, reload later' : 'Generating receipt…'
                  }}</span>
                }
                @case ('RECEIPT_READY') {
                  <button
                    type="button"
                    (click)="store.download(o.id)"
                    [disabled]="store.downloading() === o.id"
                  >
                    Download receipt
                  </button>
                }
                @case ('FAILED') {
                  <span class="error">Failed</span>
                }
              }
            </span>
          </li>
        }
      </ul>
      @if (store.error()) {
        <p class="error" role="alert">{{ store.error() }}</p>
      }
    </section>
  `,
})
export class OrderList {
  protected readonly store = inject(OrdersStore);
}
