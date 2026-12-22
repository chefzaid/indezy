import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject, input } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AuthService } from '../../../services/auth/auth.service';
import { AppLanguage, LANGUAGE_STORAGE_KEY, getSavedLanguage } from '../../locale/app-locale';
import { LogoComponent } from '../logo/logo.component';

/** Header of the pages opened without an account: the logo, and French or English for whoever reads them. */
@Component({
  selector: 'app-public-page-header',
  imports: [RouterLink, MatButtonModule, TranslateModule, LogoComponent],
  templateUrl: './public-page-header.component.html',
  styleUrls: ['./public-page-header.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PublicPageHeaderComponent implements OnInit {
  private readonly auth = inject(AuthService, { optional: true });
  private readonly translate = inject(TranslateService, { optional: true });
  private readonly router = inject(Router, { optional: true });
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  /** Auth pages show the logo inside their centered card and only need the language switcher at the top. */
  readonly showLogo = input(true);
  /** Suppresses the public header automatically when the signed-in App Shell already renders the toolbar. */
  readonly showWhenAuthenticated = input(false);
  language: AppLanguage = this.detectLanguage();

  ngOnInit(): void {
    this.language = this.detectLanguage();
    this.translate?.onLangChange.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      this.language = event.lang === 'en' ? 'en' : 'fr';
      this.changes.markForCheck();
    });
  }

  get visible(): boolean {
    return this.showWhenAuthenticated() || !this.auth?.isAuthenticated?.();
  }

  get homeRoute(): string {
    return this.language === 'en' ? '/en' : '/';
  }

  switchLanguage(language: AppLanguage): void {
    if (language === this.language) {
      return;
    }
    try {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, language);
    } catch {
      // Storage unavailable; reload/navigation still runs.
    }
    const localized = this.localizedHelpTarget(language);
    if (localized && this.router) {
      this.language = language;
      this.translate?.use(language);
      globalThis.document?.documentElement?.setAttribute('lang', language);
      void this.router.navigateByUrl(localized);
      this.changes.markForCheck();
      return;
    }
    this.reloadPage();
  }

  /** Separated so tests can stub the full page reload, which keeps the address and any token in it. */
  reloadPage(): void {
    window.location.reload();
  }

  private detectLanguage(): AppLanguage {
    const current = this.translate?.getCurrentLang?.() || this.translate?.currentLang;
    if (current === 'en' || current === 'fr') {
      return current;
    }
    const url = this.router?.url ?? globalThis.location?.pathname ?? '';
    if (/^\/en(\/|$)/.test(url)) {
      return 'en';
    }
    if (/^\/aide(\/|$)/.test(url)) {
      return 'fr';
    }
    return getSavedLanguage();
  }

  /** Maps localized public help URLs (/aide* <-> /en/help*) so language switches do not bounce back. */
  private localizedHelpTarget(language: AppLanguage): string | null {
    const url = this.router?.url ?? '';
    const match = /^\/(aide|en\/help)(\/[^?#]*)?(\?[^#]*)?(#.*)?$/.exec(url);
    if (!match) {
      return null;
    }
    const prefix = language === 'en' ? '/en/help' : '/aide';
    return `${prefix}${match[2] ?? ''}${match[3] ?? ''}${match[4] ?? ''}`;
  }
}
