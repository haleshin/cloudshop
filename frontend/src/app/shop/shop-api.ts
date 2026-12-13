import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ConfigService } from '../app-config';

/** The API's shapes (backend: products, cart, orders). Money is a JSON number. */
export interface Product {
  id: number;
  title: string;
  price: number;
  thumbnail: string;
}

/** A priced line: every price comes from the API's catalog, never from the browser. */
export interface CartLine {
  productId: number;
  title: string;
  price: number;
  quantity: number;
  lineTotal: number;
}

export interface Cart {
  items: CartLine[];
  total: number;
}

/** What the browser sends: a product and how many. Never a price. */
export interface CartItemRequest {
  productId: number;
  quantity: number;
}

export type OrderStatus = 'RECEIPT_PENDING' | 'RECEIPT_READY' | 'FAILED';

/** The answer to a checkout. */
export interface Order {
  id: string;
  customerName: string;
  createdAt: string;
  currency: string;
  items: CartLine[];
  total: number;
  status: OrderStatus;
}

/** One row of "My orders". */
export interface OrderSummary {
  id: string;
  createdAt: string;
  total: number;
  status: OrderStatus;
  itemCount: number;
}

/** A 5-minute presigned S3 link to the receipt PDF. */
export interface ReceiptLink {
  url: string;
  expiresAt: string;
}

/** The API's error body. */
interface ApiError {
  status: 'error';
  error: string;
  message: string;
}

/** The API's own message (e.g. "quantity must be between 1 and 10"), else a generic line. */
export function errorMessage(err: unknown): string {
  if (err instanceof HttpErrorResponse) {
    const body = err.error as Partial<ApiError> | null;
    if (body && typeof body.message === 'string' && body.message) {
      return body.message;
    }
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
  }
  return 'Something went wrong. Please try again.';
}

/** Every call the page makes to the API. The interceptor adds the token where needed. */
@Injectable({ providedIn: 'root' })
export class ShopApi {
  private readonly http = inject(HttpClient);
  private readonly config = inject(ConfigService);

  private url(path: string): string {
    return `${this.config.apiBaseUrl}${path}`;
  }

  products(): Observable<Product[]> {
    return this.http.get<Product[]>(this.url('/api/products'));
  }

  cart(): Observable<Cart> {
    return this.http.get<Cart>(this.url('/api/cart'));
  }

  /** Replaces the whole cart; the API answers with the priced cart. */
  putCart(items: CartItemRequest[]): Observable<Cart> {
    return this.http.put<Cart>(this.url('/api/cart'), { items });
  }

  checkout(): Observable<Order> {
    return this.http.post<Order>(this.url('/api/orders'), null);
  }

  orders(): Observable<OrderSummary[]> {
    return this.http.get<OrderSummary[]>(this.url('/api/orders'));
  }

  receipt(orderId: string): Observable<ReceiptLink> {
    return this.http.get<ReceiptLink>(
      this.url(`/api/orders/${encodeURIComponent(orderId)}/receipt`),
    );
  }
}
