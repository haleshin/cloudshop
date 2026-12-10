import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { App } from './app';
import { ConfigService } from './app-config';

describe('App', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { apiBaseUrl: 'http://api.test' } },
      ],
    }).compileComponents();
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  async function render(): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('renders the heading', async () => {
    const page = await render();
    expect(page.querySelector('h1')?.textContent).toBe('Cloudshop');
    httpMock.expectOne('http://api.test/health');
  });

  it('shows "API status: ok" when /health answers UP', async () => {
    const fixture = TestBed.createComponent(App);
    httpMock.expectOne('http://api.test/health').flush({ status: 'UP' });
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('API status: ok');
  });

  it('shows "API unreachable" when /health fails', async () => {
    const fixture = TestBed.createComponent(App);
    httpMock
      .expectOne('http://api.test/health')
      .error(new ProgressEvent('error'), { status: 0, statusText: 'Unknown Error' });
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('API unreachable');
  });
});
