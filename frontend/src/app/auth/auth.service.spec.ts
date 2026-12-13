import { TestBed } from '@angular/core/testing';
import { AccountInfo, InteractionRequiredAuthError } from '@azure/msal-browser';
import { AuthService, MSAL_FACTORY } from './auth.service';

const ENTRA = {
  tenantId: '11111111-1111-1111-1111-111111111111',
  clientId: '22222222-2222-2222-2222-222222222222',
  apiScope: 'api://33333333-3333-3333-3333-333333333333/access_as_user',
};
const ACCOUNT = { name: 'Ada Lovelace', username: 'ada@example.test' } as AccountInfo;

/** A fake MSAL instance: only the methods AuthService uses. */
function fakeMsal() {
  return {
    initialize: vi.fn(() => Promise.resolve()),
    handleRedirectPromise: vi.fn(() => Promise.resolve<{ account: AccountInfo } | null>(null)),
    getActiveAccount: vi.fn((): AccountInfo | null => null),
    getAllAccounts: vi.fn((): AccountInfo[] => []),
    setActiveAccount: vi.fn(),
    loginRedirect: vi.fn(() => Promise.resolve()),
    logoutRedirect: vi.fn(() => Promise.resolve()),
    acquireTokenSilent: vi.fn(() => Promise.resolve({ accessToken: 'access-token' })),
    acquireTokenRedirect: vi.fn(() => Promise.resolve()),
  };
}

describe('AuthService', () => {
  let msal: ReturnType<typeof fakeMsal>;
  let factory: ReturnType<typeof vi.fn>;
  let auth: AuthService;

  beforeEach(() => {
    msal = fakeMsal();
    factory = vi.fn(() => msal);
    TestBed.configureTestingModule({ providers: [{ provide: MSAL_FACTORY, useValue: factory }] });
    auth = TestBed.inject(AuthService);
  });

  it('is off without Entra values: no MSAL instance at all', async () => {
    await auth.init({ tenantId: '', clientId: '', apiScope: '' });
    expect(factory).not.toHaveBeenCalled();
    expect(auth.configured()).toBe(false);
    expect(auth.signedIn()).toBe(false);
    await expect(auth.token()).rejects.toThrow('Not signed in');
  });

  it('builds MSAL for the tenant, with /redirect and / as the redirect URIs', async () => {
    await auth.init(ENTRA, 'https://shop.test');
    expect(factory).toHaveBeenCalledWith({
      auth: {
        clientId: ENTRA.clientId,
        authority: `https://login.microsoftonline.com/${ENTRA.tenantId}`,
        redirectUri: 'https://shop.test/redirect',
        postLogoutRedirectUri: 'https://shop.test/',
      },
    });
    expect(msal.initialize).toHaveBeenCalled();
    expect(auth.configured()).toBe(true);
    expect(auth.signedIn()).toBe(false);
  });

  it('finishes a sign-in redirect: the account becomes active and its name is shown', async () => {
    msal.handleRedirectPromise.mockResolvedValue({ account: ACCOUNT });
    await auth.init(ENTRA, 'https://shop.test');
    expect(msal.setActiveAccount).toHaveBeenCalledWith(ACCOUNT);
    expect(auth.signedIn()).toBe(true);
    expect(auth.userName()).toBe('Ada Lovelace');
  });

  it('signs in by redirect, asking for the API scope', async () => {
    await auth.init(ENTRA, 'https://shop.test');
    await auth.signIn();
    expect(msal.loginRedirect).toHaveBeenCalledWith({ scopes: [ENTRA.apiScope] });
  });

  it('gets the token silently when it can', async () => {
    msal.handleRedirectPromise.mockResolvedValue({ account: ACCOUNT });
    await auth.init(ENTRA, 'https://shop.test');
    await expect(auth.token()).resolves.toBe('access-token');
    expect(msal.acquireTokenSilent).toHaveBeenCalledWith({
      scopes: [ENTRA.apiScope],
      account: ACCOUNT,
    });
    expect(msal.acquireTokenRedirect).not.toHaveBeenCalled();
  });

  it('falls back to a redirect when Entra needs the user', async () => {
    msal.handleRedirectPromise.mockResolvedValue({ account: ACCOUNT });
    msal.acquireTokenSilent.mockRejectedValue(
      new InteractionRequiredAuthError('interaction_required', 'test-correlation-id'),
    );
    await auth.init(ENTRA, 'https://shop.test');
    await expect(auth.token()).rejects.toBeInstanceOf(InteractionRequiredAuthError);
    expect(msal.acquireTokenRedirect).toHaveBeenCalledWith({
      scopes: [ENTRA.apiScope],
      account: ACCOUNT,
    });
  });

  it('keeps sign-in usable when the redirect answer is an error', async () => {
    msal.handleRedirectPromise.mockRejectedValue(new Error('user_cancelled'));
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    await auth.init(ENTRA, 'https://shop.test');
    expect(auth.configured()).toBe(true);
    expect(auth.signedIn()).toBe(false);
    expect(auth.error()).toContain('try again');
  });
});
