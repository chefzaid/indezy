import { DOCUMENT } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { Meta } from '@angular/platform-browser';

import { PublicSeoService } from './public-seo.service';

describe('PublicSeoService', () => {
  it('falls back to the default production origin when document.location.origin is empty', () => {
    const htmlDoc = document.implementation.createHTMLDocument('test');
    const fakeDoc = {
      head: htmlDoc.head,
      documentElement: htmlDoc.documentElement,
      createElement: (tag: string) => htmlDoc.createElement(tag),
      location: { origin: '' }
    };
    const meta = jasmine.createSpyObj<Meta>('Meta', ['updateTag']);
    TestBed.configureTestingModule({
      providers: [
        { provide: DOCUMENT, useValue: fakeDoc },
        { provide: Meta, useValue: meta }
      ]
    });
    const service = TestBed.inject(PublicSeoService);
    service.apply({
      title: 'Indezy',
      description: 'Freelance OS',
      canonicalPath: '/pricing',
      language: 'en',
      alternates: { fr: '/tarifs', en: '/pricing' }
    });
    const canonical = htmlDoc.head.querySelector('link[rel="canonical"]');
    expect(canonical?.getAttribute('href')).toBe('https://indezy.swirlit.dev/pricing');
    expect(meta.updateTag).toHaveBeenCalledWith({ name: 'description', content: 'Freelance OS' });
  });
});
