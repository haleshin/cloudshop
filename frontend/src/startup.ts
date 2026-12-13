/**
 * The page MSAL sends Entra's answers to (the SPA redirect URI). It runs only the redirect
 * bridge, which hands the answer to the main window (silent renewal in a hidden iframe) or
 * stores it and goes back to the page that started the sign-in (redirect flow).
 */
export const REDIRECT_PATH = '/redirect';

export interface StartupSteps {
  /** Runs `broadcastResponseToMainFrame()` from `@azure/msal-browser/redirect-bridge`. */
  bridge: () => Promise<unknown>;
  /** Starts the Angular app (config.json, MSAL, the shop). */
  app: () => Promise<unknown>;
}

/** Exactly one of the two steps runs: on /redirect the app never starts. */
export function start(pathname: string, steps: StartupSteps): Promise<unknown> {
  return pathname === REDIRECT_PATH ? steps.bridge() : steps.app();
}
