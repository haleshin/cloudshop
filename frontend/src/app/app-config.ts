import { HttpClient } from '@angular/common/http';
import { EnvironmentProviders, Injectable, inject, provideAppInitializer } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** Shape of /config.json. The deploy job overwrites that file, so one build works everywhere. */
export interface AppConfig {
  apiBaseUrl: string;
}

/** Holds the runtime config once it is loaded. */
@Injectable({ providedIn: 'root' })
export class ConfigService {
  apiBaseUrl = '';
}

/**
 * Loads /config.json before the app starts. If it can't be loaded the app does not start:
 * a missing config is a deploy bug, not something to hide.
 */
export function provideAppConfig(): EnvironmentProviders {
  return provideAppInitializer(async () => {
    const http = inject(HttpClient);
    const config = inject(ConfigService);
    const loaded = await firstValueFrom(http.get<AppConfig>('/config.json'));
    config.apiBaseUrl = loaded.apiBaseUrl.replace(/\/+$/, '');
  });
}
