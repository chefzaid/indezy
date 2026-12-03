import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { keepScrollRoom } from './scroll-room';

@Component({ selector: 'app-held-bar', template: '<div style="height: 40px"></div>', styles: ':host { display: block; position: sticky; bottom: 16px }',
  changeDetection: ChangeDetectionStrategy.OnPush })
class HeldBarComponent {
  constructor() {
    keepScrollRoom('bottom');
  }
}

@Component({ selector: 'app-page', imports: [HeldBarComponent], template: '<div class="app-main-content">@if (shown) {<app-held-bar></app-held-bar>}</div>',
  changeDetection: ChangeDetectionStrategy.Default })
class PageComponent {
  shown = true;
}

describe('keepScrollRoom', () => {
  it('keeps the page room for the bar, its offset and a little air, while it is there', async () => {
    const fixture = TestBed.createComponent(PageComponent);
    document.body.appendChild(fixture.nativeElement);
    fixture.detectChanges();
    const page = fixture.nativeElement.querySelector('.app-main-content') as HTMLElement;
    await new Promise(resolve => setTimeout(resolve, 50));
    // 40 pixels of bar, held 16 above the edge, 8 of air.
    expect(page.style.scrollPaddingBottom).toBe('64px');

    fixture.componentInstance.shown = false;
    fixture.detectChanges();
    expect(page.style.scrollPaddingBottom).toBe('');
    fixture.nativeElement.remove();
  });
});
