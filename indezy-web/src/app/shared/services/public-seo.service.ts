import { DOCUMENT } from '@angular/common';
import { Injectable, inject } from '@angular/core';
import { Meta } from '@angular/platform-browser';

import { AppLanguage } from '../locale/app-locale';

export interface PublicSeoConfig {
  title: string;
  description: string;
  canonicalPath: string;
  language: AppLanguage;
  alternates?: { fr: string; en: string };
  ogType?: 'website' | 'article';
  ogImage?: string;
}

/**
 * Manages canonical, hreflang, Open Graph, Twitter Card and description metadata for public pages
 * and clears stale prerendered/SEO tags when navigating between routes in the SPA.
 */
@Injectable({ providedIn: 'root' })
export class PublicSeoService {
  private readonly document = inject(DOCUMENT);
  private readonly meta = inject(Meta);

  clear(): void {
    this.document.head.querySelectorAll('[data-prerendered], [data-seo]').forEach(node => node.remove());
  }

  apply(config: PublicSeoConfig): void {
    this.clear();
    const origin = this.document.location?.origin || 'https://indezy.swirlit.dev';
    const canonical = `${origin}${config.canonicalPath}`;
    const isEn = config.language === 'en';
    const image = config.ogImage ?? `${origin}/assets/brand/${isEn ? 'og-image-en.png' : 'og-image.png'}`;

    this.document.documentElement.lang = config.language;
    this.meta.updateTag({ name: 'description', content: config.description });
    this.addMeta('property', 'og:site_name', 'Indezy');
    this.addMeta('property', 'og:type', config.ogType ?? 'website');
    this.addMeta('property', 'og:title', config.title);
    this.addMeta('property', 'og:description', config.description);
    this.addMeta('property', 'og:url', canonical);
    this.addMeta('property', 'og:locale', isEn ? 'en_US' : 'fr_FR');
    this.addMeta('property', 'og:locale:alternate', isEn ? 'fr_FR' : 'en_US');
    this.addMeta('property', 'og:image', image);
    this.addMeta('property', 'og:image:width', '1200');
    this.addMeta('property', 'og:image:height', '630');
    this.addMeta('name', 'twitter:card', 'summary_large_image');
    this.addMeta('name', 'twitter:title', config.title);
    this.addMeta('name', 'twitter:description', config.description);
    this.addMeta('name', 'twitter:image', image);

    this.addLink({ rel: 'canonical', href: canonical });
    if (config.alternates) {
      this.addLink({ rel: 'alternate', hreflang: 'fr', href: `${origin}${config.alternates.fr}` });
      this.addLink({ rel: 'alternate', hreflang: 'en', href: `${origin}${config.alternates.en}` });
      this.addLink({ rel: 'alternate', hreflang: 'x-default', href: `${origin}${config.alternates.fr}` });
    }
  }

  private addMeta(attr: 'name' | 'property', key: string, content: string): void {
    const tag = this.document.createElement('meta');
    tag.setAttribute(attr, key);
    tag.setAttribute('content', content);
    tag.setAttribute('data-seo', '');
    this.document.head.appendChild(tag);
  }

  private addLink(attributes: Record<string, string>): void {
    const link = this.document.createElement('link');
    for (const [key, value] of Object.entries(attributes)) {
      link.setAttribute(key, value);
    }
    link.setAttribute('data-seo', '');
    this.document.head.appendChild(link);
  }
}
