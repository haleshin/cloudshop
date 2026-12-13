import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { ConfigService } from './app-config';
import { AuthService } from './auth/auth.service';
import { CartSidebar } from './cart/cart-sidebar';
import { CartStore } from './cart/cart.store';
import { OrdersStore } from './orders/orders.store';
import { ProductGrid } from './products/product-grid';

type ApiStatus = 'checking' | 'ok' | 'unreachable';

/** The one page: header, product grid, cart sidebar with "My orders", API status footer. */
@Component({
  selector: 'app-root',
  imports: [ProductGrid, CartSidebar],
  templateUrl: './app.html',
})
export class App {
  protected readonly auth = inject(AuthService);
  protected readonly status = signal<ApiStatus>('checking');

  constructor() {
    const http = inject(HttpClient);
    const { apiBaseUrl } = inject(ConfigService);
    // Any failure (API down, CORS refused, unexpected body) shows as "unreachable".
    http.get<{ status?: string }>(`${apiBaseUrl}/health`).subscribe({
      next: (body) => this.status.set(body?.status === 'UP' ? 'ok' : 'unreachable'),
      error: () => this.status.set('unreachable'),
    });
    // Sign-in is always a full redirect, so the page starts already signed in (or not).
    if (this.auth.signedIn()) {
      inject(CartStore).load();
      inject(OrdersStore).load();
    }
  }
}
