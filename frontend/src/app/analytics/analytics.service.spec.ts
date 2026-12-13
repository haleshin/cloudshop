import { TestBed } from '@angular/core/testing';
import { gaEvents, resetGa } from '../../testing/fakes';
import type { Order } from '../shop/shop-api';
import { Analytics } from './analytics.service';

const ORDER: Order = {
  id: '0b9f3c1e-7d4a-4c55-9a0e-3f2b1d6e8a77',
  customerName: 'Ada Lovelace',
  createdAt: '2026-12-13T10:00:00.000Z',
  currency: 'USD',
  items: [
    { productId: 1, title: 'Essence Mascara', price: 9.99, quantity: 3, lineTotal: 29.97 },
    { productId: 2, title: 'Eyeshadow Palette', price: 19.99, quantity: 1, lineTotal: 19.99 },
  ],
  total: 49.96,
  status: 'RECEIPT_PENDING',
};

describe('Analytics', () => {
  let analytics: Analytics;

  beforeEach(() => {
    resetGa();
    analytics = TestBed.inject(Analytics);
  });

  it('does nothing at all without a measurement ID', () => {
    analytics.init('');
    analytics.addToCart({ productId: 1, title: 'x', price: 1 });
    analytics.purchase(ORDER);
    analytics.downloadReceipt(ORDER.id);
    expect(document.querySelector('script[src*="googletagmanager"]')).toBeNull();
    expect(window.gtag).toBeUndefined();
    expect(window.dataLayer).toBeUndefined();
  });

  it('loads gtag.js for the measurement ID', () => {
    analytics.init('G-TEST123');
    const script = document.querySelector<HTMLScriptElement>('script[src*="googletagmanager"]');
    expect(script?.src).toBe('https://www.googletagmanager.com/gtag/js?id=G-TEST123');
    expect(script?.async).toBe(true);
    const commands = (window.dataLayer ?? []).map((e) => Array.from(e as ArrayLike<unknown>)[0]);
    expect(commands).toEqual(['js', 'config']);
  });

  it('sends the three events with product and order data only', () => {
    analytics.init('G-TEST123');
    analytics.addToCart({ productId: 1, title: 'Essence Mascara', price: 9.99 });
    analytics.purchase(ORDER);
    analytics.downloadReceipt(ORDER.id);

    expect(gaEvents()).toEqual([
      [
        'add_to_cart',
        {
          currency: 'USD',
          value: 9.99,
          items: [{ item_id: '1', item_name: 'Essence Mascara', price: 9.99, quantity: 1 }],
        },
      ],
      [
        'purchase',
        {
          transaction_id: ORDER.id,
          currency: 'USD',
          value: 49.96,
          items: [
            { item_id: '1', item_name: 'Essence Mascara', price: 9.99, quantity: 3 },
            { item_id: '2', item_name: 'Eyeshadow Palette', price: 19.99, quantity: 1 },
          ],
        },
      ],
      ['download_receipt', { order_id: ORDER.id }],
    ]);
    // The order carried the customer's name; no event does.
    const sent = JSON.stringify(gaEvents());
    expect(sent).not.toContain('Ada');
    expect(sent).not.toMatch(/user|email|oid|customer/i);
  });
});
