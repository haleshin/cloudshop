import { HttpClient } from '@angular/common/http';
import { EnvironmentProviders, Injectable, inject, provideAppInitializer } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Analytics } from './analytics/analytics.service';
import { AuthService } from './auth/auth.service';

/**
 * Shape of /config.json. The deploy job overwrites that file, so one build works everywhere.
 * None of these values is a secret: they are identifiers the browser needs anyway.
 */
export interface AppConfig {
  apiBaseUrl: string;
  entra?: Partial<EntraConfig>;
  ga4MeasurementId?: string;
}

export interface EntraConfig {
  tenantId: string;
  /** Client ID of the SPA app `cloudshop-web`. Empty: sign-in is off. */
  clientId: string;
  /** `api://<cloudshop-api client ID>/access_as_user`. */
  apiScope: string;
}

/** Holds the runtime config once it is loaded. */
@Injectable({ providedIn: 'root' })
export class ConfigService {
  apiBaseUrl = '';
  entra: EntraConfig = { tenantId: '', clientId: '', apiScope: '' };
  /** Empty: no analytics at all. */
  ga4MeasurementId = '';
}

/** Copies a loaded config.json into the ConfigService. A missing field counts as empty. */
export function applyConfig(target: ConfigService, loaded: AppConfig): void {
  target.apiBaseUrl = (loaded.apiBaseUrl ?? '').replace(/\/+$/, '');
  target.entra = {
    tenantId: loaded.entra?.tenantId ?? '',
    clientId: loaded.entra?.clientId ?? '',
    apiScope: loaded.entra?.apiScope ?? '',
  };
  target.ga4MeasurementId = loaded.ga4MeasurementId ?? '';
}

/**
 * Before the app starts: load /config.json, then sign-in (which also finishes a sign-in
 * redirect), then analytics. One initializer, so the order is fixed.
 * If config.json can't be loaded the app does not start: a missing config is a deploy bug.
 */
export function provideAppConfig(): EnvironmentProviders {
  return provideAppInitializer(async () => {
    // Inject everything before the first await: injection only works synchronously here.
    const http = inject(HttpClient);
    const config = inject(ConfigService);
    const auth = inject(AuthService);
    const analytics = inject(Analytics);
    applyConfig(config, await firstValueFrom(http.get<AppConfig>('/config.json')));
    await auth.init(config.entra);
    analytics.init(config.ga4MeasurementId);
  });
}
