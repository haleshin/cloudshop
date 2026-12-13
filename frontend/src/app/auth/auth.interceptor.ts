import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { from, switchMap } from 'rxjs';
import { ConfigService } from '../app-config';
import { AuthService } from './auth.service';

/**
 * True only for the API routes that need the user: the cart and the orders.
 * Products, config.json, images and Google never get a token.
 */
export function needsToken(url: string, apiBaseUrl: string): boolean {
  const path = url.split(/[?#]/)[0];
  return (
    path === `${apiBaseUrl}/api/cart` ||
    path === `${apiBaseUrl}/api/orders` ||
    path.startsWith(`${apiBaseUrl}/api/orders/`)
  );
}

/** Adds `Authorization: Bearer <access token>` to cart and order calls. */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const { apiBaseUrl } = inject(ConfigService);
  if (!needsToken(req.url, apiBaseUrl)) {
    return next(req);
  }
  const auth = inject(AuthService);
  return from(auth.token()).pipe(
    switchMap((token) => next(req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }))),
  );
};
