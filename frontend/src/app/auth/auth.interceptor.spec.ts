import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { FakeAuth } from '../../testing/fakes';
import { ConfigService } from '../app-config';
import { authInterceptor, needsToken } from './auth.interceptor';
import { AuthService } from './auth.service';

describe('authInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: 'http://api.test' } },
        { provide: AuthService, useValue: new FakeAuth().signInAs('Ada') },
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  /** The token comes from a promise, so the request leaves a moment later. */
  const tick = () => new Promise((resolve) => setTimeout(resolve));

  it.each([
    ['GET', 'http://api.test/api/cart'],
    ['PUT', 'http://api.test/api/cart'],
    ['POST', 'http://api.test/api/orders'],
    ['GET', 'http://api.test/api/orders/0b9f3c1e-7d4a-4c55-9a0e-3f2b1d6e8a77/receipt'],
  ])('adds the bearer token to %s %s', async (method, url) => {
    http.request(method, url, { body: null }).subscribe();
    await tick();
    const req = httpMock.expectOne(url);
    expect(req.request.headers.get('Authorization')).toBe('Bearer test-token');
    req.flush({});
  });

  it.each([
    'http://api.test/api/products',
    'http://api.test/health',
    '/config.json',
    'https://cdn.dummyjson.com/product-images/1/thumbnail.webp',
    'https://www.google-analytics.com/g/collect',
  ])('never sends the token to %s', async (url) => {
    http.get(url).subscribe();
    await tick();
    const req = httpMock.expectOne(url);
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({});
  });
});

describe('needsToken', () => {
  it('matches only the cart and order routes, on the API itself', () => {
    expect(needsToken('http://api.test/api/cart', 'http://api.test')).toBe(true);
    expect(needsToken('http://api.test/api/orders?x=1', 'http://api.test')).toBe(true);
    expect(needsToken('http://api.test/api/cartx', 'http://api.test')).toBe(false);
    expect(needsToken('http://api.test/api/me', 'http://api.test')).toBe(false);
    expect(needsToken('https://evil.test/api/cart', 'http://api.test')).toBe(false);
    // Proxy mode on the laptop: an empty base URL means same origin.
    expect(needsToken('/api/cart', '')).toBe(true);
    expect(needsToken('https://evil.test/api/cart', '')).toBe(false);
  });
});
