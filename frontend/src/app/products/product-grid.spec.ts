import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FakeAuth, button, gaEvents, resetGa, textOf } from '../../testing/fakes';
import { Analytics } from '../analytics/analytics.service';
import { ConfigService } from '../app-config';
import { AuthService } from '../auth/auth.service';
import { CartSidebar } from '../cart/cart-sidebar';
import { Product } from '../shop/shop-api';
import { ProductGrid } from './product-grid';

/** The grid next to the sidebar, as on the page. */
@Component({
  imports: [ProductGrid, CartSidebar],
  template: '<app-product-grid /><app-cart-sidebar />',
})
class Shop {}

const PRODUCTS: Product[] = [
  { id: 1, title: 'Essence Mascara', price: 9.99, thumbnail: 'https://cdn.test/1.webp' },
  { id: 2, title: 'Eyeshadow Palette', price: 19.99, thumbnail: 'https://cdn.test/2.webp' },
];

describe('ProductGrid', () => {
  let auth: FakeAuth;
  let httpMock: HttpTestingController;
  let fixture: ComponentFixture<Shop>;
  let page: HTMLElement;

  beforeEach(() => {
    resetGa();
    auth = new FakeAuth();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: 'http://api.test' } },
        { provide: AuthService, useValue: auth },
      ],
    });
    TestBed.inject(Analytics).init('G-TEST');
    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Shop);
    page = fixture.nativeElement as HTMLElement;
    httpMock.expectOne('http://api.test/api/products').flush(PRODUCTS);
    fixture.detectChanges();
  });

  afterEach(() => httpMock.verify());

  function addToCart(index: number): void {
    const buttons = Array.from(page.querySelectorAll<HTMLButtonElement>('.card button'));
    buttons[index].click();
    fixture.detectChanges();
  }

  it('shows each product with its thumbnail, title and price', () => {
    const cards = page.querySelectorAll('.card');
    expect(cards.length).toBe(2);
    expect(textOf(cards[0] as HTMLElement)).toBe('Essence Mascara $9.99 Add to cart');
    expect(cards[1].querySelector('img')?.getAttribute('src')).toBe('https://cdn.test/2.webp');
  });

  it('add to cart sends the whole cart, without a price, and shows what the API answers', () => {
    auth.signInAs('Ada');
    fixture.detectChanges();
    addToCart(0);

    const put = httpMock.expectOne('http://api.test/api/cart');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ items: [{ productId: 1, quantity: 1 }] });
    put.flush({
      items: [
        { productId: 1, title: 'Essence Mascara', price: 9.99, quantity: 1, lineTotal: 9.99 },
      ],
      total: 9.99,
    });
    fixture.detectChanges();

    expect(textOf(page.querySelector('.sidebar') as HTMLElement)).toContain(
      'Essence Mascara − 1 + Remove $9.99 Total $9.99',
    );
    expect(gaEvents()).toEqual([
      [
        'add_to_cart',
        {
          currency: 'USD',
          value: 9.99,
          items: [{ item_id: '1', item_name: 'Essence Mascara', price: 9.99, quantity: 1 }],
        },
      ],
    ]);

    // The same product again: the next PUT carries quantity 2.
    addToCart(0);
    expect(httpMock.expectOne('http://api.test/api/cart').request.body).toEqual({
      items: [{ productId: 1, quantity: 2 }],
    });
  });

  it("shows the API's message when it refuses the cart", () => {
    auth.signInAs('Ada');
    fixture.detectChanges();
    addToCart(1);
    httpMock
      .expectOne('http://api.test/api/cart')
      .flush(
        { status: 'error', error: 'InvalidQuantity', message: 'quantity must be between 1 and 10' },
        { status: 400, statusText: 'Bad Request' },
      );
    fixture.detectChanges();
    expect(textOf(page)).toContain('quantity must be between 1 and 10');
    expect(gaEvents()).toEqual([]);
  });

  it('asks you to sign in when you are signed out, and sends nothing', () => {
    addToCart(0);
    httpMock.expectNone('http://api.test/api/cart');
    expect(textOf(page)).toContain('Sign in to add items to your cart.');
    button(page, 'Sign in').click();
    expect(auth.signInCalls).toBe(1);
    expect(gaEvents()).toEqual([]);
  });
});
