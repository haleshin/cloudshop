import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideAppConfig } from './app-config';
import { authInterceptor } from './auth/auth.interceptor';

// One page, no router: /redirect is handled in main.ts before Angular starts.
export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideHttpClient(withInterceptors([authInterceptor])),
    provideAppConfig(),
  ],
};
