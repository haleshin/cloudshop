import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { FakeAuth, button, textOf } from '../testing/fakes';
import { App } from './app';
import { ConfigService, applyConfig } from './app-config';
import { AuthService } from './auth/auth.service';

describe('App', () => {
  let httpMock: HttpTestingController;
  let auth: FakeAuth;

  beforeEach(async () => {
    auth = new FakeAuth();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: 'http://api.test' } },
        { provide: AuthService, useValue: auth },
      ],
    }).compileComponents();
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  /** Renders the page and answers the two public calls every visit makes. */
  async function render(): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(App);
    httpMock.expectOne('http://api.test/health').flush({ status: 'UP' });
    httpMock.expectOne('http://api.test/api/products').flush([]);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('renders the heading, and says when sign-in is not configured', async () => {
    auth.configured.set(false);
    const page = await render();
    expect(page.querySelector('h1')?.textContent).toBe('Cloudshop');
    expect(textOf(page.querySelector('header') as HTMLElement)).toBe(
      'Cloudshop Sign-in not configured',
    );
  });

  it('shows "API status: ok" in the footer when /health answers UP', async () => {
    const fixture = TestBed.createComponent(App);
    httpMock.expectOne('http://api.test/health').flush({ status: 'UP' });
    httpMock.expectOne('http://api.test/api/products').flush([]);
    await fixture.whenStable();
    const footer = (fixture.nativeElement as HTMLElement).querySelector('footer') as HTMLElement;
    expect(textOf(footer)).toBe('API status: ok');
  });

  it('shows "API unreachable" when /health fails', async () => {
    const fixture = TestBed.createComponent(App);
    httpMock
      .expectOne('http://api.test/health')
      .error(new ProgressEvent('error'), { status: 0, statusText: 'Unknown Error' });
    httpMock.expectOne('http://api.test/api/products').flush([]);
    await fixture.whenStable();
    expect(textOf(fixture.nativeElement as HTMLElement)).toContain('API unreachable');
  });

  it('signed out: Sign in starts the sign-in', async () => {
    const page = await render();
    button(page.querySelector('header') as HTMLElement, 'Sign in').click();
    expect(auth.signInCalls).toBe(1);
  });

  it("signed in: shows the user's name, loads the cart and the orders, and signs out", async () => {
    auth.signInAs('Ada Lovelace');
    const fixture = TestBed.createComponent(App);
    httpMock.expectOne('http://api.test/health').flush({ status: 'UP' });
    httpMock.expectOne('http://api.test/api/products').flush([]);
    httpMock.expectOne('http://api.test/api/cart').flush({ items: [], total: 0 });
    httpMock.expectOne('http://api.test/api/orders').flush([]);
    await fixture.whenStable();
    const header = (fixture.nativeElement as HTMLElement).querySelector('header') as HTMLElement;
    expect(textOf(header)).toBe('Cloudshop Ada Lovelace Sign out');
    button(header, 'Sign out').click();
    expect(auth.signOutCalls).toBe(1);
  });
});

describe('applyConfig', () => {
  it('reads the deploy shape and trims the trailing slash', () => {
    const config = new ConfigService();
    applyConfig(config, {
      apiBaseUrl: 'https://api.test/',
      entra: { tenantId: 't', clientId: 'c', apiScope: 'api://x/access_as_user' },
      ga4MeasurementId: 'G-1',
    });
    expect(config.apiBaseUrl).toBe('https://api.test');
    expect(config.entra).toEqual({
      tenantId: 't',
      clientId: 'c',
      apiScope: 'api://x/access_as_user',
    });
    expect(config.ga4MeasurementId).toBe('G-1');
  });

  it('treats missing fields as empty (sign-in and analytics off)', () => {
    const config = new ConfigService();
    applyConfig(config, { apiBaseUrl: 'http://localhost:8080' });
    expect(config.entra).toEqual({ tenantId: '', clientId: '', apiScope: '' });
    expect(config.ga4MeasurementId).toBe('');
  });
});
