import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FakeAuth, button, gaEvents, resetGa, textOf } from '../../testing/fakes';
import { Analytics } from '../analytics/analytics.service';
import { ConfigService } from '../app-config';
import { AuthService } from '../auth/auth.service';
import { Order } from '../shop/shop-api';
import { CartSidebar } from './cart-sidebar';
import { CartStore } from './cart.store';

const API = 'http://api.test';
const ORDER: Order = {
  id: '0b9f3c1e-7d4a-4c55-9a0e-3f2b1d6e8a77',
  customerName: 'Ada Lovelace',
  createdAt: '2026-12-13T10:00:00.000Z',
  currency: 'USD',
  items: [{ productId: 1, title: 'Essence Mascara', price: 9.99, quantity: 2, lineTotal: 19.98 }],
  total: 19.98,
  status: 'RECEIPT_PENDING',
};

describe('CartSidebar', () => {
  let auth: FakeAuth;
  let httpMock: HttpTestingController;
  let fixture: ComponentFixture<CartSidebar>;
  let page: HTMLElement;

  beforeEach(() => {
    vi.useFakeTimers(); // checkout starts the receipt polling
    resetGa();
    auth = new FakeAuth().signInAs('Ada');
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: API } },
        { provide: AuthService, useValue: auth },
      ],
    });
    TestBed.inject(Analytics).init('G-TEST');
    TestBed.inject(CartStore).cart.set({ items: ORDER.items, total: ORDER.total });
    TestBed.inject(CartStore).loaded.set(true); // as if GET /api/cart had answered
    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CartSidebar);
    page = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  afterEach(() => {
    httpMock.verify();
    vi.useRealTimers();
  });

  it('checkout posts the order, sends purchase with the order ID, and shows it in My orders', () => {
    button(page, 'Checkout').click();
    const post = httpMock.expectOne(`${API}/api/orders`);
    expect(post.request.method).toBe('POST');
    post.flush(ORDER, { status: 201, statusText: 'Created' });

    // The API emptied the cart; the page shows what it answers.
    httpMock.expectOne(`${API}/api/cart`).flush({ items: [], total: 0 });
    httpMock.expectOne(`${API}/api/orders`).flush([
      {
        id: ORDER.id,
        createdAt: ORDER.createdAt,
        total: 19.98,
        status: 'RECEIPT_PENDING',
        itemCount: 2,
      },
    ]);
    fixture.detectChanges();

    expect(gaEvents()).toEqual([
      [
        'purchase',
        {
          transaction_id: ORDER.id,
          currency: 'USD',
          value: 19.98,
          items: [{ item_id: '1', item_name: 'Essence Mascara', price: 9.99, quantity: 2 }],
        },
      ],
    ]);
    expect(textOf(page)).toContain('Your cart is empty.');
    expect(textOf(page)).toContain('2 items $19.98 Generating receipt…');
  });

  it('keeps the cart and shows the message when the order upload fails', () => {
    button(page, 'Checkout').click();
    httpMock
      .expectOne(`${API}/api/orders`)
      .flush(
        { status: 'error', error: 'OrderUploadFailed', message: 'the order could not be stored' },
        { status: 502, statusText: 'Bad Gateway' },
      );
    httpMock.expectOne(`${API}/api/orders`).flush([]);
    fixture.detectChanges();
    expect(textOf(page)).toContain('the order could not be stored');
    expect(textOf(page)).toContain('Total $19.98');
    expect(gaEvents()).toEqual([]);
  });

  it('+ and − send the whole cart with the new quantity', () => {
    button(page, '+').click();
    const plus = httpMock.expectOne(`${API}/api/cart`);
    expect(plus.request.body).toEqual({ items: [{ productId: 1, quantity: 3 }] });
    plus.flush({ items: [{ ...ORDER.items[0], quantity: 3, lineTotal: 29.97 }], total: 29.97 });
    fixture.detectChanges();
    expect(textOf(page)).toContain('Total $29.97');

    button(page, '−').click();
    expect(httpMock.expectOne(`${API}/api/cart`).request.body).toEqual({
      items: [{ productId: 1, quantity: 2 }],
    });
  });

  it('remove sends an empty cart', () => {
    button(page, 'Remove').click();
    expect(httpMock.expectOne(`${API}/api/cart`).request.body).toEqual({ items: [] });
  });
});
