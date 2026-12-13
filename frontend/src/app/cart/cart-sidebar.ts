import { CurrencyPipe } from '@angular/common';
import { Component, inject } from '@angular/core';
import { AuthService } from '../auth/auth.service';
import { OrderList } from '../orders/order-list';
import { CartStore } from './cart.store';

/** The cart (held by the API) and "My orders". */
@Component({
  selector: 'app-cart-sidebar',
  imports: [CurrencyPipe, OrderList],
  template: `
    <aside class="sidebar">
      <section aria-labelledby="cart-heading">
        <h2 id="cart-heading">Cart</h2>
        @if (!auth.configured()) {
          <p class="notice">Sign-in not configured</p>
        } @else if (!auth.signedIn()) {
          <p [class.notice]="store.signInNeeded()">
            {{
              store.signInNeeded()
                ? 'Sign in to add items to your cart.'
                : 'Sign in to see your cart.'
            }}
          </p>
          <button type="button" class="primary" (click)="auth.signIn()">Sign in</button>
        } @else {
          @if (!store.loaded()) {
            @if (store.error()) {
              <button type="button" (click)="store.load()">Reload cart</button>
            } @else {
              <p class="muted">Loading your cart…</p>
            }
          } @else if (store.cart().items.length === 0) {
            <p class="muted">Your cart is empty.</p>
          } @else {
            <ul class="lines">
              @for (line of store.cart().items; track line.productId) {
                <li class="line">
                  <span class="title">{{ line.title }}</span>
                  <span class="qty">
                    <button
                      type="button"
                      [attr.aria-label]="'One less ' + line.title"
                      (click)="store.setQuantity(line.productId, line.quantity - 1)"
                      [disabled]="!store.canEdit()"
                    >
                      −
                    </button>
                    <span class="count">{{ line.quantity }}</span>
                    <button
                      type="button"
                      [attr.aria-label]="'One more ' + line.title"
                      (click)="store.setQuantity(line.productId, line.quantity + 1)"
                      [disabled]="!store.canEdit()"
                    >
                      +
                    </button>
                    <button
                      type="button"
                      class="link"
                      (click)="store.remove(line.productId)"
                      [disabled]="!store.canEdit()"
                    >
                      Remove
                    </button>
                  </span>
                  <span class="amount">{{ line.lineTotal | currency: 'USD' }}</span>
                </li>
              }
            </ul>
            <p class="total">
              Total <strong>{{ store.cart().total | currency: 'USD' }}</strong>
            </p>
            <button
              type="button"
              class="primary"
              (click)="store.checkout()"
              [disabled]="!store.canEdit()"
            >
              Checkout
            </button>
          }
          @if (store.error()) {
            <p class="error" role="alert">{{ store.error() }}</p>
          }
        }
      </section>
      @if (auth.signedIn()) {
        <app-order-list />
      }
    </aside>
  `,
})
export class CartSidebar {
  protected readonly auth = inject(AuthService);
  protected readonly store = inject(CartStore);
}
