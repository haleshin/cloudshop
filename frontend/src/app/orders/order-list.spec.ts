import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FakeLocation, button, gaEvents, resetGa, textOf } from '../../testing/fakes';
import { Analytics } from '../analytics/analytics.service';
import { ConfigService } from '../app-config';
import { BrowserLocation } from '../shop/browser-location';
import { OrderStatus, OrderSummary } from '../shop/shop-api';
import { OrderList } from './order-list';
import { MAX_POLLS, OrdersStore, POLL_INTERVAL_MS } from './orders.store';

const API = 'http://api.test';
const ID = '0b9f3c1e-7d4a-4c55-9a0e-3f2b1d6e8a77';

function order(status: OrderStatus): OrderSummary {
  return { id: ID, createdAt: '2026-12-13T10:00:00.000Z', total: 19.98, status, itemCount: 2 };
}

describe('OrderList', () => {
  let httpMock: HttpTestingController;
  let location: FakeLocation;
  let fixture: ComponentFixture<OrderList>;
  let page: HTMLElement;

  beforeEach(() => {
    vi.useFakeTimers();
    resetGa();
    location = new FakeLocation();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: API } },
        { provide: BrowserLocation, useValue: location },
      ],
    });
    TestBed.inject(Analytics).init('G-TEST');
    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(OrderList);
    page = fixture.nativeElement as HTMLElement;
    TestBed.inject(OrdersStore).load();
  });

  afterEach(() => {
    httpMock.verify();
    vi.useRealTimers();
  });

  function answer(...orders: OrderSummary[]): void {
    httpMock.expectOne(`${API}/api/orders`).flush(orders);
    fixture.detectChanges();
  }

  it('polls every 5 s while the receipt is pending, and stops once it is ready', () => {
    expect(POLL_INTERVAL_MS).toBe(5_000);
    answer(order('RECEIPT_PENDING'));
    expect(textOf(page)).toContain('2 items $19.98 Generating receipt…');

    vi.advanceTimersByTime(4_999);
    httpMock.expectNone(`${API}/api/orders`);
    vi.advanceTimersByTime(1);
    answer(order('RECEIPT_READY'));
    expect(button(page, 'Download receipt')).toBeTruthy();
    expect(textOf(page)).not.toContain('Generating');

    vi.advanceTimersByTime(60_000);
    httpMock.expectNone(`${API}/api/orders`);
  });

  it('gives up after 2 minutes (24 polls) and says so', () => {
    expect(MAX_POLLS * POLL_INTERVAL_MS).toBe(120_000);
    answer(order('RECEIPT_PENDING'));
    for (let i = 0; i < MAX_POLLS; i++) {
      vi.advanceTimersByTime(POLL_INTERVAL_MS);
      answer(order('RECEIPT_PENDING'));
    }
    vi.advanceTimersByTime(60_000);
    httpMock.expectNone(`${API}/api/orders`);
    expect(textOf(page)).toContain('Receipt not ready yet, reload later');
  });

  it('shows a failed order as Failed, without polling', () => {
    answer(order('FAILED'));
    expect(textOf(page)).toContain('$19.98 Failed');
    vi.advanceTimersByTime(10_000);
    httpMock.expectNone(`${API}/api/orders`);
  });

  it('download asks the API for a link, sends download_receipt, then goes to the link', () => {
    answer(order('RECEIPT_READY'));
    button(page, 'Download receipt').click();
    const link = 'https://cloudshop-app-files.s3.test/receipts/r.pdf?X-Amz-Expires=300';
    const req = httpMock.expectOne(`${API}/api/orders/${ID}/receipt`);
    expect(req.request.method).toBe('GET');
    req.flush({ url: link, expiresAt: '2026-12-13T10:05:00Z' });

    expect(gaEvents()).toEqual([['download_receipt', { order_id: ID }]]);
    expect(location.assigned).toEqual([link]);
  });
});
