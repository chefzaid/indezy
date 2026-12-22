import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { TranslateModule } from '@ngx-translate/core';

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
export class PublicPageHeaderComponent {
  /** Auth pages show the logo inside their centered card and only need the language switcher at the top. */
  readonly showLogo = input(true);
  readonly language: AppLanguage = getSavedLanguage();

  switchLanguage(language: AppLanguage): void {
    if (language === this.language) {
      return;
    }
    try {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, language);
    } catch {
      // Storage unavailable; reload still runs.
    }
    this.reloadPage();
  }

  /** Separated so tests can stub the full page reload, which keeps the address and any token in it. */
  reloadPage(): void {
    window.location.reload();
  }
}
