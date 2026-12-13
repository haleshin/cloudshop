import swa from '../public/staticwebapp.config.json';
import { REDIRECT_PATH, start } from './startup';

describe('start', () => {
  function steps() {
    return { bridge: vi.fn(() => Promise.resolve()), app: vi.fn(() => Promise.resolve()) };
  }

  it('on /redirect runs only the MSAL bridge: the app (config.json, MSAL, the shop) never starts', async () => {
    const s = steps();
    await start('/redirect', s);
    expect(s.bridge).toHaveBeenCalledOnce();
    expect(s.app).not.toHaveBeenCalled();
  });

  it.each(['/', '/index.html', '/redirect/x', '/redirects'])(
    'on %s starts only the app',
    async (path) => {
      const s = steps();
      await start(path, s);
      expect(s.app).toHaveBeenCalledOnce();
      expect(s.bridge).not.toHaveBeenCalled();
    },
  );
});

describe('staticwebapp.config.json', () => {
  it('serves index.html for /redirect', () => {
    expect(REDIRECT_PATH).toBe('/redirect');
    expect(swa.navigationFallback.rewrite).toBe('/index.html');
    // Only paths with a file extension are excluded from the fallback.
    for (const pattern of swa.navigationFallback.exclude) {
      expect(pattern).toMatch(/^\/\*\.(\{[a-z,]+\}|[a-z]+)$/);
    }
  });

  it('sends no Cross-Origin-Opener-Policy header (it would cut the bridge off from the main window)', () => {
    expect(JSON.stringify(swa).toLowerCase()).not.toContain('cross-origin-opener-policy');
  });
});
