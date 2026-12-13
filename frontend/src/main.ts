import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';
import { start } from './startup';

start(window.location.pathname, {
  // A separate chunk, loaded only on /redirect.
  bridge: () =>
    import('@azure/msal-browser/redirect-bridge').then((m) => m.broadcastResponseToMainFrame()),
  app: () => bootstrapApplication(App, appConfig),
}).catch((err) => console.error(err));
