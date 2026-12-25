import { ChangeDetectionStrategy, Component, DOCUMENT, DestroyRef, OnDestroy, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Meta, Title } from '@angular/platform-browser';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { SIGN_UP_OPEN } from '../../shared/utils/sign-up';
import { AuthService } from '../../services/auth/auth.service';
import { AppLanguage, LANGUAGE_STORAGE_KEY } from '../../shared/locale/app-locale';
import { LogoComponent } from '../../shared/components/logo/logo.component';
import { ThemeService } from '../../shared/theme/theme.service';

const ENGLISH_BANNER_DISMISSED_KEY = 'indezy.home.englishBannerDismissed';

/** A feature or trust block: its icon, i18n key, and optional category tag. */
interface HomeCard {
  key: string;
  icon: string;
  category?: string;
}

interface PillarBlock {
  key: 'acquire' | 'optimize' | 'deliver';
  icon: string;
  pointIndices: readonly number[];
}

interface PublicToolCard {
  key: 'tjm' | 'facturx' | 'barometer';
  icon: string;
  frRoute: string;
  enRoute: string;
}

interface BoardLane {
  column: string;
  cards: { role: string; client: string; rate: number }[];
}

const HERO_BOARDS: Record<AppLanguage, BoardLane[]> = {
  fr: [
    { column: 'CONTACT', cards: [{ role: 'Lead Java', client: 'ESN · Lyon', rate: 650 }, { role: 'DevOps AWS', client: 'Télétravail', rate: 600 }] },
    { column: 'INTERVIEW', cards: [{ role: 'Architecte cloud', client: 'Banque · Paris', rate: 750 }] },
    { column: 'OFFER', cards: [{ role: 'Tech lead Angular', client: 'Retail · Lille', rate: 700 }] },
    { column: 'LOST', cards: [{ role: 'Dev Python', client: 'Startup', rate: 500 }] },
    { column: 'WON', cards: [{ role: 'Data engineer', client: 'Énergie · Nantes', rate: 680 }] }
  ],
  en: [
    { column: 'CONTACT', cards: [{ role: 'Java Tech Lead', client: 'Agency · Lyon', rate: 650 }, { role: 'AWS DevOps', client: 'Remote', rate: 600 }] },
    { column: 'INTERVIEW', cards: [{ role: 'Cloud Architect', client: 'Banking · Paris', rate: 750 }] },
    { column: 'OFFER', cards: [{ role: 'Angular Lead', client: 'Retail · Lille', rate: 700 }] },
    { column: 'LOST', cards: [{ role: 'Python Dev', client: 'Startup', rate: 500 }] },
    { column: 'WON', cards: [{ role: 'Data Engineer', client: 'Energy · Nantes', rate: 680 }] }
  ]
};

/** The address of the page in each language: French at the root, English under /en. */
export const HOME_PATHS: Record<AppLanguage, string> = { fr: '/', en: '/en' };

/**
 * Enterprise presentation website every visitor lands on (see docs/features.md#presentation-page): what Indezy delivers
 * for French IT freelancers, in French at `/` and English at `/en`, with **Sign in** or **Open the dashboard**.
 */
@Component({
  selector: 'app-home',
  imports: [RouterLink, MatButtonModule, MatIconModule, MatTooltipModule, TranslateModule, LogoComponent],
  templateUrl: './home.component.html',
  styleUrls: ['./home.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class HomeComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly title = inject(Title);
  private readonly meta = inject(Meta);
  private readonly document = inject(DOCUMENT);
  private readonly destroyRef = inject(DestroyRef);
  private readonly theme = inject(ThemeService);
  readonly auth = inject(AuthService);

  language: AppLanguage = 'fr';
  isDark = false;
  showEnglishBanner = false;

  readonly metrics = ['boards', 'statuses', 'compliance', 'pricing'] as const;

  readonly features: HomeCard[] = [
    { key: 'feed', icon: 'travel_explore', category: 'sourcing' },
    { key: 'pipeline', icon: 'view_kanban', category: 'crm' },
    { key: 'simulators', icon: 'calculate', category: 'fiscal' },
    { key: 'billing', icon: 'receipt_long', category: 'billing' },
    { key: 'ai', icon: 'auto_awesome', category: 'ai' },
    { key: 'documents', icon: 'verified', category: 'profile' },
    { key: 'cashflow', icon: 'account_balance_wallet', category: 'finance' },
    { key: 'community', icon: 'diversity_3', category: 'network' },
    { key: 'extension', icon: 'extension', category: 'automation' }
  ];

  readonly pillars: PillarBlock[] = [
    { key: 'acquire', icon: 'radar', pointIndices: [0, 1, 2] },
    { key: 'optimize', icon: 'insights', pointIndices: [0, 1, 2] },
    { key: 'deliver', icon: 'task_alt', pointIndices: [0, 1, 2] }
  ];

  readonly publicTools: PublicToolCard[] = [
    { key: 'tjm', icon: 'calculate', frRoute: '/calculateur-tjm', enRoute: '/en/tjm-calculator' },
    { key: 'facturx', icon: 'fact_check', frRoute: '/verificateur-facturx', enRoute: '/en/facturx-checker' },
    { key: 'barometer', icon: 'query_stats', frRoute: '/market-report', enRoute: '/market-report' }
  ];

  readonly comparisonRows = ['sourcing', 'crm', 'fiscal', 'billing', 'privacy'] as const;

  /** The screenshots, taken from a demo workspace (scripts/screenshots), in the page's language and the visitor's theme. */
  readonly screens = ['kanban', 'offers', 'report', 'dashboard'];
  readonly steps = ['profile', 'network', 'opportunities', 'pipeline', 'reports'];
  readonly trust: HomeCard[] = [
    { key: 'yours', icon: 'lock' },
    { key: 'hosted', icon: 'dns' },
    { key: 'security', icon: 'shield' },
    { key: 'export', icon: 'download' },
    { key: 'links', icon: 'link' },
    { key: 'sovereign', icon: 'verified_user' }
  ];
  /** The questions freelancers ask most, answered inline and in the help center's FAQ. */
  readonly questions = ['price', 'who', 'sites', 'simulators', 'ai', 'security', 'data', 'languages'];

  /** The help center in the page's language, as search engines find it. */
  get helpPath(): string {
    return this.language === 'en' ? '/en/help' : '/aide';
  }

  /** The FAQ in the page's language, as search engines find it. */
  get faqPath(): string {
    return `${this.helpPath}/faq`;
  }

  /** Returns the localized route for a free public tool card. */
  toolRoute(tool: PublicToolCard): string {
    return this.language === 'en' ? tool.enRoute : tool.frRoute;
  }

  /** The Kanban scene of the hero, localized to the active language. */
  get board(): BoardLane[] {
    return HERO_BOARDS[this.language];
  }
  readonly signUpOpen = SIGN_UP_OPEN;

  private readonly added: Element[] = [];
  private previousTitle = '';
  private destroyed = false;

  ngOnInit(): void {
    this.theme.isDark$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(dark => this.isDark = dark);
    this.language = this.route.snapshot.data['language'] === 'en' ? 'en' : 'fr';
    // Keep `/` stably French for crawlers and links; suggest `/en` in a dismissible banner for English browsers.
    this.showEnglishBanner = this.language === 'fr' && !this.savedLanguage() && !this.englishBannerDismissed()
      && !!globalThis.navigator?.language?.toLowerCase().startsWith('en');
    this.document.documentElement.lang = this.language;
    const applyLanguage = (): void => {
      if (this.destroyed) {
        return;
      }
      this.translate.use(this.language).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.describe());
    };
    const activeLang = this.translate.getCurrentLang();
    // Avoid NG0100 when AppComponent already rendered bindings (e.g. skip-to-content) in the browser's language.
    if (activeLang && activeLang !== this.language) {
      queueMicrotask(applyLanguage);
    } else {
      applyLanguage();
    }
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.added.forEach(element => element.remove());
    if (this.previousTitle) {
      this.title.setTitle(this.previousTitle);
    }
    for (const selector of ['name="description"', 'property="og:site_name"', 'property="og:title"', 'property="og:description"',
      'property="og:url"', 'property="og:image"', 'property="og:image:width"', 'property="og:image:height"', 'property="og:image:alt"',
      'property="og:type"', 'property="og:locale"', 'property="og:locale:alternate"', 'name="twitter:card"',
      'name="twitter:title"', 'name="twitter:description"', 'name="twitter:image"']) {
      this.meta.removeTag(selector);
    }
  }

  toggleTheme(): void {
    this.theme.apply(this.isDark ? 'light' : 'dark');
  }

  dismissEnglishBanner(): void {
    this.showEnglishBanner = false;
    try {
      sessionStorage.setItem(ENGLISH_BANNER_DISMISSED_KEY, '1');
    } catch {
      // Storage unavailable; banner stays hidden for this visit.
    }
  }

  /** Keeps the language chosen and opens the page in it. */
  switchLanguage(language: AppLanguage): void {
    try {
      localStorage.setItem(LANGUAGE_STORAGE_KEY, language);
    } catch {
      // Private browsing: the address keeps the language.
    }
    if (language !== this.language) {
      void this.router.navigate([HOME_PATHS[language]]);
    }
  }

  /** The login screen, which offers the password and **Continue with SSO**. */
  signIn(): void {
    void this.router.navigate(['/login']);
  }

  /** The page's title, description, languages and card, for search engines and link previews. */
  private describe(): void {
    const origin = globalThis.location.origin;
    const url = origin + HOME_PATHS[this.language];
    const title = this.translate.instant('home.meta.title');
    const description = this.translate.instant('home.meta.description');
    const isEn = this.language === 'en';
    const image = `${origin}/assets/brand/${isEn ? 'og-image-en.png' : 'og-image.png'}`;
    // The static page's own tags (scripts/prerender-home.mjs) and any previous public route's SEO tags give way to these.
    this.document.head.querySelectorAll('[data-prerendered], [data-seo]').forEach(element => element.remove());
    this.previousTitle = this.title.getTitle();
    this.title.setTitle(title);
    this.meta.updateTag({ name: 'description', content: description });
    this.meta.updateTag({ property: 'og:site_name', content: 'Indezy' });
    this.meta.updateTag({ property: 'og:type', content: 'website' });
    this.meta.updateTag({ property: 'og:title', content: title });
    this.meta.updateTag({ property: 'og:description', content: description });
    this.meta.updateTag({ property: 'og:url', content: url });
    this.meta.updateTag({ property: 'og:image', content: image });
    this.meta.updateTag({ property: 'og:image:width', content: '1200' });
    this.meta.updateTag({ property: 'og:image:height', content: '630' });
    this.meta.updateTag({ property: 'og:image:alt', content: title });
    this.meta.updateTag({ property: 'og:locale', content: isEn ? 'en_US' : 'fr_FR' });
    this.meta.updateTag({ property: 'og:locale:alternate', content: isEn ? 'fr_FR' : 'en_US' });
    this.meta.updateTag({ name: 'twitter:card', content: 'summary_large_image' });
    this.meta.updateTag({ name: 'twitter:title', content: title });
    this.meta.updateTag({ name: 'twitter:description', content: description });
    this.meta.updateTag({ name: 'twitter:image', content: image });
    this.link('canonical', url);
    this.link('alternate', origin + HOME_PATHS.fr, 'fr');
    this.link('alternate', origin + HOME_PATHS.en, 'en');
    this.link('alternate', origin + HOME_PATHS.fr, 'x-default');
    const data = this.document.createElement('script');
    data.type = 'application/ld+json';
    data.text = JSON.stringify({
      '@context': 'https://schema.org',
      '@type': 'SoftwareApplication',
      name: 'Indezy',
      url,
      description,
      applicationCategory: 'BusinessApplication',
      operatingSystem: 'Web',
      inLanguage: ['fr', 'en'],
      image,
      screenshot: this.screens.map(screen => `${origin}/assets/screens/${screen}-${this.language}-light.jpg`),
      offers: { '@type': 'Offer', price: '0', priceCurrency: 'EUR' },
      publisher: { '@type': 'Organization', name: 'Swirlit', url: 'https://swirlit.dev' }
    });
    this.document.head.appendChild(data);
    this.added.push(data);

    const faqData = this.document.createElement('script');
    faqData.type = 'application/ld+json';
    faqData.text = JSON.stringify({
      '@context': 'https://schema.org',
      '@type': 'FAQPage',
      mainEntity: this.questions.map(key => ({
        '@type': 'Question',
        name: this.translate.instant(`home.faq.${key}.q`),
        acceptedAnswer: {
          '@type': 'Answer',
          text: this.translate.instant(`home.faq.${key}.a`)
        }
      }))
    });
    this.document.head.appendChild(faqData);
    this.added.push(faqData);
  }

  private link(rel: string, href: string, hreflang?: string): void {
    const link = this.document.createElement('link');
    link.rel = rel;
    link.href = href;
    if (hreflang) {
      link.hreflang = hreflang;
    }
    this.document.head.appendChild(link);
    this.added.push(link);
  }

  private savedLanguage(): string | null {
    try {
      return localStorage.getItem(LANGUAGE_STORAGE_KEY);
    } catch {
      return null;
    }
  }

  private englishBannerDismissed(): boolean {
    try {
      return sessionStorage.getItem(ENGLISH_BANNER_DISMISSED_KEY) === '1';
    } catch {
      return false;
    }
  }
}
