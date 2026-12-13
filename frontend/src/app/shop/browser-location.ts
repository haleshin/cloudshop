import { Injectable } from '@angular/core';

/** `window.location.assign`, behind a class so tests can check where the page would go. */
@Injectable({ providedIn: 'root' })
export class BrowserLocation {
  assign(url: string): void {
    window.location.assign(url);
  }
}
