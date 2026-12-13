import { Injectable, InjectionToken, computed, inject, signal } from '@angular/core';
import {
  AccountInfo,
  Configuration,
  IPublicClientApplication,
  InteractionRequiredAuthError,
  PublicClientApplication,
} from '@azure/msal-browser';
import type { EntraConfig } from '../app-config';
import { REDIRECT_PATH } from '../../startup';

export type MsalFactory = (config: Configuration) => IPublicClientApplication;

/** Builds the MSAL instance. Tests swap it for a fake. */
export const MSAL_FACTORY = new InjectionToken<MsalFactory>('MSAL_FACTORY', {
  providedIn: 'root',
  factory: () => (config) => new PublicClientApplication(config),
});

/**
 * Entra sign-in with MSAL (`@azure/msal-browser`), redirect flow only.
 * The SPA app `cloudshop-web` signs the user in and gets an access token for the API's
 * `access_as_user` scope; the API checks that token. No secret is involved: a browser
 * can't keep one, so MSAL uses PKCE.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly factory = inject(MSAL_FACTORY);
  private msal: IPublicClientApplication | null = null;
  private scopes: string[] = [];

  /** False when config.json has no Entra values (the laptop): the page says so. */
  readonly configured = signal(false);
  readonly account = signal<AccountInfo | null>(null);
  readonly signedIn = computed(() => this.account() !== null);
  readonly userName = computed(() => {
    const account = this.account();
    return account ? account.name || account.username : '';
  });
  readonly error = signal('');

  /**
   * Called once, after config.json loads. Also finishes a sign-in: after Entra, the
   * /redirect bridge stored the answer and came back here, and handleRedirectPromise()
   * turns it into tokens.
   */
  async init(entra: EntraConfig, origin = window.location.origin): Promise<void> {
    if (!entra.tenantId || !entra.clientId || !entra.apiScope) {
      return;
    }
    const msal = this.factory({
      auth: {
        clientId: entra.clientId,
        authority: `https://login.microsoftonline.com/${entra.tenantId}`,
        redirectUri: `${origin}${REDIRECT_PATH}`,
        postLogoutRedirectUri: `${origin}/`,
      },
      // The cache stays in sessionStorage (MSAL's default): gone when the tab closes.
    });
    try {
      await msal.initialize();
    } catch (err) {
      console.error(err);
      this.error.set('Sign-in is unavailable.');
      return;
    }
    this.msal = msal;
    this.scopes = [entra.apiScope];
    this.configured.set(true);
    try {
      const result = await msal.handleRedirectPromise();
      const account =
        result?.account ?? msal.getActiveAccount() ?? msal.getAllAccounts()[0] ?? null;
      if (account) {
        msal.setActiveAccount(account);
      }
      this.account.set(account);
    } catch (err) {
      // For example the user cancelled on Entra's page. Signing in again still works.
      console.error(err);
      this.error.set('Sign-in did not finish. Please try again.');
    }
  }

  /** Leaves the page for Entra; the answer comes back through /redirect. */
  async signIn(): Promise<void> {
    await this.msal?.loginRedirect({ scopes: this.scopes });
  }

  async signOut(): Promise<void> {
    await this.msal?.logoutRedirect({ account: this.account() ?? undefined });
  }

  /**
   * An access token for the API. From the cache, or renewed silently; only when Entra
   * needs the user (consent, an expired session) does it redirect, and the page leaves.
   */
  async token(): Promise<string> {
    const msal = this.msal;
    const account = this.account();
    if (!msal || !account) {
      throw new Error('Not signed in');
    }
    const request = { scopes: this.scopes, account };
    try {
      return (await msal.acquireTokenSilent(request)).accessToken;
    } catch (err) {
      if (err instanceof InteractionRequiredAuthError) {
        await msal.acquireTokenRedirect(request);
      }
      throw err;
    }
  }
}
