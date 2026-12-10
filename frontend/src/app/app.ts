import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { ConfigService } from './app-config';

type ApiStatus = 'checking' | 'ok' | 'unreachable';

@Component({
  selector: 'app-root',
  styleUrl: './app.css',
  templateUrl: './app.html',
})
export class App {
  protected readonly status = signal<ApiStatus>('checking');

  constructor() {
    const http = inject(HttpClient);
    const { apiBaseUrl } = inject(ConfigService);
    // Any failure (API down, CORS refused, unexpected body) shows as "unreachable".
    http.get<{ status?: string }>(`${apiBaseUrl}/health`).subscribe({
      next: (body) => this.status.set(body?.status === 'UP' ? 'ok' : 'unreachable'),
      error: () => this.status.set('unreachable'),
    });
  }
}
