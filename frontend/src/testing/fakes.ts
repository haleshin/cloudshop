import { computed, signal } from '@angular/core';
import type { AccountInfo } from '@azure/msal-browser';

/**
 * Test doubles shared by the specs. No vitest import here, so this file also compiles
 * with the app's tsconfig (it is never bundled: nothing in the app imports it).
 */

/** Stands in for AuthService: no MSAL, no Entra. */
export class FakeAuth {
  readonly configured = signal(true);
  readonly account = signal<AccountInfo | null>(null);
  readonly signedIn = computed(() => this.account() !== null);
  readonly userName = computed(() => this.account()?.name ?? '');
  readonly error = signal('');
  signInCalls = 0;
  signOutCalls = 0;

  signInAs(name: string): this {
    this.account.set({ name, username: 'ada@example.test' } as AccountInfo);
    return this;
  }

  signIn(): Promise<void> {
    this.signInCalls++;
    return Promise.resolve();
  }

  signOut(): Promise<void> {
    this.signOutCalls++;
    return Promise.resolve();
  }

  token(): Promise<string> {
    return Promise.resolve('test-token');
  }
}

/** Stands in for BrowserLocation: records where the page would go. */
export class FakeLocation {
  readonly assigned: string[] = [];

  assign(url: string): void {
    this.assigned.push(url);
  }
}

/** The GA4 events gtag queued in window.dataLayer, as [name, params]. */
export function gaEvents(): [string, Record<string, unknown>][] {
  return (window.dataLayer ?? [])
    .map((entry) => Array.from(entry as ArrayLike<unknown>))
    .filter((args) => args[0] === 'event')
    .map((args) => [args[1] as string, args[2] as Record<string, unknown>]);
}

/** Forgets gtag between tests (jsdom never downloads gtag.js itself). */
export function resetGa(): void {
  delete window.dataLayer;
  delete window.gtag;
  document.querySelectorAll('script[src*="googletagmanager"]').forEach((s) => s.remove());
}

/**
 * The visible text of a rendered element: its text nodes joined by single spaces
 * (Angular drops the whitespace between elements, so textContent would glue them).
 */
export function textOf(element: HTMLElement): string {
  const parts: string[] = [];
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
  for (let node = walker.nextNode(); node; node = walker.nextNode()) {
    const text = (node.textContent ?? '').replace(/\s+/g, ' ').trim();
    if (text) {
      parts.push(text);
    }
  }
  return parts.join(' ');
}

/** The first button whose text is exactly `label`. */
export function button(element: HTMLElement, label: string): HTMLButtonElement {
  const found = Array.from(element.querySelectorAll('button')).find(
    (b) => (b.textContent ?? '').trim() === label,
  );
  if (!found) {
    throw new Error(`no button "${label}"`);
  }
  return found;
}
