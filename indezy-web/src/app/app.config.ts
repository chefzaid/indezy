import { ApplicationConfig, inject, provideAppInitializer, provideZoneChangeDetection } from '@angular/core';
import { MAT_DIALOG_DEFAULT_OPTIONS, MatDialogConfig } from '@angular/material/dialog';
import { MAT_FORM_FIELD_DEFAULT_OPTIONS } from '@angular/material/form-field';
import { TitleStrategy, provideRouter, withComponentInputBinding, withViewTransitions } from '@angular/router';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideServiceWorker } from '@angular/service-worker';
import { provideTranslateService } from '@ngx-translate/core';
import { provideTranslateHttpLoader } from '@ngx-translate/http-loader';

import { routes } from './app.routes';
import { authInterceptor } from './interceptors/auth.interceptor';
import { errorInterceptor } from './interceptors/error.interceptor';
import { sharedReadsInterceptor } from './services/shared-reads/shared-reads.interceptor';
import { AuthService } from './services/auth/auth.service';
import { provideAppLocale } from './shared/locale/app-locale';
import { ThemeService } from './shared/theme/theme.service';
import { TranslatedTitleStrategy } from './shared/services/translated-title.strategy';
import { BackNavigationService } from './shared/services/back-navigation.service';
import { environment } from '../environments/environment';

export const appConfig: ApplicationConfig = {
  providers: [
    // Angular 21+ bootstraps zoneless by default. The components update plain
    // fields from HTTP subscriptions and rely on Zone.js to refresh the view,
    // so keep zone-based change detection explicitly enabled.
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withViewTransitions()
    ),
    // Each page named in the browser tab, in the language chosen.
    { provide: TitleStrategy, useExisting: TranslatedTitleStrategy },
    { provide: MAT_DIALOG_DEFAULT_OPTIONS, useValue: { ...new MatDialogConfig(), maxWidth: '95vw' } },
    { provide: MAT_FORM_FIELD_DEFAULT_OPTIONS, useValue: { appearance: 'outline' } },
    provideHttpClient(
      withInterceptors([authInterceptor, errorInterceptor, sharedReadsInterceptor])
    ),
    // Production only: the app and the workspace's last answers stay readable offline (ngsw-config.json).
    provideServiceWorker('ngsw-worker.js', { enabled: environment.production, registrationStrategy: 'registerWhenStable:30000' }),
    provideAppLocale(),
    provideAppInitializer(() => inject(ThemeService).restore()),
    provideAppInitializer(() => inject(AuthService).initializeSso()),
    provideAppInitializer(() => inject(BackNavigationService).start()),
    provideTranslateService({
      fallbackLang: 'fr',
      loader: provideTranslateHttpLoader({ prefix: './assets/i18n/', suffix: '.json' })
    })
  ]
};
