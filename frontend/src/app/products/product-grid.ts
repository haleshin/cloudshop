import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { CartStore } from '../cart/cart.store';
import { Product, ShopApi } from '../shop/shop-api';

/** The products from GET /api/products (public, no token): the API's DummyJSON catalog. */
@Component({
  selector: 'app-product-grid',
  imports: [CurrencyPipe],
  template: `
    <section class="products" aria-label="Products">
      @switch (state()) {
        @case ('loading') {
          <p class="muted">Loading products…</p>
        }
        @case ('error') {
          <p class="error">Products are unavailable right now.</p>
        }
      }
      <ul class="grid">
        @for (p of products(); track p.id) {
          <li class="card">
            <img [src]="p.thumbnail" [alt]="p.title" width="150" height="150" loading="lazy" />
            <h3>{{ p.title }}</h3>
            <p class="price">{{ p.price | currency: 'USD' }}</p>
            <button type="button" (click)="cart.add(p)" [disabled]="!cart.canEdit()">
              Add to cart
            </button>
          </li>
        }
      </ul>
    </section>
  `,
})
export class ProductGrid {
  protected readonly cart = inject(CartStore);
  protected readonly products = signal<Product[]>([]);
  protected readonly state = signal<'loading' | 'ok' | 'error'>('loading');

  constructor() {
    inject(ShopApi)
      .products()
      .subscribe({
        next: (products) => {
          this.products.set(products);
          this.state.set('ok');
        },
        error: () => this.state.set('error'),
      });
  }
}
